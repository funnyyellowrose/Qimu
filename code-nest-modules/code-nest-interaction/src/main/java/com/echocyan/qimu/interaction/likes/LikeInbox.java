package com.echocyan.qimu.interaction.likes;

import com.echocyan.qimu.common.exception.*;
import com.echocyan.qimu.article.api.ArticleApi;
import com.echocyan.qimu.framework.projection.ProjectionGate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.util.*;

@Service
public class LikeInbox {
    public static final int BUCKETS = 16;
    static final long WINDOW = Duration.ofHours(24).toMillis();
    static final RedisScript<List> ACCEPT = RedisScript.of(new ClassPathResource("likes/accept.lua"),List.class);
    private static final RedisScript<String> REPAIR = RedisScript.of(new ClassPathResource("likes/repair.lua"), String.class);
    static final RedisScript<Long> MEMBER = RedisScript.of("""
        if redis.call('GET',KEYS[5])~=string.match(redis.call('INFO','server'), 'run_id:([%x]+)') then return -1 end
        local tail=redis.call('XREVRANGE',KEYS[1],'+','-','COUNT',1)
        local last=#tail==0 and '0-0' or tail[1][1]
        if redis.call('GET',KEYS[2])~=last or redis.call('GET',KEYS[3])~=ARGV[1] then return -1 end
        return redis.call('SISMEMBER',KEYS[4],ARGV[2])
        """,Long.class);

    public record Receipt(String requestId, String eventId, Boolean liked, String status) {}
    private static final RedisScript<String> LOOKUP = RedisScript.of("""
        local rows=redis.call('XREVRANGE',KEYS[1],'+','-','COUNT',1)
        local tail=#rows==0 and '0-0' or rows[1][1]
        if redis.call('GET',KEYS[2])~=tail or redis.call('GET',KEYS[3])~=
            string.match(redis.call('INFO','server'),'run_id:([%x]+)') then return 'UNKNOWN' end
        return redis.call('GET',KEYS[4])
        """,String.class);
    private final StringRedisTemplate redis;
    private final LikeRoutes routes;
    private final ArticleApi articles;
    private final JdbcTemplate db;
    private final ProjectionGate gate;
    private final int backlog;

    public LikeInbox(StringRedisTemplate redis, LikeRoutes routes, ArticleApi articles, JdbcTemplate db,
                     ProjectionGate gate, @Value("${likes.v2.max-backlog:10000}") int backlog) {
        if (backlog < 1) throw new IllegalArgumentException("max-backlog");
        this.redis=redis; this.routes=routes; this.articles=articles; this.db=db; this.gate=gate; this.backlog=backlog;
    }

    public static int bucket(long user,long article) {
        return Math.floorMod(31*Long.hashCode(article)+Long.hashCode(user),BUCKETS);
    }
    public static String prefix(int bucket) { return "likes:v2:{p"+bucket+"}:"; }
    static String scope(long gen,long article) { return gen+":"+article+":"; }
    static String receiptKey(String prefix,long user,long article,String request) {
        return prefix+"receipt:"+user+":"+article+":"+request;
    }
    private static String latestClickKey(String prefix,long user,long article) {
        return prefix+"latest:"+user+":"+article;
    }

    @Transactional
    public Receipt accept(long user,long article,boolean desired,String key) {
        remaining(key);
        gate.enter();
        var route=routes.lock(article);
        String p=prefix(bucket(user,article));
        if (!route.mode().equals("REDIS")) {
            Receipt prior=committed(user,article,key);
            if (prior!=null) return check(prior,desired);
            throw new BizException(CommonErrorCode.MAINTENANCE);
        }
        String rkey=receiptKey(p,user,article,key);
        if (route.generation()>1) {
            Receipt previous=committed(user,article,key);
            if(previous!=null) return check(previous,desired);
        }
        boolean visible = !desired || articles.findPublished(article).isPresent();
        long author = route.author();
        var keys=List.of(p+"events",p+"applied",p+scope(route.generation(),article)+"members",
                rkey,p+"route:"+article,p+"persisted",p+"incarnation",latestClickKey(p,user,article));
        var reply=redis.execute(ACCEPT,keys,""+route.generation(),""+user,""+article,""+author,
                desired?"1":"0",key,""+WINDOW,""+backlog,visible?"visible":"hidden");
        if(reply!=null && reply.getFirst().equals("STALE"))
            throw new BizException(CommonErrorCode.CONFLICT,"点击序号已过时，请读取当前点赞状态");
        if(reply!=null && reply.getFirst().equals("EXPIRED")) throw new BizException(CommonErrorCode.BAD_REQUEST);
        if(reply!=null && reply.getFirst().equals("HIDDEN")) throw new BizException(CommonErrorCode.NOT_FOUND);
        if(reply==null || !reply.getFirst().equals("OK"))
            throw new BizException(reply!=null && reply.getFirst().equals("CONFLICT")?
                    CommonErrorCode.CONFLICT:CommonErrorCode.DEPENDENCY_UNAVAILABLE);
        return new Receipt(key,reply.get(1).toString(),desired,"ACCEPTED");
    }

    @Transactional
    public void repair(long article,long user,String key) {
        var route=routes.lock(article);
        if(!route.mode().equals("REDIS")) throw new BizException(CommonErrorCode.CONFLICT);
        String p=prefix(bucket(user,article));
        if(!key.matches("[0-9]{13}-[0-9a-fA-F-]{36}")) throw new BizException(CommonErrorCode.BAD_REQUEST);
        String result=redis.execute(REPAIR,List.of(p+"events",p+"applied",p+scope(route.generation(),article)+"members",
                receiptKey(p,user,article,key),p+"route:"+article,p+"incarnation",latestClickKey(p,user,article)),
                ""+article,""+user,key,""+WINDOW);
        if(!"OK".equals(result)) throw new BizException(CommonErrorCode.CONFLICT);
    }

    private static Receipt check(Receipt receipt, boolean desired) {
        if(receipt.liked()!=desired) throw new BizException(CommonErrorCode.CONFLICT);
        return receipt;
    }
    private static Receipt cached(String key,String value) {
        return new Receipt(key,value.substring(2),value.startsWith("1:"),"ACCEPTED");
    }
    public static long remaining(String key) {
        if(key==null || !key.matches("[0-9]{13}-[0-9a-fA-F-]{36}")) throw new BizException(CommonErrorCode.BAD_REQUEST);
        try { UUID.fromString(key.substring(14)); } catch(IllegalArgumentException e) {throw new BizException(CommonErrorCode.BAD_REQUEST);}
        long age=System.currentTimeMillis()-Long.parseLong(key.substring(0,13));
        if(age < -30000 || age>=WINDOW) throw new BizException(CommonErrorCode.BAD_REQUEST);
        return WINDOW-age;
    }
    private Receipt committed(long user,long article,String key) {
        var rows=db.query("SELECT stream_ms,stream_seq,desired FROM like_command_receipt WHERE user_id=? AND article_id=? AND request_id=?",
                (r,n)->new Receipt(key,r.getLong(1)+"-"+r.getLong(2),r.getBoolean(3),"COMMITTED"),user,article,key);
        return rows.isEmpty()?null:rows.getFirst();
    }
    @Transactional
    public Receipt receipt(long user,long article,String key) {
        remaining(key);
        var saved=committed(user,article,key);
        if(saved!=null) return saved;
        var route=routes.lookup(article);
        if(route==null || route.mode().equals("LEGACY")) throw new BizException(CommonErrorCode.NOT_FOUND);
        String p=prefix(bucket(user,article));
        String value=redis.execute(LOOKUP,List.of(p+"events",p+"applied",p+"incarnation",
                receiptKey(p,user,article,key)));
        if ("UNKNOWN".equals(value)) return new Receipt(key,null,null,"UNKNOWN");
        if(value==null) throw new BizException(CommonErrorCode.NOT_FOUND);
        return cached(key,value);
    }
    @Transactional
    public Set<Long> likedArticles(long user, Collection<Long> articles) {
        Set<Long> result = new HashSet<>();
        for (long article : new TreeSet<>(articles)) {
            if (liked(user,article)) result.add(article);
        }
        return result;
    }

    @Transactional
    public boolean liked(long user,long article) {
        var route=routes.lookup(article);
        if(route==null || route.mode().equals("LEGACY"))
            return !db.queryForList("SELECT user_id FROM article_like WHERE user_id=? AND article_id=?",
                    Long.class,user,article).isEmpty();
        if(!route.mode().equals("REDIS")) throw new BizException(CommonErrorCode.MAINTENANCE);
        String p=prefix(bucket(user,article));
        Long state=redis.execute(MEMBER,List.of(p+"events",p+"applied",p+"route:"+article,p+scope(route.generation(),article)+"members",p+"incarnation"),
                ""+route.generation(),""+user);
        if(state==null || state<0) throw new BizException(CommonErrorCode.DEPENDENCY_UNAVAILABLE);
        return state==1;
    }
}
