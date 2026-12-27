package com.iceeboot.framework.service.agent.runtime;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.config.agent.AgentProperties;
import com.iceeboot.framework.service.agent.IAgentSandboxPoolService;
import com.iceeboot.framework.service.agent.sandbox.SandboxConnection;
import com.iceeboot.framework.service.agent.sandbox.SandboxConnections;
import com.iceeboot.framework.service.agent.security.AgentSecrets;
import com.iceeboot.framework.service.agent.support.AgentDiagnostics;
import com.iceeboot.framework.service.agent.support.AgentJsonCodec;
import com.iceeboot.framework.vo.agent.AgentSandboxInstanceVO;
import lombok.RequiredArgsConstructor;
import okhttp3.OkHttpClient;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/** 只为有租约的平台保留实例池。按连接指纹恢复其他节点登记的实例。 */
@Service
@RequiredArgsConstructor
public class SandboxPoolDirectory implements IAgentSandboxPoolService {
    private final JdbcTemplate database;
    private final AgentSecrets secrets;
    private final AgentJsonCodec codec;
    private final SandboxConnections connections;
    private final OkHttpClient http = new OkHttpClient();
    private final Map<String, Entry> pools = new ConcurrentHashMap<>();

    private record Entry(SessionSandboxPool pool, AtomicInteger users) {}

    private SandboxPlatform platform(SandboxConnection connection) {
        var settings = new AgentProperties.E2b();
        settings.setApiBaseUrl(connection.endpoint());
        settings.setApiKey(connection.apiKey());
        settings.setDomain(connection.domain());
        return new SandboxPlatform(connection.code(), settings, http);
    }

    /** 延迟启动期间尚无数据库租约，运行结束前仍需保留本机续期服务。 */
    public SessionSandboxPool acquire(SandboxConnection connection, List<AutoCloseable> resources) {
        var platform = platform(connection);
        var entry = pools.compute(platform.fingerprint(), (hash, existing) -> {
            var current = existing == null ? entry(platform) : existing;
            current.users().incrementAndGet();
            return current;
        });
        resources.add(entry.users()::decrementAndGet);
        return entry.pool();
    }

    private Entry entry(SandboxPlatform platform) {
        return new Entry(new SessionSandboxPool(database, secrets, codec, platform, Clock.systemUTC()), new AtomicInteger());
    }

    private void register(SandboxPlatform platform) {
        pools.computeIfAbsent(platform.fingerprint(), ignored -> entry(platform));
    }

    private void discover() {
        var live = new HashSet<>(database.queryForList(
                "SELECT DISTINCT platform_hash FROM t_agent_sandbox_instance WHERE expires_at>?",
                String.class, System.currentTimeMillis()));
        for (String hash : pools.keySet()) {
            if (!live.contains(hash)) pools.computeIfPresent(hash, (key, entry) ->
                    entry.users().get() == 0 ? null : entry);
        }
        var missing = new HashSet<>(live);
        missing.removeAll(pools.keySet());
        if (missing.isEmpty()) return;
        for (String code : List.of("aliyun-e2b", "e2b-compatible")) {
            var platform = platform(connections.resolve(code));
            if (missing.remove(platform.fingerprint())) register(platform);
        }
        if (missing.isEmpty()) return;
        for (var row : connections.stored()) {
            if (!"E2B".equals(row.engine())) continue;
            try {
                var platform = platform(connections.decode(row));
                if (missing.remove(platform.fingerprint())) register(platform);
            } catch (IceeBootException failure) {
                AgentDiagnostics.failure(row.code(), "SANDBOX_POOL", "", failure);
            }
        }
    }

    void reap() {
        database.update("DELETE FROM t_agent_sandbox_instance WHERE expires_at<=?", System.currentTimeMillis());
        discover();
        try (var tasks = Executors.newVirtualThreadPerTaskExecutor()) {
            pools.values().forEach(entry -> tasks.execute(() -> {
                try { entry.pool().reap(); }
                catch (RuntimeException error) { AgentDiagnostics.failure("", "SANDBOX_REAP", "", error); }
            }));
        }
    }

    @Override
    public List<AgentSandboxInstanceVO> instances() {
        discover();
        return pools.values().stream().flatMap(entry -> entry.pool().instances().stream())
                .sorted(Comparator.comparingLong(AgentSandboxInstanceVO::createdAt).reversed()).limit(500).toList();
    }

    @Override
    public void releaseIdle(String id) {
        discover();
        var matches = database.queryForList("SELECT platform_hash FROM t_agent_sandbox_instance WHERE id=?",
                String.class, id);
        var entry = matches.isEmpty() ? null : pools.get(matches.getFirst());
        if (entry == null)
            throw new IceeBootException(409, ResponseMessage.Agent.SANDBOX_NOT_IDLE);
        entry.pool().releaseIdle(id);
    }
}
