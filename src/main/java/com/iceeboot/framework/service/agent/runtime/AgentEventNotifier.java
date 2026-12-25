package com.iceeboot.framework.service.agent.runtime;

import com.iceeboot.framework.model.agent.AgentProgress;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.redis.connection.stream.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.*;

/** 事务提交后唤醒订阅者。通知允许丢失，游标缺口由持久化事件补齐。
 * @author CodeIcee
 */
@Component
public class AgentEventNotifier {
    private static final String STREAM = "iceeboot:agent:job-signals:v1";
    private static final DefaultRedisScript<String> APPEND = new DefaultRedisScript<>(
            "return redis.call('XADD',KEYS[1],'MAXLEN','~',2048,'*','run',ARGV[1],'node',ARGV[2])", String.class);
    private final ConcurrentMap<String, Set<Reader>> readers = new ConcurrentHashMap<>();
    private final String node = java.util.UUID.randomUUID().toString();
    private final StringRedisTemplate redis;
    private final ThreadPoolExecutor publisher = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(256), Thread.ofVirtual().name("agent-signal-publish").factory(),
            new ThreadPoolExecutor.DiscardPolicy());
    private volatile Thread listener;

    /** 轻量部署或测试环境缺少 Redis 时仍支持本地通知。 */
    public AgentEventNotifier(ObjectProvider<StringRedisTemplate> templates) {
        redis = templates.getIfAvailable();
    }

    /** 每节点共享一个阻塞读，避免每个 SSE 连接占用一个 Redis 连接。 */
    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        if (redis != null) listener = Thread.ofVirtual().name("agent-signal-read").start(this::listen);
    }

    /** 跨节点只广播执行编号，不传输入、输出、身份或访问令牌。 */
    @SuppressWarnings("unchecked")
    private void listen() {
        ReadOffset offset = ReadOffset.latest();
        var options = StreamReadOptions.empty().count(128).block(Duration.ofSeconds(1));
        while (!Thread.currentThread().isInterrupted()) {
            try {
                var records = redis.opsForStream().read(options, StreamOffset.create(STREAM, offset));
                if (records == null) continue;
                for (var record : records) {
                    offset = ReadOffset.from(record.getId());
                    if (node.equals(record.getValue().get("node"))) continue;
                    signal(String.valueOf(record.getValue().get("run")), List.of());
                }
            } catch (RuntimeException unavailable) {
                // Redis 暂时不可用时由读端低频核对数据库，避免持续重连。
                java.util.concurrent.locks.LockSupport.parkNanos(TimeUnit.SECONDS.toNanos(3));
            }
        }
    }

    /** 本节点直接传递已提交批次，远程慢连接不会阻塞模型。 */
    public void publish(String id, List<AgentProgress> batch) {
        signal(id, batch);
        if (redis == null || listener == null) return;
        publisher.execute(() -> {
            try {
                redis.execute(APPEND, List.of(STREAM), id, node);
            } catch (RuntimeException unavailable) {
                // 数据已提交，不能因通知失败将成功的执行标成失败。
            }
        });
    }

    /** 只缓存最近一批，读者落后时使用事件表补齐。 */
    private void signal(String id, List<AgentProgress> batch) {
        var subscribers = readers.get(id);
        if (subscribers == null) return;
        for (Reader reader : subscribers) {
            if (!batch.isEmpty()) reader.latest = batch;
            reader.wakeup.offer(Boolean.TRUE);
        }
    }

    /** 先注册后读取数据库，消除历史回放与实时订阅之间的空窗。 */
    public Reader subscribe(String id) {
        Reader reader = new Reader(id);
        readers.compute(id, (key, current) -> {
            if (current == null) current = ConcurrentHashMap.newKeySet();
            current.add(reader);
            return current;
        });
        return reader;
    }

    /** 每个读者最多积压一个唤醒信号。
     * @author CodeIcee
     */
    public final class Reader implements AutoCloseable {
        private final String id;
        private final BlockingQueue<Boolean> wakeup = new ArrayBlockingQueue<>(1);
        private volatile List<AgentProgress> latest = List.of();

        /** 关联已经鉴权的任务编号。 */
        private Reader(String id) {
            this.id = id;
        }

        /** 等待变化，通知丢失时至多三秒后重新核对。 */
        public List<AgentProgress> await() throws InterruptedException {
            wakeup.poll(3, TimeUnit.SECONDS);
            return latest;
        }

        /** 最后一名读者离开后立即删除本地通道。 */
        @Override
        public void close() {
            readers.computeIfPresent(id, (key, current) -> {
                current.remove(this);
                if (current.isEmpty()) return null;
                return current;
            });
            wakeup.offer(Boolean.TRUE);
        }
    }

    /** 停机后停止发布和读取。 */
    @PreDestroy
    public void close() {
        if (listener != null) listener.interrupt();
        publisher.shutdownNow();
    }
}
