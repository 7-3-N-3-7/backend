package com.platform.config;

import org.redisson.api.RMap;
import org.redisson.api.RedissonClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Dual-mode cache abstraction: delegates to a distributed Redisson RMap when Redis is configured,
 * and transparently falls back to a local ConcurrentHashMap in tests or Redis-less profiles.
 */
@Service
public class PlatformCacheService {

    private static final Logger log = LoggerFactory.getLogger(PlatformCacheService.class);
    public static final String REDIS_CACHE_MAP_NAME = "edujournal:platform:cache";

    private final RedissonClient redissonClient;
    private final RMap<String, Object> redisMap;
    private final Map<String, Object> localStore = new ConcurrentHashMap<>();
    private final AtomicInteger cacheHitCount = new AtomicInteger(0);

    public PlatformCacheService() {
        this((RedissonClient) null);
    }

    @Autowired
    public PlatformCacheService(ObjectProvider<RedissonClient> redissonClientProvider) {
        this(redissonClientProvider != null ? redissonClientProvider.getIfAvailable() : null);
    }

    public PlatformCacheService(RedissonClient redissonClient) {
        this.redissonClient = redissonClient;
        this.redisMap = redissonClient != null ? redissonClient.getMap(REDIS_CACHE_MAP_NAME) : null;
        if (this.redisMap != null) {
            log.info("PlatformCacheService initialized with Redisson RMap '{}'", REDIS_CACHE_MAP_NAME);
        } else {
            log.info("PlatformCacheService initialized with local ConcurrentHashMap fallback");
        }
    }

    public boolean isRedisBacked() {
        return redisMap != null;
    }

    // Returns true in local fallback mode (redissonClient == null) since in-memory caching is always active.
    public boolean isConnected() {
        return redissonClient == null || !redissonClient.isShutdown();
    }

    private Map<String, Object> backingStore() {
        return redisMap != null ? redisMap : localStore;
    }

    public void put(String key, Object value) {
        backingStore().put(key, value);
    }

    @SuppressWarnings("unchecked")
    public <T> T get(String key) {
        Object value = backingStore().get(key);
        if (value != null) {
            cacheHitCount.incrementAndGet();
            return (T) value;
        }
        return null;
    }

    public boolean containsKey(String key) {
        return backingStore().containsKey(key);
    }

    public void evict(String key) {
        backingStore().remove(key);
    }

    // Snapshot keys before removing to avoid concurrent modification; note this is O(N) and non-atomic across keys.
    public void evictByPrefix(String prefix) {
        Map<String, Object> store = backingStore();
        Set<String> keys = Set.copyOf(store.keySet());
        for (String k : keys) {
            if (k.startsWith(prefix)) {
                store.remove(k);
            }
        }
    }

    public int getCacheHitCount() {
        return cacheHitCount.get();
    }

    public void clear() {
        backingStore().clear();
        cacheHitCount.set(0);
    }

    public void clearAll() {
        clear();
    }
}
