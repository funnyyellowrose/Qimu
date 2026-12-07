package com.echocyan.qimu.notification.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.echocyan.qimu.article.api.ArticleApi;
import com.echocyan.qimu.article.api.event.ArticlePublishedEvent;
import com.echocyan.qimu.common.exception.*;
import com.echocyan.qimu.framework.audit.AuditLogService;
import com.echocyan.qimu.framework.auth.PermissionGuard;
import com.echocyan.qimu.framework.projection.ProjectionGate;
import com.echocyan.qimu.social.api.SubscriptionApi;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** 批次行锁和 fencing token 防止重复推进，通知与游标同事务提交。 */
@Service
public class DeliveryJobService {
    private static final org.slf4j.Logger LOG=org.slf4j.LoggerFactory.getLogger(DeliveryJobService.class);
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final ArticleApi articles;
    private final SubscriptionApi subscriptions;
    private final ProjectionGate gate;
    private final PermissionGuard guard;
    private final AuditLogService audit;
    private final ObjectProvider<DeliveryWorkObserver> observers;
    private final MeterRegistry metrics;
    private final int batchSize;
    private final boolean enabled;
    private final String worker=UUID.randomUUID().toString();
    private final AtomicBoolean scanning=new AtomicBoolean();
    private final ExecutorService executor=new ThreadPoolExecutor(1,1,0,TimeUnit.SECONDS,new SynchronousQueue<>(),
            r -> {var t=new Thread(r,"subscription-delivery");t.setDaemon(true);return t;});
    public record Claim(long jobId,String owner,long fence) { }
    public record Job(Long id,Long articleId,Long authorId,long publishRevision,LocalDateTime publishedAt,String status,
                      Long cursorId,Long upperId,long processed,long delivered,long skipped,int attempts,
                      LocalDateTime nextAttemptAt,LocalDateTime leaseUntil,long fence,boolean pauseRequested,
                      String lastError,LocalDateTime completedAt,String traceId) { }
    private static final RowMapper<Job> ROW=(r,n) -> new Job(r.getLong("id"),r.getLong("article_id"),r.getLong("author_id"),
            r.getLong("publish_revision"),r.getObject("published_at",LocalDateTime.class),r.getString("status"),
            r.getLong("cursor_id"),r.getLong("upper_id"),r.getLong("processed"),r.getLong("delivered"),r.getLong("skipped"),
            r.getInt("attempts"),r.getObject("next_attempt_at",LocalDateTime.class),r.getObject("lease_until",LocalDateTime.class),
            r.getLong("fence"),r.getBoolean("pause_requested"),r.getString("last_error"),r.getObject("completed_at",LocalDateTime.class),r.getString("trace_id"));
    public DeliveryJobService(JdbcTemplate jdbc,TransactionTemplate tx,ArticleApi articles,SubscriptionApi subscriptions,
            ProjectionGate gate,PermissionGuard guard,AuditLogService audit,ObjectProvider<DeliveryWorkObserver> observers,
            MeterRegistry metrics,@Value("${delivery.batch-size:500}") int batchSize,@Value("${delivery.enabled:true}") boolean enabled) {
        if(batchSize<1 || batchSize>1000)throw new IllegalArgumentException("delivery.batch-size 必须在 1..1000");
        this.jdbc=jdbc;this.tx=tx;this.articles=articles;this.subscriptions=subscriptions;this.gate=gate;
        this.guard=guard;this.audit=audit;this.observers=observers;this.metrics=metrics;this.batchSize=batchSize;this.enabled=enabled;
        metrics.gauge("notification.delivery.failed",this,s -> s.jdbc.queryForObject(
                "SELECT COUNT(*) FROM notification_delivery_job WHERE status='FAILED'",Long.class));
        metrics.gauge("notification.delivery.pending",this,s -> s.jdbc.queryForObject(
                "SELECT COUNT(*) FROM notification_delivery_job WHERE status IN ('PENDING','RUNNING','RETRY_WAIT')",Long.class));
        metrics.gauge("notification.delivery.oldest.seconds",this,s -> s.jdbc.queryForObject(
                "SELECT COALESCE(MAX(TIMESTAMPDIFF(SECOND,created_at,NOW())),0) FROM notification_delivery_job WHERE status IN ('PENDING','RUNNING','RETRY_WAIT')",Long.class));
    }
    public void onPublished(ArticlePublishedEvent event) {
        if(!event.initialPublication())return;
        tx.executeWithoutResult(s -> {
            gate.enter();
            var article=articles.findPublished(event.articleId()).orElse(null);
            if(article==null || !Objects.equals(article.publishRevision(),1L))return;
            long jobId=IdWorker.getId();
            jdbc.update("INSERT INTO notification_delivery_job(id,article_id,author_id,publish_revision,published_at,upper_id,trace_id) "
                    +"VALUES(?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE id=id",jobId,article.id(),article.authorId(),
                    event.publishRevision(),article.publishedAt(),subscriptions.upperFollowerId(article.authorId()),
                    com.echocyan.qimu.framework.observability.TraceContext.current());
            LOG.info("delivery.submitted taskId={}",jobId);
        });
    }
    /** 短事务领取，独立批次事务工作；丢失唤醒仍由扫描接续。 */
    public Claim claim(Long id,String owner) {
        return tx.execute(s -> {
            var rows=jdbc.query("SELECT * FROM notification_delivery_job WHERE "+(id==null?"":"id=? AND ")
                    +"((status IN ('PENDING','RETRY_WAIT') AND next_attempt_at<=NOW(6)) OR (status='RUNNING' AND lease_until<NOW(6))) "
                    +"ORDER BY id LIMIT 1 FOR UPDATE SKIP LOCKED",ROW,id==null?new Object[0]:new Object[]{id});
            if(rows.isEmpty())return null;
            Job job=rows.getFirst();
            if("RUNNING".equals(job.status()))metrics.counter("notification.delivery.reclaims").increment();
            jdbc.update("UPDATE notification_delivery_job SET status='RUNNING',owner=?,fence=fence+1,"
                    +"lease_until=DATE_ADD(NOW(6),INTERVAL 30 SECOND),updated_at=NOW(6) WHERE id=?",owner,job.id());
            return new Claim(job.id(),owner,job.fence()+1);
        });
    }
    public boolean runBatch(Claim claim) {
        if(claim==null)return false;
        return Boolean.TRUE.equals(tx.execute(s -> {
            gate.enter();
            var rows=jdbc.query("SELECT * FROM notification_delivery_job WHERE id=? AND status='RUNNING' "
                    +"AND owner=? AND fence=? AND lease_until>NOW(6) FOR UPDATE",ROW,claim.jobId(),claim.owner(),claim.fence());
            if(rows.isEmpty())return false;
            Job job=rows.getFirst();
            if(job.pauseRequested()){finish(job.id(),"PAUSED");return true;}
            var article=articles.findPublished(job.articleId()).orElse(null);
            if(article==null || !Objects.equals(article.publishedAt(),job.publishedAt())){finish(job.id(),"CANCELLED");return true;}
            List<Long> candidates=subscriptions.candidates(job.authorId(),job.cursorId(),job.upperId(),batchSize);
            List<Long> eligible=subscriptions.lockEligible(job.authorId(),candidates,job.publishedAt());
            reached("SUBSCRIPTIONS_LOCKED",job.id());
            if(!eligible.isEmpty())jdbc.batchUpdate("INSERT INTO notification(id,recipient_id,actor_id,type,article_id,dedup_key,created_at,updated_at) "
                    +"VALUES(?,?,?,5,?,?,NOW(6),NOW(6)) ON DUPLICATE KEY UPDATE id=id",eligible,batchSize,
                    (p,recipient) -> {p.setLong(1,IdWorker.getId());p.setLong(2,recipient);p.setLong(3,job.authorId());
                        p.setLong(4,job.articleId());p.setString(5,"P:"+recipient+":"+job.articleId()+":"+job.publishRevision());});
            reached("BEFORE_CURSOR",job.id());
            boolean complete=candidates.size()<batchSize;
            jdbc.update("UPDATE notification_delivery_job SET cursor_id=?,processed=processed+?,delivered=delivered+?,skipped=skipped+?,"
                    +"status=?,owner=NULL,lease_until=NULL,attempts=0,last_error=NULL,next_attempt_at=NOW(6),"
                    +"completed_at=IF(?,NOW(6),NULL),updated_at=NOW(6) WHERE id=? AND fence=?",
                    candidates.isEmpty()?job.cursorId():candidates.getLast(),candidates.size(),eligible.size(),candidates.size()-eligible.size(),
                    complete?"SUCCEEDED":"PENDING",complete,job.id(),claim.fence());
            metrics.counter("notification.delivery.batches").increment();return true;
        }));
    }
    public void execute(Claim claim) {
        if(claim==null)return;
        Job job=get(claim.jobId());
        try(var trace=com.echocyan.qimu.framework.observability.TraceContext.open(job.traceId()==null?
                com.echocyan.qimu.framework.observability.TraceContext.legacy(String.valueOf(job.id())):job.traceId())) {
        LOG.info("delivery.attempt taskId={} attempt={}",claim.jobId(),job.attempts()+1);
        try {runBatch(claim);LOG.info("delivery.result taskId={} status={}",claim.jobId(),get(claim.jobId()).status());} catch(RuntimeException failure) {
            tx.executeWithoutResult(s -> jdbc.update("UPDATE notification_delivery_job SET attempts=attempts+1,"
                    +"status=IF(attempts>=3,'FAILED','RETRY_WAIT'),next_attempt_at=DATE_ADD(NOW(6),INTERVAL LEAST(300,POW(2,attempts)) SECOND),"
                    +"owner=NULL,lease_until=NULL,last_error=?,updated_at=NOW(6) WHERE id=? AND owner=? AND fence=? AND status='RUNNING'",
                    failure.getClass().getSimpleName(),claim.jobId(),claim.owner(),claim.fence()));
            metrics.counter("notification.delivery.failures").increment();
            LOG.warn("delivery.failed taskId={} errorType={}",claim.jobId(),failure.getClass().getSimpleName());
        }
        }
    }
    public void scanOnce() {
        if(!"RUNNING".equals(gate.state().state()))return;
        for(int i=0;i<10;i++) {Claim claim=claim(null,worker);if(claim==null)return;execute(claim);}
    }
    @Scheduled(fixedDelayString="${delivery.scan-ms:1000}")
    public void schedule() {
        if(!enabled || !scanning.compareAndSet(false,true))return;
        try {executor.execute(() -> {try{scanOnce();}finally{scanning.set(false);}});}
        catch(RejectedExecutionException e){scanning.set(false);}
    }
    @PreDestroy public void close(){executor.shutdownNow();}
    public Job get(long id) {
        var rows=jdbc.query("SELECT * FROM notification_delivery_job WHERE id=?",ROW,id);
        if(rows.isEmpty())throw new BizException(CommonErrorCode.NOT_FOUND);return rows.getFirst();
    }
    public Job detail(long operator,long id){guard.require(operator,"ops:replay");return get(id);}
    public List<Job> list(long operator,int size){guard.require(operator,"ops:replay");return jdbc.query(
            "SELECT * FROM notification_delivery_job ORDER BY id DESC LIMIT ?",ROW,size);}
    public void operate(long operator,long id,String action) {
        tx.executeWithoutResult(s -> {
            guard.require(operator,"ops:replay");
            var rows=jdbc.query("SELECT * FROM notification_delivery_job WHERE id=? FOR UPDATE",ROW,id);
            if(rows.isEmpty())throw new BizException(CommonErrorCode.NOT_FOUND);
            Job job=rows.getFirst();
            switch(action) {
                case "pause" -> {
                    if("RUNNING".equals(job.status()))jdbc.update("UPDATE notification_delivery_job SET pause_requested=TRUE WHERE id=?",id);
                    else if(Set.of("PENDING","RETRY_WAIT").contains(job.status()))finish(id,"PAUSED");
                    else throw new BizException(CommonErrorCode.CONFLICT);
                }
                case "resume","retry" -> {
                    if(!job.status().equals(action.equals("resume")?"PAUSED":"FAILED"))throw new BizException(CommonErrorCode.CONFLICT);
                    jdbc.update("UPDATE notification_delivery_job SET status='PENDING',pause_requested=FALSE,attempts=0,last_error=NULL,"
                            +"next_attempt_at=NOW(6),updated_at=NOW(6) WHERE id=?",id);
                }
                default -> throw new IllegalArgumentException("非法分发操作");
            }
            audit.record(operator,"DELIVERY_"+action.toUpperCase(Locale.ROOT),"DELIVERY_JOB",String.valueOf(id));
        });
    }
    private void finish(long id,String status){jdbc.update("UPDATE notification_delivery_job SET status=?,owner=NULL,lease_until=NULL,"
            +"pause_requested=FALSE,completed_at=IF(?='CANCELLED',NOW(6),NULL),updated_at=NOW(6) WHERE id=?",status,status,id);}
    private void reached(String stage,long id){observers.orderedStream().forEach(o -> o.reached(stage,id));}
}
