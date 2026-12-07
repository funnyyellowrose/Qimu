package com.echocyan.qimu.search.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.echocyan.qimu.framework.audit.AuditLogService;
import com.echocyan.qimu.framework.projection.ProjectionGate;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import java.util.Set;
import java.util.function.LongFunction;

/** 重建进度独立持久化；跨存储提交结果不明时保留目标供人工核对，不擅自回切。 */
@Component
@RequiredArgsConstructor
public class SearchMaintenance {
    private final JdbcTemplate jdbc;
    private final PlatformTransactionManager transactions;
    private final ProjectionGate gate;
    private final com.echocyan.qimu.framework.projection.ContentWriteGate content;
    private final AuditLogService audit;
    private final JsonMapper json;
    private final com.echocyan.qimu.framework.auth.PermissionGuard permissions;

    public ArticleIndex.RebuildResult run(long operator, LongFunction<ArticleIndex.RebuildResult> work) {
        if(operator!=0)permissions.require(operator,"ops:replay");
        long id=IdWorker.getId();
        separate().executeWithoutResult(s -> jdbc.update("INSERT INTO search_rebuild_job(id,operator_id,status) VALUES (?,?,'RUNNING')",id,operator));
        try {
            return new TransactionTemplate(transactions).execute(status -> {
                content.exclusive();
                gate.enter();
                var result=work.apply(id);
                audit.record(operator,"SEARCH_REBUILT","SEARCH_REBUILD",String.valueOf(id));
                jdbc.update("UPDATE search_rebuild_job SET status='SUCCEEDED',imported=?,finished_at=NOW(6) WHERE id=?",result.imported(),id);
                return new ArticleIndex.RebuildResult(result.index(),result.imported(),0,id,"SUCCEEDED");
            });
        } catch (RuntimeException error) {
            separate().executeWithoutResult(s -> jdbc.update("UPDATE search_rebuild_job SET status=CASE WHEN status='SWITCHING' THEN 'NEEDS_RECONCILIATION' ELSE 'FAILED' END,error_type=?,finished_at=NOW(6) WHERE id=?",error.getClass().getSimpleName(),id));
            throw error;
        }
    }

    public void target(long id,String target,Set<String> sources) {
        separate().executeWithoutResult(s -> jdbc.update("UPDATE search_rebuild_job SET target_index=?,source_indices=? WHERE id=?",target,json.writeValueAsString(sources),id));
    }

    public void switching(long id) {
        separate().executeWithoutResult(s -> jdbc.update("UPDATE search_rebuild_job SET status='SWITCHING' WHERE id=?",id));
    }

    private TransactionTemplate separate() {
        var template=new TransactionTemplate(transactions);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return template;
    }
}
