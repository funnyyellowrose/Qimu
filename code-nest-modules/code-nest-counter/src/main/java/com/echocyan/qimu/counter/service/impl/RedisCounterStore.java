package com.echocyan.qimu.counter.service.impl;

import com.echocyan.qimu.counter.api.*;
import com.echocyan.qimu.framework.projection.ProjectionGate;
import com.echocyan.qimu.common.exception.BizException;
import com.echocyan.qimu.common.exception.CommonErrorCode;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.*;

/** 有符号计数、原子领取、租约回收和版本栅栏；新 epoch 使用独立命名空间。 */
@Component
class RedisCounterStore implements SmartInitializingSingleton, CounterRankingApi {
    private final StringRedisTemplate redis;
    private final CounterTables tables;
    private final ProjectionGate gate;
    private final TransactionTemplate tx;
    private final JdbcTemplate jdbc;
    private final List<CounterWorkObserver> observers;
    private final org.springframework.beans.factory.ObjectProvider<CounterProjectionObserver> projections;
    private final org.springframework.beans.factory.ObjectProvider<RankingEligibilitySource> eligibilitySources;

    private static final String DETAIL_PERMITS = "counter:detail:instances";
    private static final List<CounterMetric> DETAIL_METRICS = CounterTables.metrics(CounterTarget.ARTICLE);
    private volatile long detailEpoch = -1;

    /** 在维护事务已独占控制行时撤销所有实例的热读资格。 */
    @org.springframework.context.annotation.Bean
    static com.echocyan.qimu.framework.projection.ProjectionRecoveryCheck revokeDetailPermits(
            StringRedisTemplate redis) {
        return () -> redis.delete(DETAIL_PERMITS);
    }

    private static final RedisScript<List> DETAIL = RedisScript.of("""
            if redis.call('HGET',KEYS[1],ARGV[1]) ~= ARGV[2] or redis.call('GET',KEYS[2]) ~= 'ready'
                or redis.call('HEXISTS',KEYS[3],'_version') == 0 then return {} end
            local counts = redis.call('HMGET',KEYS[3],unpack(ARGV,5))
            for i=1,#counts do
                if not counts[i] then return {} end
            end
            if ARGV[4] == '1' then
                redis.call('HINCRBY',KEYS[3],'view',1)
                redis.call('HINCRBY',KEYS[3],'_version',1)
                redis.call('SADD',KEYS[4],ARGV[3])
                counts = redis.call('HMGET',KEYS[3],unpack(ARGV,5))
            end
            return counts
            """, List.class);

    Counts articleDetailCounts(long articleId, boolean recordView) {
        long epoch = detailEpoch;
        if (epoch >= 0) {
            Counts counts = readDetailCounts(epoch, articleId, recordView);
            if (counts != null) return counts;
        }
        return tx.execute(status -> {
            long active = gate.enter();
            requireAvailable(active);
            ensure(active, CounterTarget.ARTICLE, articleId);
            redis.opsForHash().put(DETAIL_PERMITS, gate.instanceId(), String.valueOf(active));
            redis.expire(DETAIL_PERMITS, java.time.Duration.ofDays(1));
            detailEpoch = active;
            Counts counts = readDetailCounts(active, articleId, recordView);
            if (counts == null) throw new BizException(CommonErrorCode.MAINTENANCE);
            return counts;
        });
    }

    private Counts readDetailCounts(long epoch, long articleId, boolean recordView) {
        var args = new ArrayList<>(List.of(gate.instanceId(), String.valueOf(epoch),
                String.valueOf(articleId), recordView ? "1" : "0"));
        DETAIL_METRICS.forEach(metric -> args.add(CounterTables.field(metric)));
        List<?> values = redis.execute(DETAIL, List.of(DETAIL_PERMITS, "counter:ready:" + epoch,
                key(epoch, CounterTarget.ARTICLE, articleId), work(epoch, "dirty", CounterTarget.ARTICLE)), args.toArray());
        if (values == null || values.isEmpty()) return null;
        var counts = new EnumMap<CounterMetric,Long>(CounterMetric.class);
        for (int i = 0; i < DETAIL_METRICS.size(); i++) {
            counts.put(DETAIL_METRICS.get(i), Math.max(0, Long.parseLong(values.get(i).toString())));
        }
        return new Counts(counts);
    }

    RedisCounterStore(StringRedisTemplate redis, CounterTables tables, ProjectionGate gate,
                      TransactionTemplate tx, JdbcTemplate jdbc, List<CounterWorkObserver> observers,
                      MeterRegistry registry,org.springframework.beans.factory.ObjectProvider<CounterProjectionObserver> projections,
                      org.springframework.beans.factory.ObjectProvider<RankingEligibilitySource> eligibilitySources) {
        this.eligibilitySources=eligibilitySources;
        this.projections=projections;
        this.redis=redis; this.tables=tables; this.gate=gate; this.tx=tx; this.jdbc=jdbc; this.observers=observers;
        registry.gauge("counter.negative.sustained", this, self -> {
            Long count = self.redis.opsForZSet().count(self.prefix(self.gate.state().epoch()) + "negative",
                    Double.NEGATIVE_INFINITY, System.currentTimeMillis()-60_000);
            return count == null ? 0 : count;
        });
    }

    private static final String RANK_UPDATE="""
            if ARGV[5]=='1' then
                local eligibility=redis.call('HGET',KEYS[6],ARGV[3]) or ''
                local count=tonumber(redis.call('HGET',KEYS[1],'like') or '0')
                if string.sub(eligibility,-2)==':1' and count>0 then redis.call('ZADD',KEYS[5],count,ARGV[6])
                else redis.call('ZREM',KEYS[5],ARGV[6]) end
                local t=redis.call('TIME');redis.call('SET',KEYS[7],t[1]*1000+math.floor(t[2]/1000))
            end
            """;
    private static final RedisScript<List> INCREMENT = RedisScript.of("""
            if redis.call('GET',KEYS[8])~='ready' then return {'-2'} end
            for i=7,#ARGV do
                if redis.call('HEXISTS',KEYS[1],ARGV[i])==0 then return {'-1'} end
            end
            if KEYS[3]~='-' and redis.call('EXISTS',KEYS[3])==1 then
                return {'0',redis.call('HGET',KEYS[1],ARGV[1]),redis.call('HGET',KEYS[1],'_version')}
            end
            local value=redis.call('HINCRBY',KEYS[1],ARGV[1],ARGV[2])
            redis.call('HINCRBY',KEYS[1],'_version',1)
            redis.call('SADD',KEYS[2],ARGV[3])
            if KEYS[3]~='-' then redis.call('SET',KEYS[3],1,'EX',86400) end
            if value<0 then redis.call('ZADD',KEYS[4],'NX',ARGV[4],ARGV[3]..':'..ARGV[1])
            else redis.call('ZREM',KEYS[4],ARGV[3]..':'..ARGV[1]) end
            """+RANK_UPDATE+"return {'1',redis.call('HGET',KEYS[1],ARGV[1]),redis.call('HGET',KEYS[1],'_version')}",List.class);
    private static final RedisScript<Long> BACKFILL = RedisScript.of("""
            for i=1,#ARGV,2 do redis.call('HSETNX',KEYS[1],ARGV[i],ARGV[i+1]) end
            return 1
            """,Long.class);
    private static final RedisScript<Long> CLAIM = RedisScript.of("""
            if redis.call('HEXISTS',KEYS[2],ARGV[1])==1 then return 0 end
            if redis.call('SREM',KEYS[1],ARGV[1])==0 then return 0 end
            redis.call('HSET',KEYS[2],ARGV[1],ARGV[2])
            redis.call('ZADD',KEYS[3],ARGV[3],ARGV[1])
            return 1
            """,Long.class);
    private static final RedisScript<Long> ACK = RedisScript.of("""
            if redis.call('HGET',KEYS[1],ARGV[1])~=ARGV[2] then return 0 end
            redis.call('HDEL',KEYS[1],ARGV[1])
            redis.call('ZREM',KEYS[2],ARGV[1])
            return 1
            """,Long.class);
    private static final RedisScript<Long> REAP = RedisScript.of("""
            local ids=redis.call('ZRANGEBYSCORE',KEYS[2],'-inf',ARGV[1],'LIMIT',0,1000)
            for _,id in ipairs(ids) do
                redis.call('HDEL',KEYS[1],id)
                redis.call('ZREM',KEYS[2],id)
                redis.call('SADD',KEYS[3],id)
            end
            return #ids
            """,Long.class);
    private static final RedisScript<Long> RESET = RedisScript.of("""
            redis.call('HSET',KEYS[1],ARGV[1],ARGV[2])
            redis.call('HINCRBY',KEYS[1],'_version',1)
            redis.call('SADD',KEYS[2],ARGV[3])
            redis.call('ZREM',KEYS[3],ARGV[3]..':'..ARGV[1])
            """+RANK_UPDATE+"return 1",Long.class);

    private static final RedisScript<Long> ELIGIBILITY=RedisScript.of("""
            local old=redis.call('HGET',KEYS[2],ARGV[1])
            if old and tonumber(string.match(old,'^(%d+):'))>tonumber(ARGV[2]) then return 0 end
            redis.call('HSET',KEYS[2],ARGV[1],ARGV[2]..':'..ARGV[3])
            local count=tonumber(redis.call('HGET',KEYS[1],'like') or '0')
            if ARGV[3]=='1' and count>0 then redis.call('ZADD',KEYS[3],count,ARGV[4])
            else redis.call('ZREM',KEYS[3],ARGV[4]) end
            local t=redis.call('TIME');redis.call('SET',KEYS[4],t[1]*1000+math.floor(t[2]/1000))
            return 1
            """,Long.class);
    private static final RedisScript<List> TOP=RedisScript.of("""
            if redis.call('GET',KEYS[3])~='ready' or redis.call('GET',KEYS[4])~='ready' then return {'-1'} end
            local rows=redis.call('ZREVRANGE',KEYS[1],0,tonumber(ARGV[1])-1,'WITHSCORES')
            table.insert(rows,1,redis.call('GET',KEYS[2]) or '0')
            return rows
            """,List.class);
    private static String member(long id){return String.format(java.util.Locale.ROOT,"%019d",id);}
    private String ranking(long epoch,String part){return prefix(epoch)+"ranking:likes:"+part;}

    String prefix(long epoch) { return epoch==0 ? "counter:" : "counter:e"+epoch+":"; }
    String key(CounterTarget target,long id) { return key(gate.state().epoch(),target,id); }
    private String key(long epoch,CounterTarget target,long id) { return prefix(epoch)+CounterTables.lower(target.name())+":"+id; }
    private String work(long epoch, String kind, CounterTarget target) {
        return prefix(epoch)+kind+":"+CounterTables.lower(target.name());
    }
    String leaseKey(CounterTarget target) { return work(gate.state().epoch(),"leases",target); }

    @Override public void afterSingletonsInstantiated() {
        gate.register();
        tx.executeWithoutResult(s -> {
            var row=jdbc.queryForMap("SELECT * FROM projection_control WHERE id=1 FOR UPDATE");
            Object initialized=row.get("initialized");
            boolean ready=initialized instanceof Boolean b ? b : ((Number)initialized).intValue()!=0;
            if (!ready) {
                redis.opsForValue().set("counter:ready:0","ready");
                jdbc.update("UPDATE projection_control SET initialized=TRUE WHERE id=1");
            }
            var state=gate.state();
            if("RUNNING".equals(state.state()) && "ready".equals(redis.opsForValue().get("counter:ready:"+state.epoch()))
                    && !Boolean.TRUE.equals(redis.hasKey(ranking(state.epoch(),"ready")))) {
                requireAvailable(state.epoch());rebuildRanking(state.epoch());
            }
        });
    }

    void requireAvailable(long epoch) {
        if (!"ready".equals(redis.opsForValue().get("counter:ready:"+epoch))) {
            throw new BizException(CommonErrorCode.MAINTENANCE);
        }
    }

    void increment(CounterMetric metric,long id,long delta,String messageId) {
        tx.executeWithoutResult(s -> {
            long epoch=gate.enter();
            List<String> keys=List.of(key(epoch,metric.target(),id),work(epoch,"dirty",metric.target()),
                            messageId==null ? "-" : prefix(epoch)+"dedup:"+messageId,prefix(epoch)+"negative",
                            ranking(epoch,"scores"),ranking(epoch,"eligibility"),ranking(epoch,"updated"),"counter:ready:"+epoch);
            List<String> args=new ArrayList<>(List.of(
                    CounterTables.field(metric),String.valueOf(delta),String.valueOf(id),String.valueOf(System.currentTimeMillis()),
                    metric==CounterMetric.ARTICLE_LIKE?"1":"0",metric==CounterMetric.ARTICLE_LIKE?member(id):"-",
                    "_version"));
            CounterTables.metrics(metric.target()).forEach(field -> args.add(CounterTables.field(field)));
            var result=redis.execute(INCREMENT,keys,args.toArray());
            if (result!=null && "-1".equals(result.getFirst().toString())) {
                // 仅冷 Hash 或缺字段需要主库回填；HSETNX 保留尚未落库的增量。
                ensure(epoch,metric.target(),id);
                result=redis.execute(INCREMENT,keys,args.toArray());
            }
            if (result==null || result.size()!=3) throw new BizException(CommonErrorCode.MAINTENANCE);
            long value=Long.parseLong(result.get(1).toString()),version=Long.parseLong(result.get(2).toString());
            // 去重命中仍重放投影回调，修复上次 Lua 成功但回调中断的情况。
            projections.orderedStream().forEach(observer -> observer.changed(metric,id,value,epoch,version));
        });
    }

    Map<Long,Counts> get(CounterTarget target,Collection<Long> ids) {
        if (ids.isEmpty()) return Map.of();
        List<Long> unique=List.copyOf(new LinkedHashSet<>(ids));
        List<CounterMetric> metrics=CounterTables.metrics(target);
        List<String> fields=metrics.stream().map(CounterTables::field).toList();
        Map<Long,Map<?,?>> hashes=tx.execute(s -> {
            long epoch=gate.enter();
            // 就绪检查和热 Hash 共用一次流水线，冷回填仍在维护共享锁内完成。
            List<Object> rows=redis.executePipelined((org.springframework.data.redis.core.RedisCallback<Object>) connection -> {
                connection.stringCommands().get(("counter:ready:"+epoch).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                for(long id:unique)connection.hashCommands().hGetAll(key(epoch,target,id).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                return null;
            });
            if (!"ready".equals(rows.getFirst())) throw new BizException(CommonErrorCode.MAINTENANCE);
            Map<Long,Map<?,?>> loaded=new LinkedHashMap<>();
            for (int i=0;i<unique.size();i++) {
                long id=unique.get(i);
                Map<?,?> row=rows.get(i+1) instanceof Map<?,?> hash?hash:Map.of();
                if(!row.containsKey("_version") || !fields.stream().allMatch(row::containsKey)) {
                    ensure(epoch,target,id);
                    row=redis.opsForHash().entries(key(epoch,target,id));
                }
                loaded.put(id,row);
            }
            return loaded;
        });
        // Redis 数据已取回；无外层事务时先归还连接，再执行纯内存的解析和组装。
        Map<Long,Counts> result=new HashMap<>();
        hashes.forEach((id,row) -> {
            Long.parseLong(row.get("_version").toString());
            Map<CounterMetric,Long> counts=new EnumMap<>(CounterMetric.class);
            for(int i=0;i<metrics.size();i++)counts.put(metrics.get(i),Long.parseLong(row.get(fields.get(i)).toString()));
            result.put(id,new Counts(counts));
        });
        return result;
    }

    Map<Long,Counts> getIfPresent(CounterTarget target,Collection<Long> ids) {
        Map<Long,Counts> result=new HashMap<>();
        for (long id:ids) if (Boolean.TRUE.equals(redis.hasKey(key(target,id)))) result.put(id,snapshot(target,id).counts());
        return result;
    }

    void resetIfPresent(CounterMetric metric,long id,long value) {
        long epoch=gate.enter(); requireAvailable(epoch); ensure(epoch,metric.target(),id);
        redis.execute(RESET,List.of(key(epoch,metric.target(),id),work(epoch,"dirty",metric.target()),prefix(epoch)+"negative","-",
                        ranking(epoch,"scores"),ranking(epoch,"eligibility"),ranking(epoch,"updated")),
                CounterTables.field(metric),String.valueOf(value),String.valueOf(id),"0",metric==CounterMetric.ARTICLE_LIKE?"1":"0",member(id));
        tables.persist(metric.target(),id,snapshot(epoch,metric.target(),id));
    }

    private void ensure(long epoch,CounterTarget target,long id) {
        var values=redis.opsForHash().entries(key(epoch,target,id));
        if (values.containsKey("_version") && CounterTables.metrics(target).stream()
                .allMatch(metric -> values.containsKey(CounterTables.field(metric)))) return;
        var stored=tables.stored(target,id);
        long version=stored.version();
        if (!values.isEmpty() && !values.containsKey("_version")) version++;
        List<String> args=new ArrayList<>(List.of("_epoch",String.valueOf(epoch),"_version",String.valueOf(version)));
        CounterTables.metrics(target).forEach(metric -> {args.add(CounterTables.field(metric));args.add(String.valueOf(stored.counts().get(metric)));});
        redis.execute(BACKFILL,List.of(key(epoch,target,id)),args.toArray());
    }

    CounterTables.Snapshot snapshot(CounterTarget target,long id) { return snapshot(gate.state().epoch(),target,id); }
    private CounterTables.Snapshot snapshot(long epoch,CounterTarget target,long id) {
        var row=redis.opsForHash().entries(key(epoch,target,id));
        if (row.isEmpty() || !row.containsKey("_version")) throw new BizException(CommonErrorCode.MAINTENANCE);
        Map<CounterMetric,Long> values=new EnumMap<>(CounterMetric.class);
        CounterTables.metrics(target).forEach(metric -> values.put(metric,Long.parseLong((String)row.get(CounterTables.field(metric)))));
        return new CounterTables.Snapshot(new Counts(values),epoch,Long.parseLong((String)row.get("_version")));
    }

    record Claim(long epoch,CounterTarget target,long id,String token) { }
    Claim claimOne(CounterTarget target,long id) {
        long epoch=gate.state().epoch();
        String token=UUID.randomUUID().toString();
        Long result=redis.execute(CLAIM,List.of(work(epoch,"dirty",target),work(epoch,"processing",target),work(epoch,"leases",target)),
                String.valueOf(id),token,String.valueOf(System.currentTimeMillis()+30_000));
        return Long.valueOf(1).equals(result) ? new Claim(epoch,target,id,token) : null;
    }

    boolean ack(Claim claim) {
        return Long.valueOf(1).equals(redis.execute(ACK,List.of(work(claim.epoch(),"processing",claim.target()),
                work(claim.epoch(),"leases",claim.target())),String.valueOf(claim.id()),claim.token()));
    }

    void flushOne(CounterTarget target,long id) {
        Claim claim=tx.execute(s -> {
            long epoch=gate.enter(); requireAvailable(epoch);
            Claim claimed=claimOne(target,id);
            if (claimed==null) return null;
            observe("CLAIMED",id);
            ensure(epoch,target,id);
            tables.persist(target,id,snapshot(epoch,target,id));
            observe("BEFORE_COMMIT",id);
            return claimed;
        });
        if (claim==null) return;
        observe("COMMITTED",id);
        observe("BEFORE_ACK",id);
        ack(claim);
    }

    void recoverExpired(CounterTarget target) {
        long epoch=gate.state().epoch();
        redis.execute(REAP,List.of(work(epoch,"processing",target),work(epoch,"leases",target),work(epoch,"dirty",target)),
                String.valueOf(System.currentTimeMillis()));
    }

    @Scheduled(fixedDelayString="${counter.flush-ms:5000}",initialDelayString="${counter.flush-ms:5000}")
    void flush() {
        if (!"RUNNING".equals(gate.state().state())) return;
        for (CounterTarget target:CounterTarget.values()) {
            long epoch=gate.state().epoch();
            recoverExpired(target);
            // 有界扫描，领取不删掉其他 worker 正在处理的新增脏标记。
            try (var cursor=redis.opsForSet().scan(work(epoch,"dirty",target),
                    org.springframework.data.redis.core.ScanOptions.scanOptions().count(1000).build())) {
                int handled=0;
                while (cursor.hasNext() && handled++<1000) flushOne(target,Long.parseLong(cursor.next()));
            }
        }
    }

    private void observe(String stage,long id) { observers.forEach(observer -> observer.reached(stage,id)); }

    @Override public void setEligibility(long articleId,boolean eligible,int visibilityVersion) {
        tx.executeWithoutResult(s -> {long epoch=gate.enter();requireAvailable(epoch);ensure(epoch,CounterTarget.ARTICLE,articleId);
            eligibility(epoch,new RankingEligibilitySource.Eligibility(articleId,eligible,visibilityVersion));});
    }
    private void eligibility(long epoch,RankingEligibilitySource.Eligibility row) {
        redis.execute(ELIGIBILITY,List.of(key(epoch,CounterTarget.ARTICLE,row.articleId()),ranking(epoch,"eligibility"),
                ranking(epoch,"scores"),ranking(epoch,"updated")),String.valueOf(row.articleId()),String.valueOf(row.version()),
                row.eligible()?"1":"0",member(row.articleId()));
    }
    /** 只在控制行独占维护边界内重建指定代次，开放前写就绪标记。 */
    void rebuildRanking(long epoch) {
        redis.delete(List.of(ranking(epoch,"scores"),ranking(epoch,"eligibility"),ranking(epoch,"updated"),ranking(epoch,"ready")));
        for(var source:eligibilitySources.orderedStream().toList()) {
            long after=0;
            while(true) {
                var rows=source.after(after,500);if(rows.isEmpty())break;
                for(var row:rows){ensure(epoch,CounterTarget.ARTICLE,row.articleId());eligibility(epoch,row);}
                after=rows.getLast().articleId();
            }
        }
        redis.opsForValue().setIfAbsent(ranking(epoch,"updated"),String.valueOf(System.currentTimeMillis()));
        redis.opsForValue().set(ranking(epoch,"ready"),"ready");
    }
    @Override public CounterRankingApi.Snapshot top(int limit) {
        if(limit<1 || limit>500)throw new IllegalArgumentException("榜单候选上限 500");
        return tx.execute(s -> {
            long epoch=gate.enter();
            var rows=redis.execute(TOP,List.of(ranking(epoch,"scores"),ranking(epoch,"updated"),ranking(epoch,"ready"),"counter:ready:"+epoch),String.valueOf(limit));
            if(rows==null || rows.isEmpty() || "-1".equals(rows.getFirst().toString()))throw new BizException(CommonErrorCode.MAINTENANCE);
            List<CounterRankingApi.Entry> entries=new ArrayList<>();
            for(int i=1;i<rows.size();i+=2)entries.add(new CounterRankingApi.Entry(Long.parseLong(rows.get(i).toString()),
                    (long)Double.parseDouble(rows.get(i+1).toString())));
            return new CounterRankingApi.Snapshot(entries,Long.parseLong(rows.getFirst().toString()),false);
        });
    }
}

