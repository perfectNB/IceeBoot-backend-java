package com.iceeboot.framework.service.system.impl;

import com.iceeboot.common.constant.CacheConstants;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.SessionCallback;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.mockito.Mockito.*;

/** 单线程用例只模拟成功提交；WATCH 冲突由独立 Redis 用例覆盖。 */
final class RoutePermissionCacheFixture {
    private RoutePermissionCacheFixture() {}

    @SuppressWarnings("unchecked")
    static void install(RedisTemplate<String, Object> redis, Object initial) {
        var cached = new AtomicReference<>(initial);
        String key = CacheConstants.Auth.URL_PERMISSION_MAPPING_KEY;
        ValueOperations<String, Object> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(key)).thenAnswer(call -> cached.get());
        when(values.setIfAbsent(eq(key), any(), any(Duration.class)))
                .thenAnswer(call -> cached.compareAndSet(null, call.getArgument(1)));
        doAnswer(call -> {
            cached.set(call.getArgument(1));
            return null;
        }).when(values).set(eq(key), any(), any(Duration.class));
        when(redis.delete(key)).thenAnswer(call -> cached.getAndSet(null) != null);
        when(redis.execute(any(SessionCallback.class))).thenAnswer(call ->
                call.<SessionCallback<?>>getArgument(0).execute(redis));
        when(redis.exec()).thenReturn(List.of(true));
    }
}
