package com.echocyan.qimu.interaction.likes;

import com.echocyan.qimu.article.api.ArticleApi;
import com.echocyan.qimu.common.exception.*;
import com.echocyan.qimu.framework.projection.ProjectionGate;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

/** 按文章加排他锁，导入、封住入口和切回旧写入端。 */
@Service
@RequiredArgsConstructor
public class LikeMigration {
    private final JdbcTemplate db;
    private final ArticleApi articles;
    private final ProjectionGate gate;
    private final StringRedisTemplate redis;
    private static final RedisScript<Long> INIT=RedisScript.of("""
        if redis.call('EXISTS',KEYS[1])==0 then
            if ARGV[1]~='new' then return 0 end
            redis.call('XGROUP','CREATE',KEYS[1],'relay','0','MKSTREAM')
            redis.call('MSET',KEYS[2],'0-0',KEYS[3],'0-0',KEYS[4],string.match(redis.call('INFO','server'), 'run_id:([%x]+)'))
        end
        return redis.call('EXISTS',KEYS[2],KEYS[3])==2 and redis.call('GET',KEYS[4])==string.match(redis.call('INFO','server'), 'run_id:([%x]+)') and 1 or 0
        """,Long.class);
    private static final RedisScript<String> FREEZE=RedisScript.of("""
        local tail=redis.call('XREVRANGE',KEYS[1],'+','-','COUNT',1)
        local id=#tail==0 and '0-0' or tail[1][1]
        if redis.call('GET',KEYS[2])~=id or redis.call('GET',KEYS[4])~=string.match(redis.call('INFO','server'), 'run_id:([%x]+)') then return 'UNKNOWN' end
        redis.call('SET',KEYS[3],'FROZEN')
        return id
        """,String.class);

    private LikeRoutes.Route exclusive(long article) {
        db.update("INSERT INTO like_write_route(article_id) VALUES(?) ON DUPLICATE KEY UPDATE article_id=article_id",article);
        return db.queryForObject("SELECT generation,mode,author_id FROM like_write_route WHERE article_id=? FOR UPDATE",
                (r,n)->new LikeRoutes.Route(r.getLong(1),r.getString(2),r.getLong(3)),article);
    }
    private static void require(boolean condition) {
        if(!condition) throw new BizException(CommonErrorCode.CONFLICT);
    }
    @Transactional
    public long activate(long article) {
        gate.enter();
        var route=exclusive(article);
        if (route.mode().equals("REDIS")) return route.generation();
        if (!route.mode().equals("LEGACY")) throw new BizException(CommonErrorCode.MAINTENANCE);
        long generation=Math.addExact(route.generation(),1);
        long author=articles.findSnapshot(article).orElseThrow(()->new BizException(CommonErrorCode.NOT_FOUND)).authorId();
        for(int b=0;b<LikeInbox.BUCKETS;b++) {
            String p=LikeInbox.prefix(b);
            boolean fresh=db.update("INSERT IGNORE INTO like_stream_progress(bucket) VALUES(?)",b)==1;
            require(Long.valueOf(1).equals(redis.execute(INIT,List.of(p+"events",p+"applied",p+"persisted",p+"incarnation"),fresh?"new":"existing")));
            redis.delete(p+LikeInbox.scope(generation,article)+"members");
        }
        walkMembers(article,users->{
            Map<Integer,List<String>> groups=new HashMap<>();
            for(long user:users) groups.computeIfAbsent(LikeInbox.bucket(user,article),k->new ArrayList<>()).add(""+user);
            groups.forEach((bucket,ids)->redis.opsForSet().add(LikeInbox.prefix(bucket)+LikeInbox.scope(generation,article)+"members",
                    ids.toArray(String[]::new)));
        });
        verifyMembers(article,generation);
        for(int b=0;b<LikeInbox.BUCKETS;b++) redis.opsForValue().set(LikeInbox.prefix(b)+"route:"+article,""+generation);
        db.update("UPDATE like_write_route SET mode='REDIS',generation=?,author_id=? WHERE article_id=?",generation,author,article);
        return generation;
    }

    private void walkMembers(long article,java.util.function.Consumer<List<Long>> visit) {
        long last=0;
        while(true) {
            var users=db.queryForList("SELECT user_id FROM article_like WHERE article_id=? AND user_id>? ORDER BY user_id LIMIT 500",Long.class,article,last);
            if(users.isEmpty()) return;
            visit.accept(users);
            last=users.getLast();
        }
    }
    private void verifyMembers(long article,long generation) {
        long total=0;
        for(int b=0;b<LikeInbox.BUCKETS;b++)
            total+=redis.opsForSet().size(LikeInbox.prefix(b)+LikeInbox.scope(generation,article)+"members");
        require(total==db.queryForObject("SELECT COUNT(*) FROM article_like WHERE article_id=?",Long.class,article));
        walkMembers(article,users->{
            for(long uid:users) require(Boolean.TRUE.equals(redis.opsForSet().isMember(
                    LikeInbox.prefix(LikeInbox.bucket(uid,article))+LikeInbox.scope(generation,article)+"members",""+uid)));
        });
    }

    @Transactional
    public void freeze(long article) {
        gate.enter();
        var route=exclusive(article);
        if(route.mode().equals("FROZEN")) return;
        require(route.mode().equals("REDIS"));
        for(int b=0;b<LikeInbox.BUCKETS;b++) {
            String p=LikeInbox.prefix(b);
            String tail=redis.execute(FREEZE,List.of(p+"events",p+"applied",p+"route:"+article,p+"incarnation"));
            require(tail!=null && !tail.equals("UNKNOWN"));
            var id=LikeCommand.Position.parse(tail);
            db.update("""
                INSERT INTO like_route_cutoff(article_id,bucket,stream_ms,stream_seq) VALUES(?,?,?,?)
                ON DUPLICATE KEY UPDATE stream_ms=VALUES(stream_ms),stream_seq=VALUES(stream_seq)
                """,article,b,id.millis(),id.sequence());
        }
        db.update("UPDATE like_write_route SET mode='FROZEN' WHERE article_id=?",article);
    }
    @Transactional
    public void resume(long article) {
        gate.enter();
        var route=exclusive(article);
        require(route.mode().equals("FROZEN"));
        int caughtUp=db.queryForObject("""
            SELECT COUNT(*) FROM like_route_cutoff c JOIN like_stream_progress p USING(bucket)
            WHERE c.article_id=? AND (p.stream_ms,p.stream_seq)>=(c.stream_ms,c.stream_seq)
            """,Integer.class,article);
        require(caughtUp==LikeInbox.BUCKETS);
        require(db.queryForList("SELECT message_id FROM projection_delivery_pending WHERE article_id=? LIMIT 1 FOR SHARE",
                Long.class,article).isEmpty());
        verifyMembers(article,route.generation());
        for(int b=0;b<LikeInbox.BUCKETS;b++)
            redis.opsForValue().set(LikeInbox.prefix(b)+"route:"+article,Long.toString(route.generation()));
        db.update("UPDATE like_write_route SET mode='REDIS' WHERE article_id=?",article);
    }
}
