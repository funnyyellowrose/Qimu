package com.echocyan.qimu.social.service;

import com.echocyan.qimu.counter.api.IdCount;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.script.RedisScript;
import java.util.*;
import java.time.Duration;

/** 只查询当前关注集合；未知按拉模式，滞回及过渡读取避免切换遗漏。 */
class BigAuthors {
    private final StringRedisTemplate redis;
    private final FollowerGraph graph;
    private final String key;
    private final String outboxPrefix;
    private final long high;
    private final long low;
    private record Mode(boolean pulled,long until) { }
    private final Cache<String,Mode> parsed=Caffeine.newBuilder().maximumSize(4096).build();
    private record SelectionKey(String revision,List<Long> authors) { }
    private record CachedSelection(Selection selection,long until) { }
    private final Cache<SelectionKey,CachedSelection> selections=Caffeine.newBuilder().maximumWeight(131072)
            .weigher((SelectionKey key,CachedSelection value) -> 32+key.authors().size())
            .expireAfterWrite(Duration.ofMinutes(5)).build();
    private static final RedisScript<Long> UPDATE=RedisScript.of("""
            local raw=redis.call('HGET',KEYS[1],ARGV[1])
            local e,v,m,t=-1,-1,0,0
            if raw then e,v,m,t=string.match(raw,'([^:]+):([^:]+):([^:]+):([^:]+)') e=tonumber(e) v=tonumber(v) m=tonumber(m) t=tonumber(t) end
            if not raw and redis.call('EXISTS',KEYS[2])==1 then m=1 end
            local ne,nv=tonumber(ARGV[3]),tonumber(ARGV[4])
            if e>ne or (e==ne and v>=nv) then return 0 end
            local nm=0
            if tonumber(ARGV[2])>=tonumber(ARGV[5]) or (m==1 and tonumber(ARGV[2])>tonumber(ARGV[6])) then nm=1 end
            if m==1 and nm==0 then t=tonumber(ARGV[7])+604800000 end
            redis.call('HSET',KEYS[1],ARGV[1],ARGV[3]..':'..ARGV[4]..':'..nm..':'..t)
            if not raw or m~=nm then redis.call('SET',KEYS[3],ARGV[8]) end
            return 1
            """,Long.class);
    private static final RedisScript<Long> FORCE=RedisScript.of("""
            redis.call('HSET',KEYS[1],ARGV[1],ARGV[2])
            redis.call('SET',KEYS[2],ARGV[3])
            return 1
            """,Long.class);
    BigAuthors(StringRedisTemplate redis,FollowerGraph graph,String prefix,long threshold) {
        this.redis=redis;this.graph=graph;this.key=prefix+":modes";this.outboxPrefix=prefix+":outbox:";this.high=threshold;this.low=Math.max(0,(long)Math.floor(threshold*0.8));
    }
    void update(long author,long count,long epoch,long version) {
        redis.execute(UPDATE,List.of(key,outboxPrefix+author,key+":revision"),String.valueOf(author),String.valueOf(count),String.valueOf(epoch),
                String.valueOf(version),String.valueOf(high),String.valueOf(low),String.valueOf(System.currentTimeMillis()),UUID.randomUUID().toString());
    }
    boolean isBig(long author) {
        Object forced=redis.opsForHash().get(key+":forced",String.valueOf(author));
        if(forced!=null && Long.parseLong(forced.toString())>System.currentTimeMillis())return true;
        Object raw=redis.opsForHash().get(key,String.valueOf(author));
        return raw==null || "1".equals(raw.toString().split(":")[2]);
    }
    record Selection(Set<Long> pulled,Set<Long> warming) { }
    Selection among(Collection<Long> authors) {
        List<Long> ids=List.copyOf(authors);
        String revision=redis.opsForValue().get(key+":revision");
        if(revision==null)return load(ids).selection();
        var cacheKey=new SelectionKey(revision,ids);
        CachedSelection cached=selections.getIfPresent(cacheKey);
        long now=System.currentTimeMillis();
        if(cached!=null && cached.until()>now)return cached.selection();
        CachedSelection loaded=load(ids);
        // UUID 代次避免 Redis 丢失重建后的版本碰撞；加载跨越变更时不发布缓存。
        if(revision.equals(redis.opsForValue().get(key+":revision")))selections.put(cacheKey,loaded);
        return loaded.selection();
    }
    @SuppressWarnings("unchecked")
    private CachedSelection load(List<Long> ids) {
        byte[][] fields=ids.stream().map(String::valueOf).map(value -> value.getBytes(java.nio.charset.StandardCharsets.UTF_8)).toArray(byte[][]::new);
        var replies=redis.executePipelined((RedisCallback<Object>)connection -> {
            connection.hashCommands().hMGet(key.getBytes(java.nio.charset.StandardCharsets.UTF_8),fields);
            connection.hashCommands().hMGet((key+":forced").getBytes(java.nio.charset.StandardCharsets.UTF_8),fields);
            return null;
        });
        List<Object> states=(List<Object>)replies.get(0);
        List<Object> forced=(List<Object>)replies.get(1);
        Set<Long> result=new HashSet<>();
        Set<Long> warming=new HashSet<>();
        long now=System.currentTimeMillis();
        long until=Long.MAX_VALUE;
        for(int i=0;i<ids.size();i++) {
            Object raw=states.get(i);
            long forcedUntil=forced.get(i)==null?0:Long.parseLong(forced.get(i).toString());
            boolean forcedPull=forcedUntil>now;
            if(forcedPull)until=Math.min(until,forcedUntil);
            if(raw==null)result.add(ids.get(i));
            else {
                Mode mode=parsed.get(raw.toString(),value -> {
                    String[] parts=value.split(":");
                    return new Mode("1".equals(parts[2]),Long.parseLong(parts[3]));
                });
                boolean fallback=mode.until()>now || forcedPull;
                if(mode.until()>now)until=Math.min(until,mode.until());
                if(mode.pulled() || fallback)result.add(ids.get(i));
                if(!mode.pulled() && fallback)warming.add(ids.get(i));
            }
        }
        return new CachedSelection(new Selection(Set.copyOf(result),Set.copyOf(warming)),until);
    }
    void forcePull(long author){redis.execute(FORCE,List.of(key+":forced",key+":revision"),String.valueOf(author),
            String.valueOf(System.currentTimeMillis()+604800000L),UUID.randomUUID().toString());}
    void rebuildIfAbsent() {
        redis.opsForValue().setIfAbsent(key+":revision",UUID.randomUUID().toString());
        if(Boolean.TRUE.equals(redis.hasKey(key+":ready")))return;
        long after=0;
        while(true) {
            List<IdCount> page=graph.countFollowersAfter(after,1000);
            if(page==null || page.isEmpty())break;
            page.forEach(row -> update(row.id(),row.count(),-1,0));
            after=page.getLast().id();
        }
        redis.opsForValue().set(key+":ready","1");
    }
}
