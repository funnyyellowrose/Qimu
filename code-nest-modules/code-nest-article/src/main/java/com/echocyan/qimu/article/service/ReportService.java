package com.echocyan.qimu.article.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.echocyan.qimu.common.exception.*;
import com.echocyan.qimu.framework.audit.AuditLogService;
import com.echocyan.qimu.framework.auth.PermissionGuard;
import com.echocyan.qimu.framework.projection.ProjectionGate;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;
import java.util.List;

/** 举报归 article 所有，处理通过已有文章/评论治理服务完成。 */
@Service
@RequiredArgsConstructor
public class ReportService {
    private final JdbcTemplate jdbc;
    private final ArticleService articles;
    private final CommentService comments;
    private final PermissionGuard permissions;
    private final ProjectionGate gate;
    private final com.echocyan.qimu.framework.projection.ContentWriteGate content;
    private final AuditLogService audit;
    public record Report(Long id,Long targetId,String targetType,String reason,String detail,String status,String outcome,int version,LocalDateTime createdAt) { }
    private static final RowMapper<Report> ROW=(r,n) -> new Report(r.getLong("id"),r.getLong("target_id"),r.getString("target_type"),r.getString("reason"),r.getString("detail"),r.getString("status"),r.getString("outcome"),r.getInt("version"),r.getObject("created_at",LocalDateTime.class));

    @Transactional public Report submit(long actor,String type,long target,String reason,String detail) {
        gate.enter();
        if("ARTICLE".equals(type)) {
            if(articles.findPublished(target).isEmpty())throw new BizException(CommonErrorCode.NOT_FOUND);
        } else if("COMMENT".equals(type)) {
            var comment=comments.getById(target);
            if(comment==null || !"VISIBLE".equals(comment.getModerationStatus()) || articles.findPublished(comment.getArticleId()).isEmpty())throw new BizException(CommonErrorCode.NOT_FOUND);
        } else throw new BizException(CommonErrorCode.BAD_REQUEST);
        long id=IdWorker.getId();
        jdbc.update("INSERT INTO content_report(id,reporter_id,target_type,target_id,reason,detail) VALUES (?,?,?,?,?,?) ON DUPLICATE KEY UPDATE id=id",id,actor,type,target,reason,detail);
        return jdbc.queryForObject("SELECT * FROM content_report WHERE reporter_id=? AND target_type=? AND open_target=?",ROW,actor,type,target);
    }
    public Report own(long actor,long id) {
        var rows=jdbc.query("SELECT * FROM content_report WHERE id=? AND reporter_id=?",ROW,id,actor);
        if(rows.isEmpty())throw new BizException(CommonErrorCode.NOT_FOUND);return rows.getFirst();
    }
    public List<Report> list(long actor,Long before,int size) {
        permissions.require(actor,"report:handle");
        return jdbc.query("SELECT * FROM content_report WHERE id<? ORDER BY id DESC LIMIT ?",ROW,before==null?Long.MAX_VALUE:before,size);
    }
    @Transactional public void resolve(long actor,long id,int version,String outcome,String note) {
        content.enter();gate.enter();permissions.require(actor,"report:handle");
        var rows=jdbc.query("SELECT * FROM content_report WHERE id=? FOR UPDATE",ROW,id);
        if(rows.isEmpty())throw new BizException(CommonErrorCode.NOT_FOUND);
        var report=rows.getFirst();
        if(!"OPEN".equals(report.status()) || version!=report.version())throw new BizException(CommonErrorCode.CONFLICT);
        if("HIDE".equals(outcome)) {
            permissions.require(actor,"article:moderate");
            if("ARTICLE".equals(report.targetType())) {
                var target=articles.getById(report.targetId());
                if(target==null)throw new BizException(CommonErrorCode.NOT_FOUND);
                if(!"HIDDEN".equals(target.getModerationStatus()))articles.moderate(target.getId(),actor,target.getVersion(),true,note);
            } else {
                var target=comments.getById(report.targetId());
                if(target==null)throw new BizException(CommonErrorCode.NOT_FOUND);
                if(!"HIDDEN".equals(target.getModerationStatus()))comments.moderate(target.getId(),actor,target.getVersion(),true,note);
            }
        } else if(!"REJECT".equals(outcome))throw new BizException(CommonErrorCode.BAD_REQUEST);
        jdbc.update("UPDATE content_report SET status='RESOLVED',outcome=?,operator_id=?,note=?,version=version+1,resolved_at=NOW(6) WHERE id=?",outcome,actor,note,id);
        audit.record(actor,"REPORT_RESOLVED","REPORT",String.valueOf(id));
    }
}
