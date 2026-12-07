package com.echocyan.qimu.framework.cache;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/** 详情只存在 Redis；同实例合并冷加载，失效时同时撤销在途回填。 */
public class RedisLoadingCache<V> {
    private static final RedisScript<String> BEGIN_LOAD = RedisScript.of("""
            local token = redis.call('GET', KEYS[1])
            if token then return token end
            redis.call('SET', KEYS[1], ARGV[1], 'EX', 60)
            return ARGV[1]
            """, String.class);
    private static final RedisScript<Long> FILL = RedisScript.of("""
            if redis.call('GET', KEYS[2]) ~= ARGV[1] then return 0 end
            redis.call('SET', KEYS[1], ARGV[2], 'PX', ARGV[3])
            return redis.call('DEL', KEYS[2])
            """, Long.class);
    private final Cache<Long, Object> locks = Caffeine.newBuilder().weakValues().build();
    private final String prefix;
    private final Class<V> type;
    private final StringRedisTemplate redis;
    private final JsonMapper json;
    private final BloomFilter bloom;

    RedisLoadingCache(String name, Class<V> type, StringRedisTemplate redis, JsonMapper json, BloomFilter bloom) {
        this.prefix = TwoLevelCache.keyPrefixOf(name);
        this.type = type;
        this.redis = redis;
        this.json = json;
        this.bloom = bloom;
    }

    public V get(long id, Function<Long, V> loader) {
        String key = prefix + id;
        String cached = redis.opsForValue().get(key);
        if (cached != null) return json.readValue(cached, type);
        synchronized (locks.get(id, unused -> new Object())) {
            cached = redis.opsForValue().get(key);
            if (cached != null) return json.readValue(cached, type);
            if (!bloom.mightContain(id)) return null;
            List<String> keys = keys(key);
            String token = redis.execute(BEGIN_LOAD, List.of(keys.get(1)), UUID.randomUUID().toString());
            V value = loader.apply(id);
            String encoded = json.writeValueAsString(value);
            redis.execute(FILL, keys, token, encoded, String.valueOf(TwoLevelCache.ttlOf(encoded).toMillis()));
            return value;
        }
    }

    public void evict(long id) {
        redis.delete(keys(prefix + id));
    }

    private List<String> keys(String key) {
        return List.of(key, "{" + key + "}:load");
    }
}
