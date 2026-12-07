package com.echocyan.qimu.social.service;

import com.echocyan.qimu.article.api.ArticleState;
import com.echocyan.qimu.common.result.TimelineCursor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.data.redis.core.script.RedisScript;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.*;

/** 有界发件箱与活跃收件箱；score 为微秒时间，member 为定长 ID。 */
class FeedBoxes {
    static final int OUTBOX_CAP=100;
    static final int INBOX_CAP=500;
    private final StringRedisTemplate redis;
    private final String prefix;
    private final Timer rebuilds;
    FeedBoxes(StringRedisTemplate redis,String prefix,MeterRegistry metrics){
        this.redis=redis;this.prefix=prefix;rebuilds=metrics.timer("feed.inbox.rebuild");
    }
    private String out(long id){return prefix+":outbox:"+id;}
    private String in(long id){return prefix+":inbox:"+id;}
    private String version(long id){return prefix+":inbox-version:"+id;}
    private String member(long id){return String.format(java.util.Locale.ROOT,"%019d",id);}
    private static final RedisScript<Long> ADD=RedisScript.of("""
            if ARGV[4]=='1' and redis.call('EXISTS',KEYS[1])==0 then return 0 end
            redis.call('ZADD',KEYS[1],ARGV[1],ARGV[2])
            redis.call('ZREMRANGEBYRANK',KEYS[1],0,-tonumber(ARGV[3])-1)
            return 1
            """,Long.class);
    private static final RedisScript<Long> RENEW=RedisScript.of("""
            local current=redis.call('GET',KEYS[2])
            if redis.call('EXISTS',KEYS[1])==1 and current and current>=ARGV[1] then
              redis.call('EXPIRE',KEYS[1],604800)
              redis.call('EXPIRE',KEYS[2],604800)
              return 1
            end
            return 0
            """,Long.class);
    private static final RedisScript<Long> MERGE=RedisScript.of("""
            local exists=redis.call('EXISTS',KEYS[1])
            if ARGV[2]=='1' and exists==0 then return 0 end
            local current=redis.call('GET',KEYS[2])
            if ARGV[2]=='0' and exists==1 and current and current>=ARGV[3] then
              redis.call('EXPIRE',KEYS[1],604800)
              redis.call('EXPIRE',KEYS[2],604800)
              return 0
            end
            local args={KEYS[1],#KEYS-1,KEYS[1]}
            for k=3,#KEYS do args[#args+1]=KEYS[k] end
            args[#args+1]='AGGREGATE';args[#args+1]='MAX'
            redis.call('ZUNIONSTORE',unpack(args))
            redis.call('ZREMRANGEBYRANK',KEYS[1],0,-tonumber(ARGV[1])-1)
            -- 裁剪不收缩大合并预分配的字典；仅用保留的最多 500 条重建紧凑索引。
            redis.call('ZUNIONSTORE',KEYS[1],1,KEYS[1],'AGGREGATE','MAX')
            if redis.call('EXISTS',KEYS[1])==0 then redis.call('ZADD',KEYS[1],-1,'-') end
            redis.call('EXPIRE',KEYS[1],604800)
            if ARGV[2]=='0' then redis.call('SET',KEYS[2],ARGV[3],'EX',604800) end
            return 1
            """,Long.class);
    void addToOutbox(ArticleState article) {
        redis.execute(ADD,List.of(out(article.authorId())),String.valueOf(TimelineCursor.of(article.publishedAt(),article.id()).micros()),
                member(article.id()),String.valueOf(OUTBOX_CAP),"0");
    }
    void addToOutboxes(Collection<ArticleState> rows){rows.forEach(this::addToOutbox);}
    boolean outboxesReady(){return Boolean.TRUE.equals(redis.hasKey(prefix+":outbox:ready"));}
    void markOutboxesReady(){redis.opsForValue().set(prefix+":outbox:ready","1");}
    void removeFromOutbox(long author,long article){redis.opsForZSet().remove(out(author),member(article));}
    long pushToInboxes(Collection<Long> users,ArticleState article) {
        long pushed=0;
        for(long user:users) {
            Long count=redis.execute(ADD,List.of(in(user)),String.valueOf(TimelineCursor.of(article.publishedAt(),article.id()).micros()),
                    member(article.id()),String.valueOf(INBOX_CAP),"1");
            if(count!=null)pushed+=count;
        }
        return pushed;
    }
    void mergeOutboxIntoInbox(long user,long author) {
        redis.execute(MERGE,List.of(in(user),version(user),out(author)),String.valueOf(INBOX_CAP),"1","");
    }
    void renewOrRebuildInbox(long user,Collection<Long> authors,long graphVersion) {
        // 定长十进制比较保持 BIGINT 精度，不经过 Lua 的 double。
        String requested=String.format(Locale.ROOT,"%019d",Math.max(0,graphVersion));
        if(Long.valueOf(1).equals(redis.execute(RENEW,List.of(in(user),version(user)),requested)))return;
        List<String> keys=new ArrayList<>();keys.add(in(user));keys.add(version(user));authors.forEach(id -> keys.add(out(id)));
        long started=System.nanoTime();
        Long result=redis.execute(MERGE,keys,String.valueOf(INBOX_CAP),"0",requested);
        if(Long.valueOf(1).equals(result))rebuilds.record(System.nanoTime()-started,java.util.concurrent.TimeUnit.NANOSECONDS);
    }
    @SuppressWarnings("unchecked")
    List<TimelineCursor> readEntries(long user,Collection<Long> pulled,int perBox) {
        List<String> keys=new ArrayList<>();keys.add(in(user));pulled.forEach(id -> keys.add(out(id)));
        Map<Long,TimelineCursor> rows=new HashMap<>();
        // 每批限制箱数，避免关注大量大 V 时管线临时响应放大内存。
        for(int offset=0;offset<keys.size();offset+=64) {
            List<String> batch=keys.subList(offset,Math.min(keys.size(),offset+64));
            var replies=redis.executePipelined((RedisCallback<Object>)connection -> {
                batch.forEach(key -> connection.zSetCommands().zRevRangeWithScores(
                        key.getBytes(java.nio.charset.StandardCharsets.UTF_8),0,perBox-1));
                return null;
            });
            for(Object reply:replies) {
                var entries=(Set<ZSetOperations.TypedTuple<String>>)reply;
                entries.forEach(entry -> {
                    if(!"-".equals(entry.getValue())) {
                        long id=Long.parseLong(entry.getValue());
                        var value=new TimelineCursor(entry.getScore().longValue(),id);
                        rows.merge(id,value,(a,b) -> a.compareTo(b)>=0?a:b);
                    }
                });
            }
        }
        return rows.values().stream().sorted(Comparator.reverseOrder()).limit(INBOX_CAP).toList();
    }
}
