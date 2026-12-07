package com.echocyan.qimu.counter.service.impl;

import com.echocyan.qimu.counter.api.*;
import com.echocyan.qimu.counter.service.CounterRecoveryService;
import com.echocyan.qimu.framework.projection.ProjectionGate;
import com.echocyan.qimu.framework.auth.PermissionGuard;
import com.echocyan.qimu.framework.audit.AuditLogService;
import com.echocyan.qimu.common.exception.BizException;
import com.echocyan.qimu.common.exception.CommonErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.mybatis.spring.SqlSessionTemplate;
import java.util.*;

/** 短维护窗口内从事实重建；基线和阶段存在 MySQL，Redis 写入可幂等重做。 */
@Service
@RequiredArgsConstructor
class CounterRecoveryServiceImpl implements CounterRecoveryService {
    private final ProjectionGate gate;
    private final PermissionGuard guard;
    private final AuditLogService audit;
    private final CounterTables tables;
    private final RedisCounterStore store;
    private final JdbcTemplate jdbc;
    private final SqlSessionTemplate sqlSession;
    private final StringRedisTemplate redis;
    private final List<CounterSource> sources;
    private final List<CounterWorkObserver> observers;

    @Override public ProjectionGate.State status(long operatorId) {
        guard.require(operatorId,"ops:replay");
        return gate.state();
    }

    @Override @Transactional
    public long start(long operatorId) {
        guard.require(operatorId,"ops:replay");
        long id=gate.begin();
        audit.record(operatorId,"COUNTER_RECOVERY_STARTED","PROJECTION",String.valueOf(id));
        return id;
    }

    @Override @Transactional
    public ProjectionGate.State advance(long operatorId) {
        guard.require(operatorId,"ops:replay");
        var state=gate.lockRecovery();
        switch(state.phase()) {
            case "DRAINING" -> {
                stage(state.recoveryId());
                phase("STAGED");
            }
            case "STAGED" -> {
                materialize(state);
                observers.forEach(observer -> observer.reached("RECOVERY_MATERIALIZED",state.recoveryId()));
                phase("READY");
            }
            case "READY" -> {
                // 若 Redis 在阶段间再次丢失，仍从持久基线重新写入后再开放业务。
                materialize(state);
                redis.opsForValue().set("counter:ready:"+(state.epoch()+1),"ready");
                jdbc.update("UPDATE projection_control SET epoch=epoch+1,state='RUNNING',phase='IDLE',"
                        + "updated_at=NOW(3) WHERE id=1");
            }
            default -> throw new BizException(CommonErrorCode.CONFLICT);
        }
        audit.record(operatorId,"COUNTER_RECOVERY_ADVANCED","PROJECTION",String.valueOf(state.recoveryId()));
        return gate.state();
    }

    @Override @Transactional
    public void retire(long operatorId,String instanceId) {
        guard.require(operatorId,"ops:replay");
        var state=gate.state();
        if (!"RECOVERING".equals(state.state()) || gate.instanceId().equals(instanceId)) {
            throw new BizException(CommonErrorCode.CONFLICT);
        }
        // 只显式隔离实例；该实例即使恢复运行，也会被 enter 的 active 检查拒绝。
        jdbc.queryForMap("SELECT * FROM projection_control WHERE id=1 FOR UPDATE");
        if (jdbc.update("UPDATE projection_instance SET active=FALSE WHERE instance_id=? AND active=TRUE",instanceId)!=1) {
            throw new BizException(CommonErrorCode.NOT_FOUND);
        }
        audit.record(operatorId,"PROJECTION_INSTANCE_RETIRED","INSTANCE",instanceId);
    }

    private void phase(String phase) {
        jdbc.update("UPDATE projection_control SET phase=?,updated_at=NOW(3) WHERE id=1",phase);
    }

    private record RecoveryValue(CounterMetric metric,long id,long value) { }
    private void put(long recovery,List<RecoveryValue> values) {
        for(int from=0;from<values.size();from+=500) {
            var page=values.subList(from,Math.min(from+500,values.size()));
            List<Object> args=new ArrayList<>();
            page.forEach(row -> {args.add(recovery);args.add(row.metric().name());args.add(row.id());args.add(row.value());});
            jdbc.update("INSERT INTO counter_recovery_value(recovery_id,metric,target_id,exact_value) VALUES "
                    +String.join(",",Collections.nCopies(page.size(),"(?,?,?,?)"))
                    +" ON DUPLICATE KEY UPDATE exact_value=VALUES(exact_value)",args.toArray());
        }
        // JdbcTemplate 写入不会清理 MyBatis 一级缓存；长事务必须逐页释放，避免百万行常驻堆内存。
        sqlSession.clearCache();
    }

    private void stage(long recovery) {
        // 历史孤儿统计也写零，避免重建后仍留下没有任何有效关系的旧值。
        for (CounterTarget target:CounterTarget.values()) {
            long after=0;
            while (true) {
                var page=tables.scan(target,after,500);
                if (page.isEmpty()) break;
                List<RecoveryValue> values=new ArrayList<>();
                page.forEach((id,snapshot) -> CounterTables.metrics(target).forEach(metric ->
                        values.add(new RecoveryValue(metric,id,metric==CounterMetric.ARTICLE_VIEW?snapshot.counts().get(metric):0))));
                put(recovery,values);
                after=page.keySet().stream().mapToLong(Long::longValue).max().orElseThrow();
            }
        }
        Set<CounterMetric> registered=EnumSet.noneOf(CounterMetric.class);
        for (CounterSource source:sources) for (CounterMetric metric:source.metrics()) {
            if (!registered.add(metric)) throw new IllegalStateException("重复事实来源："+metric);
            long after=0;
            while (true) {
                var page=source.countAfter(metric,after,500);
                if (page.isEmpty()) break;
                put(recovery,page.stream().map(row -> new RecoveryValue(metric,row.id(),row.count())).toList());
                after=page.getLast().id();
            }
        }
        for (CounterMetric metric:CounterMetric.values()) {
            if (metric!=CounterMetric.ARTICLE_VIEW && !registered.contains(metric)) {
                throw new IllegalStateException("缺少精确计数事实来源："+metric);
            }
        }
    }

    private void materialize(ProjectionGate.State state) {
        for (CounterTarget target:CounterTarget.values()) {
            long after=0;
            List<CounterMetric> metrics=CounterTables.metrics(target);
            String in=String.join(",",Collections.nCopies(metrics.size(),"?"));
            while (true) {
                List<Object> args=new ArrayList<>();List<String> branches=new ArrayList<>();
                // 各指标沿主键范围各取 500 行，再归并最多 2000 个 ID，避免多指标分页反复扫描全量基线。
                for(var metric:metrics) {
                    branches.add("(SELECT target_id FROM counter_recovery_value WHERE recovery_id=? AND metric=? AND target_id>? ORDER BY target_id LIMIT 500)");
                    args.add(state.recoveryId());args.add(metric.name());args.add(after);
                }
                List<Long> ids=jdbc.queryForList("SELECT DISTINCT target_id FROM ("+String.join(" UNION ALL ",branches)
                        +") candidates ORDER BY target_id LIMIT 500",Long.class,args.toArray());
                if (ids.isEmpty()) break;
                List<Object> rowArgs=new ArrayList<>(List.of(state.recoveryId()));metrics.forEach(metric -> rowArgs.add(metric.name()));rowArgs.addAll(ids);
                Map<Long,Map<CounterMetric,Long>> counts=new HashMap<>();
                jdbc.query("SELECT target_id,metric,exact_value FROM counter_recovery_value WHERE recovery_id=? AND metric IN ("+in
                        +") AND target_id IN ("+String.join(",",Collections.nCopies(ids.size(),"?"))+")",rs -> {
                    counts.computeIfAbsent(rs.getLong(1),unused -> new EnumMap<>(CounterMetric.class))
                            .put(CounterMetric.valueOf(rs.getString(2)),rs.getLong(3));
                },rowArgs.toArray());
                Map<Long,CounterTables.Snapshot> snapshots=new LinkedHashMap<>();
                ids.forEach(id -> snapshots.put(id,new CounterTables.Snapshot(new Counts(counts.getOrDefault(id,Map.of())),state.epoch()+1,1)));
                tables.persistBatch(target,snapshots);
                // 用户和评论沿现有 ensure 从新代次镜像按需回填；开放前只必须预建排名和文章资格。
                after=ids.getLast();
            }
        }
        store.rebuildRanking(state.epoch()+1);
    }
}
