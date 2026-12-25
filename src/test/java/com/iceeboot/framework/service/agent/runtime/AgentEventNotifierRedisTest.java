package com.iceeboot.framework.service.agent.runtime;

import com.iceeboot.framework.enums.agent.AgentProgressType;
import com.iceeboot.framework.model.agent.AgentProgress;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.io.IOException;
import java.net.*;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;

/** 仅在指定独立 Redis 可执行文件时运行，禁止使用开发或生产 Redis。
 * @author CodeIcee
 */
@EnabledIfSystemProperty(named = "iceeboot.test.redis-server", matches = ".+")
class AgentEventNotifierRedisTest {
    /** 远程节点在三秒兜底轮询前收到通知，Redis 中不能包含消息正文。 */
    @Test
    void wakesPeerWithoutSendingPayload(@TempDir Path temp) throws Exception {
        int port;
        try (var socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            port = socket.getLocalPort();
        }
        var process = new ProcessBuilder(System.getProperty("iceeboot.test.redis-server"), "--bind", "127.0.0.1",
                "--port", String.valueOf(port), "--save", "", "--appendonly", "no", "--dir", temp.toString())
                .redirectErrorStream(true).redirectOutput(temp.resolve("redis.log").toFile()).start();
        var factory = new LettuceConnectionFactory("127.0.0.1", port);
        try {
            awaitPort(process, port);
            factory.afterPropertiesSet();
            factory.start();
            var redis = new StringRedisTemplate(factory);
            var beans = new DefaultListableBeanFactory();
            beans.registerSingleton("redis", redis);
            var provider = beans.getBeanProvider(StringRedisTemplate.class);
            var local = new AgentEventNotifier(provider);
            var peer = new AgentEventNotifier(provider);
            local.start();
            peer.start();
            try (var remote = peer.subscribe("job"); var direct = local.subscribe("job");
                    var executor = Executors.newVirtualThreadPerTaskExecutor()) {
                Future<List<AgentProgress>> wake = executor.submit(remote::await);
                var event = new AgentProgress(1, AgentProgressType.TEXT_DELTA, "job", "job", "", "code",
                        "执行中", "私密内容", "", "", "RUNNING", 1);
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
                while (!wake.isDone() && System.nanoTime() < deadline) {
                    local.publish("job", List.of(event));
                    Thread.sleep(50);
                }
                assertThat(wake.get(200, TimeUnit.MILLISECONDS)).isEmpty();
                assertThat(direct.await()).containsExactly(event);
                var records = redis.opsForStream().range("iceeboot:agent:job-signals:v1", Range.unbounded());
                assertThat(records).isNotEmpty().allSatisfy(record ->
                        assertThat(record.getValue()).containsOnlyKeys("run", "node").containsEntry("run", "job"));
            } finally {
                local.close();
                peer.close();
            }
        } finally {
            factory.destroy();
            process.destroy();
            if (!process.waitFor(5, TimeUnit.SECONDS)) process.destroyForcibly();
        }
    }

    /** 等待测试子进程就绪。 */
    private void awaitPort(Process process, int port) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (process.isAlive() && System.nanoTime() < deadline) {
            try (var socket = new Socket()) {
                socket.connect(new InetSocketAddress("127.0.0.1", port), 100);
                return;
            } catch (IOException ignored) {
                Thread.sleep(25);
            }
        }
        org.junit.jupiter.api.Assertions.fail("独立 Redis 进程未启动");
    }
}
