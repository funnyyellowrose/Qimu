package com.echocyan.qimu.article.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.echocyan.qimu.common.exception.*;
import com.echocyan.qimu.framework.audit.AuditLogService;
import com.echocyan.qimu.framework.auth.PermissionGuard;
import com.echocyan.qimu.framework.projection.ProjectionGate;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;

@Service
@RequiredArgsConstructor
public class TaxonomyService {
    private final JdbcTemplate jdbc;
    private final PermissionGuard permissions;
    private final ProjectionGate gate;
    private final com.echocyan.qimu.framework.projection.ContentWriteGate content;
    private final AuditLogService audit;
    private final ArticleCache articleCache;
    public record Item(Long id,String name,boolean enabled,int version) { }
    private String table(String kind) {
        return switch(kind){case "categories" -> "category";case "tags" -> "tag";default -> throw new BizException(CommonErrorCode.BAD_REQUEST);};
    }
    public List<Item> list(long actor,String kind,Long before,int size) {
        permissions.require(actor,"taxonomy:manage");String table=table(kind);
        return jdbc.query("SELECT * FROM "+table+" WHERE id<? ORDER BY id DESC LIMIT ?",(r,n) -> new Item(r.getLong("id"),r.getString("name"),r.getBoolean("enabled"),r.getInt("version")),before==null?Long.MAX_VALUE:before,size);
    }
    @Transactional public Item save(long actor,String kind,Long id,String name,boolean enabled,int sort,int version) {
        content.exclusive();gate.enter();permissions.require(actor,"taxonomy:manage");String table=table(kind);String normalized=name.strip();
        if(normalized.isEmpty())throw new BizException(CommonErrorCode.BAD_REQUEST);
        try {
            if(id==null) {
                id=IdWorker.getId();
                if("category".equals(table))jdbc.update("INSERT INTO category(id,name,enabled,sort) VALUES (?,?,?,?)",id,normalized,enabled,sort);
                else jdbc.update("INSERT INTO tag(id,name,enabled) VALUES (?,?,?)",id,normalized,enabled);
            } else {
                var old=jdbc.queryForList("SELECT name,version FROM "+table+" WHERE id=? FOR UPDATE",id);
                if(old.isEmpty())throw new BizException(CommonErrorCode.NOT_FOUND);
                if(((Number)old.getFirst().get("version")).intValue()!=version)throw new BizException(CommonErrorCode.CONFLICT);
                if(!normalized.equals(old.getFirst().get("name"))) {
                    // 已排空内容写事务；当前读不能被调用者较早建立的 RR 快照蒙蔽。
                    String references="category".equals(table)?"SELECT id FROM article WHERE category_id=? LIMIT 1 FOR SHARE":"SELECT article_id FROM article_tag WHERE tag_id=? LIMIT 1 FOR SHARE";
                    if(!jdbc.queryForList(references,Long.class,id).isEmpty())throw new BizException(CommonErrorCode.CONFLICT,"已被引用的名称不可修改");
                }
                jdbc.update("UPDATE "+table+" SET name=?,enabled=?,version=version+1 WHERE id=?",normalized,enabled,id);
                if("category".equals(table))jdbc.update("UPDATE category SET sort=? WHERE id=?",sort,id);
                version++;
            }
        } catch(DuplicateKeyException duplicate){throw new BizException(CommonErrorCode.CONFLICT,"名称已存在");}
        audit.record(actor,"TAXONOMY_SAVED",table.toUpperCase(java.util.Locale.ROOT),String.valueOf(id));
        if("category".equals(table))articleCache.evictCategory(id);
        return new Item(id,normalized,enabled,version);
    }
}
