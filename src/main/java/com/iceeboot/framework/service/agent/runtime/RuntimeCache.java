package com.iceeboot.framework.service.agent.runtime;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.function.Function;

/**
 * 有容量和绝对寿命限制的节点内缓存。加载失败不入缓存，不在锁内调用外部服务。
 * @author CodeIcee
 */
public final class RuntimeCache<K, V> {
    private final LinkedHashMap<K, Entry<V>> values = new LinkedHashMap<>(16, 0.75f, true);
    private final int capacity;
    private final long lifetime;

    /** @author CodeIcee */
    private record Entry<V>(long created, V value) {}

    /** 限制单节点持有的快照和连接数量。 */
    public RuntimeCache(int capacity, Duration lifetime) {
        this.capacity = capacity;
        this.lifetime = lifetime.toNanos();
    }

    /** 热点读取不延长密钥与快照寿命。 */
    public V get(K key, Function<K, V> load) {
        synchronized (values) {
            Entry<V> entry = values.get(key);
            if (entry != null && System.nanoTime() - entry.created() < lifetime) return entry.value();
            values.remove(key);
        }
        V loaded = load.apply(key);
        if (loaded == null) return null;
        synchronized (values) {
            values.put(key, new Entry<>(System.nanoTime(), loaded));
            if (values.size() > capacity) values.pollFirstEntry();
        }
        return loaded;
    }
}
