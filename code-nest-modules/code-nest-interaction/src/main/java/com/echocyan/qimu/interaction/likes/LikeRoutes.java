package com.echocyan.qimu.interaction.likes;

import com.echocyan.qimu.common.exception.BizException;
import com.echocyan.qimu.common.exception.CommonErrorCode;
import com.echocyan.qimu.framework.projection.ProjectionRecoveryCheck;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import java.util.List;

@Component
@RequiredArgsConstructor
public class LikeRoutes implements ProjectionRecoveryCheck {
    public record Route(long generation, String mode, long author) {}

    private final JdbcTemplate db;
    private final StringRedisTemplate redis;

    private static final RedisScript<Long> DRAINED = RedisScript.of("""
            local rows=redis.call('XREVRANGE',KEYS[1],'+','-','COUNT',1)
            local tail=#rows==0 and '0-0' or rows[1][1]
            local incarnation=string.match(redis.call('INFO','server'),'run_id:([%x]+)')
            return tail==ARGV[1] and redis.call('GET',KEYS[2])==tail
                and redis.call('GET',KEYS[3])==incarnation and 1 or 0
            """,Long.class);

    @Override
    public void checkBeforeRebuild() {
        // 维护事务已持全局排他锁，此时没有请求或落库消费者可以越过检查点。
        db.query("SELECT bucket,stream_ms,stream_seq FROM like_stream_progress FOR SHARE", row -> {
            String p=LikeInbox.prefix(row.getInt(1));
            String position=row.getLong(2)+"-"+row.getLong(3);
            if (!Long.valueOf(1).equals(redis.execute(DRAINED,
                    List.of(p+"events",p+"applied",p+"incarnation"),position))) {
                throw new BizException(CommonErrorCode.CONFLICT);
            }
        });
        if (!db.queryForList("SELECT message_id FROM projection_delivery_pending LIMIT 1 FOR SHARE",
                Long.class).isEmpty()) throw new BizException(CommonErrorCode.CONFLICT);
    }

    public Route lookup(long article) {
        var rows=db.query("SELECT generation,mode,author_id FROM like_write_route WHERE article_id=? FOR SHARE",
                (r,n)->new Route(r.getLong(1),r.getString(2),r.getLong(3)),article);
        return rows.isEmpty()?null:rows.getFirst();
    }

    public Route lock(long article) {
        var route=lookup(article);
        if (route==null) throw new BizException(CommonErrorCode.MAINTENANCE);
        return route;
    }
}
