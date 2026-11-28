package com.iceeboot.framework.service.system.impl;

import com.iceeboot.common.constant.CacheConstants;
import com.iceeboot.common.exception.AuthServiceUnavailableException;
import org.springframework.data.redis.core.RedisOperations;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.SessionCallback;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** 热路径一次 GET。回填和旧设置接口均以 WATCH/EXEC 关联读取快照与发布。 */
final class RoutePermissionCache {
    private static final String KEY = CacheConstants.Auth.URL_PERMISSION_MAPPING_KEY;
    private static final Duration TTL = Duration.ofMinutes(CacheConstants.Auth.CACHE_EXPIRE_TIME);
    private static final Map<String, List<String>> LOADING = new HashMap<>(Map.of("loading", List.of()));

    private RoutePermissionCache() {}

    static Map<String, List<String>> read(RedisTemplate<String, Object> redis,
                                           Supplier<Map<String, List<String>>> loader) {
        // 事务内的快照可能早于最近一次已提交变更，不能将它发布给其他请求。
        if (TransactionSynchronizationManager.isActualTransactionActive()) return loader.get();
        Map<String, List<String>> cached = routes(redis.opsForValue().get(KEY));
        return cached != null ? cached : update(redis, loader, null);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, List<String>> routes(Object raw) {
        if (!(raw instanceof Map<?, ?> map)) return null;
        for (Object key : map.keySet()) {
            if (!(key instanceof String route)) return null;
            int separator = route.indexOf(' ');
            if (separator < 1 || !route.startsWith("/", separator + 1)
                    || !AuthCacheServiceImpl.HTTP_METHODS.contains(route.substring(0, separator))) return null;
        }
        return (Map<String, List<String>>) map;
    }

    static Map<String, List<String>> update(RedisTemplate<String, Object> redis,
                                             Supplier<Map<String, List<String>>> loader,
                                             Consumer<Map<String, List<String>>> change) {
        for (int attempt = 0; attempt < 5; attempt++) {
            // DEL 一个不存在的 key 不触发 WATCH。先占位，之后失效操作一定会改变被观察的键。
            redis.opsForValue().setIfAbsent(KEY, LOADING, TTL);
            var result = redis.execute(new SessionCallback<Map<String, List<String>>>() {
                @Override
                @SuppressWarnings("unchecked")
                public <K, V> Map<String, List<String>> execute(RedisOperations<K, V> operations) {
                    var ops = (RedisOperations<String, Object>) operations;
                    ops.watch(KEY);
                    boolean inTransaction = false;
                    try {
                        Object raw = ops.opsForValue().get(KEY);
                        if (raw == null) return null;
                        var current = routes(raw);
                        if (current != null && change == null) return current;

                        var next = new HashMap<>(current == null ? loader.get() : current);
                        if (change != null) change.accept(next);
                        ops.multi();
                        inTransaction = true;
                        ops.opsForValue().set(KEY, next, TTL);
                        var writes = ops.exec();
                        inTransaction = false;
                        return writes == null || writes.isEmpty() ? null : next;
                    } finally {
                        if (inTransaction) ops.discard();
                        else ops.unwatch();
                    }
                }
            });
            if (result != null) return result;
        }
        if (change == null) return loader.get();
        throw new AuthServiceUnavailableException(new IllegalStateException("接口权限缓存已被并发更新"));
    }
}
