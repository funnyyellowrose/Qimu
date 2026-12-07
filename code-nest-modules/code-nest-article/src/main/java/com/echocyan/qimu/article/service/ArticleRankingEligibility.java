package com.echocyan.qimu.article.service;

import com.echocyan.qimu.counter.api.RankingEligibilitySource;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import java.util.List;

/** 资格只读取主库，软删除版本仍参与初始化与事件栅栏。 */
@Component
@RequiredArgsConstructor
public class ArticleRankingEligibility implements RankingEligibilitySource {
    private final JdbcTemplate jdbc;
    @Override public List<Eligibility> after(long id,int limit){return jdbc.query(
            "SELECT id,status,moderation_status,deleted,version FROM article WHERE id>? ORDER BY id LIMIT ?",
            (r,n) -> new Eligibility(r.getLong("id"),r.getInt("status")==1 && r.getInt("deleted")==0
                    && "VISIBLE".equals(r.getString("moderation_status")),r.getInt("version")),id,limit);}
    public Eligibility current(long id) {
        var rows=jdbc.query("SELECT id,status,moderation_status,deleted,version FROM article WHERE id=?",
                (r,n) -> new Eligibility(r.getLong("id"),r.getInt("status")==1 && r.getInt("deleted")==0
                        && "VISIBLE".equals(r.getString("moderation_status")),r.getInt("version")),id);
        return rows.isEmpty()?null:rows.getFirst();
    }
}
