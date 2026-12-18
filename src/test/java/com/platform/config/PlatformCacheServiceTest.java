package com.platform.config;

import org.junit.jupiter.api.Test;
import org.redisson.api.RMap;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PlatformCacheServiceTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner();

    @Test
    void localFallbackModeHandlesPutGetEvictPrefixAndClear() {
        PlatformCacheService cache = new PlatformCacheService();
        assertFalse(cache.isRedisBacked());
        assertTrue(cache.isConnected());

        cache.put("appointments:client:1:all", "list-1");
        cache.put("appointments:client:1:range", "list-2");
        cache.put("appointments:client:2:all", "list-3");

        assertTrue(cache.containsKey("appointments:client:1:all"));
        assertFalse(cache.containsKey("missing"));
        assertEquals("list-1", cache.get("appointments:client:1:all"));
        assertNull(cache.get("missing"));
        assertEquals(1, cache.getCacheHitCount());

        cache.evictByPrefix("appointments:client:1:");
        assertFalse(cache.containsKey("appointments:client:1:all"));
        assertFalse(cache.containsKey("appointments:client:1:range"));
        assertTrue(cache.containsKey("appointments:client:2:all"));

        cache.evict("appointments:client:2:all");
        assertFalse(cache.containsKey("appointments:client:2:all"));

        cache.put("keep", "val");
        cache.clear();
        assertFalse(cache.containsKey("keep"));
        assertEquals(0, cache.getCacheHitCount());

        cache.put("keep2", "val2");
        cache.clearAll();
        assertFalse(cache.containsKey("keep2"));
    }

    @Test
    void nullObjectProviderFallsBackToConcurrentHashMap() {
        PlatformCacheService cache = new PlatformCacheService((ObjectProvider<RedissonClient>) null);
        assertFalse(cache.isRedisBacked());
        assertTrue(cache.isConnected());
        cache.put("k", "v");
        assertEquals("v", cache.get("k"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void redissonBackedModeDelegatesDirectlyToNamedRMapAndReportsConnectionState() {
        RedissonClient redissonClient = mock(RedissonClient.class);
        RMap<String, Object> redisMap = mock(RMap.class);
        Map<String, Object> backing = new ConcurrentHashMap<>();

        when(redissonClient.<String, Object>getMap(PlatformCacheService.REDIS_CACHE_MAP_NAME)).thenReturn(redisMap);
        when(redissonClient.isShutdown()).thenReturn(false);
        when(redisMap.put(anyString(), any())).thenAnswer(inv -> backing.put(inv.getArgument(0), inv.getArgument(1)));
        when(redisMap.get(anyString())).thenAnswer(inv -> backing.get(inv.getArgument(0)));
        when(redisMap.containsKey(anyString())).thenAnswer(inv -> backing.containsKey(inv.getArgument(0)));
        when(redisMap.remove(anyString())).thenAnswer(inv -> backing.remove(inv.getArgument(0)));
        when(redisMap.keySet()).thenAnswer(inv -> backing.keySet());
        doAnswer(inv -> {
            backing.clear();
            return null;
        }).when(redisMap).clear();

        PlatformCacheService cache = new PlatformCacheService(redissonClient);
        verify(redissonClient).getMap(PlatformCacheService.REDIS_CACHE_MAP_NAME);
        assertTrue(cache.isRedisBacked());
        assertTrue(cache.isConnected());

        cache.put("journal:client:abc:1", "entry-1");
        cache.put("journal:client:abc:2", "entry-2");
        cache.put("journal:client:xyz:1", "entry-3");

        assertTrue(cache.containsKey("journal:client:abc:1"));
        assertEquals("entry-1", cache.get("journal:client:abc:1"));
        assertNull(cache.get("non-existent"));
        assertEquals(1, cache.getCacheHitCount());

        cache.evictByPrefix("journal:client:abc:");
        assertFalse(cache.containsKey("journal:client:abc:1"));
        assertFalse(cache.containsKey("journal:client:abc:2"));
        assertTrue(cache.containsKey("journal:client:xyz:1"));

        cache.evict("journal:client:xyz:1");
        assertFalse(cache.containsKey("journal:client:xyz:1"));

        cache.put("temp", "value");
        cache.clear();
        verify(redisMap).clear();
        assertFalse(cache.containsKey("temp"));
        assertEquals(0, cache.getCacheHitCount());

        when(redissonClient.isShutdown()).thenReturn(true);
        assertFalse(cache.isConnected());
    }

    @Test
    @SuppressWarnings("unchecked")
    void springContextWiresRedissonClientWhenPresentAndFallsBackWhenAbsent() {
        RedissonClient redissonClient = mock(RedissonClient.class);
        RMap<String, Object> redisMap = mock(RMap.class);
        when(redissonClient.<String, Object>getMap(PlatformCacheService.REDIS_CACHE_MAP_NAME)).thenReturn(redisMap);

        contextRunner
                .withBean(RedissonClient.class, () -> redissonClient)
                .withUserConfiguration(PlatformCacheService.class)
                .run(context -> {
                    PlatformCacheService service = context.getBean(PlatformCacheService.class);
                    assertTrue(service.isRedisBacked());
                });

        contextRunner
                .withUserConfiguration(PlatformCacheService.class)
                .run(context -> {
                    PlatformCacheService service = context.getBean(PlatformCacheService.class);
                    assertFalse(service.isRedisBacked());
                    assertTrue(service.isConnected());
                });
    }
}
