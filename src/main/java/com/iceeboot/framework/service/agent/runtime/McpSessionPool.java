package com.iceeboot.framework.service.agent.runtime;

import com.iceeboot.common.circuitbreaker.SimpleCircuitBreaker;
import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.enums.agent.AgentProgressType;
import com.iceeboot.framework.enums.agent.CapabilityKind;
import com.iceeboot.framework.model.agent.*;
import com.iceeboot.framework.service.agent.security.AgentSecrets;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.core.tool.mcp.McpClientBuilder;
import io.agentscope.core.tool.mcp.McpClientWrapper;
import io.agentscope.core.util.JsonUtils;
import io.modelcontextprotocol.spec.McpSchema;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.codec.digest.DigestUtils;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;

/**
 * 同一发布版本和登录会话独占 MCP 连接。目录比连接保留更久，空闲释放后首次调用工具才重连。
 * @author CodeIcee
 */
@Slf4j
final class McpSessionPool implements AutoCloseable {
    private static final int MAX_SESSIONS = 128;
    // 独立调度阻塞式 SDK 等待，避免占满执行模型的 boundedElastic 线程。
    private static final reactor.core.scheduler.Scheduler IO = Schedulers.fromExecutor(Thread::startVirtualThread);
    private static final Duration CHECK_AFTER = Duration.ofSeconds(30);
    private static final Duration IDLE_TIMEOUT = Duration.ofMinutes(2);
    private static final Duration CATALOG_TTL = Duration.ofMinutes(10);
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(15);
    private static final Duration CALL_TIMEOUT = Duration.ofSeconds(30);
    private final Map<Scope, Session> sessions = new LinkedHashMap<>(16, 0.75f, true);
    private final Function<Capability, McpClientWrapper> factory;
    private final Clock clock;
    private boolean closed;

    /** 连接缓存键只保存凭据摘要。
     * @author CodeIcee
     */
    private record Scope(Long agentId, String releaseId, String userId, String sessionId,
                         String identity, String server, String config) {}

    /** 同一个服务按顺序校验目录和发送调用，网络故障只影响该连接。
     * @author CodeIcee
     */
    private static final class Session {
        final ReentrantLock lock = new ReentrantLock();
        final SimpleCircuitBreaker breaker;
        int users;
        McpClientWrapper client;
        Instant lastUse = Instant.EPOCH;
        Instant validUntil = Instant.EPOCH;
        List<McpSchema.Tool> tools = List.of();

        /** 连续三次传输失败后冷却三十秒。 */
        Session(String code) {
            breaker = new SimpleCircuitBreaker("MCP", code, 3, Duration.ofSeconds(30).toMillis());
        }

        /** 摘除故障连接，关闭失败不影响其他服务。 */
        void disconnect() {
            if (client == null) return;
            McpClientWrapper previous = client;
            client = null;
            closeClient(previous);
        }

        /** 隔离单个服务关闭时抛出的传输异常。 */
        static void closeClient(McpClientWrapper previous) {
            try {
                previous.close();
            } catch (RuntimeException error) {
                log.warn("关闭 MCP 连接失败，错误类型={}", error.getClass().getSimpleName());
            }
        }
    }

    /** 使用发布快照中的固定请求头，禁止传递本地登录令牌。 */
    McpSessionPool(AgentSecrets secrets) {
        this(capability -> connect(capability.code(), capability.mcp(), secrets), Clock.systemUTC());
    }

    /** 连接测试和运行期使用完全相同的 HTTP 传输、认证及超时。 */
    static McpClientWrapper connect(String name, McpConfig config, AgentSecrets secrets) {
        var builder = McpClientBuilder.create(name)
                .streamableHttpTransport(config.url())
                .timeout(CALL_TIMEOUT)
                .initializationTimeout(CONNECT_TIMEOUT);
        if (config.headers() != null) {
            config.headers().forEach((key, value) -> builder.header(key, secrets.decrypt(value)));
        }
        return builder.buildAsync().block(CONNECT_TIMEOUT);
    }

    /** 支持替换内存传输和时间源验证生命周期。 */
    McpSessionPool(Function<Capability, McpClientWrapper> factory, Clock clock) {
        this.factory = factory;
        this.clock = clock;
    }

    /** 并发发现不同服务的目录，随后按原绑定顺序在单线程注册，避免并发写入 Toolkit。 */
    void register(PublishedAgent agent, Caller caller, String sessionId, Toolkit toolkit,
                  RunRecorder recorder, List<AutoCloseable> resources) {
        var servers = agent.capabilities().stream()
                .filter(capability -> capability.kind() == CapabilityKind.MCP && capability.enabled()).toList();
        if (servers.isEmpty()) return;
        var bindings = Flux.fromIterable(servers)
                .flatMapSequential(capability -> Mono.fromCallable(() -> bind(agent, caller, sessionId, capability))
                        .subscribeOn(IO)
                        .onErrorResume(error -> {
                            unavailable(recorder, capability.code());
                            return Mono.empty();
                        }), 4)
                .collectList().block();
        if (bindings == null) return;
        for (var binding : bindings) {
            Set<String> previous = new HashSet<>(toolkit.getToolNames());
            String prefix = binding.getName() + "__";
            try {
                List<String> names = binding.tools.stream().map(McpSchema.Tool::name).toList();
                for (String name : names) {
                    if (previous.contains(prefix + name)) throw new IceeBootException(ResponseMessage.Agent.MCP_CONNECT_FAILED);
                }
                toolkit.registration().mcpClient(binding).mcpToolNamePrefix(prefix).enableTools(names).apply();
                resources.add(binding);
            } catch (RuntimeException failure) {
                binding.close();
                if (Thread.currentThread().isInterrupted()) throw failure;
                // SDK 按工具逐个注册，失败时回退本次绑定，保留此前注册的本地和远端工具。
                new HashSet<>(toolkit.getToolNames()).stream().filter(name -> !previous.contains(name))
                        .forEach(toolkit::removeTool);
                unavailable(recorder, binding.getName());
            }
        }
    }

    /** 不把传输异常、请求地址和凭据写入执行记录。 */
    private void unavailable(RunRecorder recorder, String code) {
        recorder.progress(AgentProgressType.PHASE_FINISHED, "MCP 服务不可用，已跳过 · " + code,
                "", "MCP_" + code, "", "SKIPPED");
    }

    /** 初次读取工具签名后，给各轮独立返回只含白名单的 SDK 视图。 */
    private Binding bind(PublishedAgent agent, Caller caller, String sessionId, Capability capability) {
        String identity = DigestUtils.sha256Hex(Objects.toString(caller.accessToken(), ""));
        String config = DigestUtils.sha256Hex(JsonUtils.getJsonCodec().toJson(capability.mcp()));
        Scope scope = new Scope(agent.agent().id(), agent.releaseId(), caller.userId(), sessionId,
                identity, capability.code(), config);
        var tools = use(scope, capability, true, session -> session.tools);
        return new Binding(scope, capability, tools);
    }

    /** 全局锁只保护占用计数和节点容量，繁忙连接不参与淘汰。 */
    private Session acquire(Scope scope) {
        Session evicted = null;
        Session session;
        synchronized (sessions) {
            if (closed) throw new IceeBootException(ResponseMessage.Agent.MCP_CONNECT_FAILED);
            if (!sessions.containsKey(scope) && sessions.size() >= MAX_SESSIONS) {
                Iterator<Session> candidates = sessions.values().iterator();
                while (candidates.hasNext()) {
                    Session candidate = candidates.next();
                    if (candidate.users == 0) {
                        evicted = candidate;
                        candidates.remove();
                        break;
                    }
                }
                if (evicted == null) throw new IceeBootException(ResponseMessage.Agent.MCP_CONNECT_FAILED);
            }
            session = sessions.computeIfAbsent(scope, key -> new Session(key.server()));
            session.users++;
        }
        if (evicted != null) evicted.disconnect();
        return session;
    }

    /** 首次建连必须先完成 SDK 初始化，再从初始化结果取签名，避免重复调用远程 listTools。 */
    private void discover(Session session, Capability capability) {
        List<McpSchema.Tool> allowed = new ArrayList<>();
        if (session.client == null) {
            session.client = factory.apply(capability);
            if (session.client == null) throw new IceeBootException(ResponseMessage.Agent.MCP_CONNECT_FAILED);
            session.client.initialize().block(CONNECT_TIMEOUT);
            for (String name : capability.mcp().allowedTools()) {
                var tool = session.client.getCachedTool(name);
                if (tool != null) allowed.add(tool);
            }
        } else {
            var available = session.client.listTools().block(CONNECT_TIMEOUT);
            if (available == null) throw new IceeBootException(ResponseMessage.Agent.MCP_CONNECT_FAILED);
            for (var tool : available) {
                if (capability.mcp().allowedTools().contains(tool.name())) allowed.add(tool);
            }
        }
        var names = allowed.stream().map(McpSchema.Tool::name).toList();
        if (names.isEmpty() || !names.containsAll(capability.mcp().allowedTools())) {
            throw new IceeBootException(ResponseMessage.Agent.MCP_TOOL_NOT_FOUND.formatted(capability.code()));
        }
        McpToolDirectory.verify(capability.code(), capability.mcp(), allowed);
        session.tools = List.copyOf(allowed);
        session.validUntil = clock.instant().plus(CATALOG_TTL);
    }

    /** 装配只读取工具目录。真实工具调用在连接空闲回收后重新验证远端签名。 */
    private <T> T use(Scope scope, Capability capability, boolean catalogOnly, Function<Session, T> operation) {
        Session session = acquire(scope);
        try {
            session.lock.lockInterruptibly();
            if (Thread.currentThread().isInterrupted()) throw new IceeBootException(ResponseMessage.Agent.EXECUTION_CANCELLED);
            boolean fresh = clock.instant().isBefore(session.validUntil);
            if (catalogOnly && fresh) return operation.apply(session);
            if (!session.breaker.allowRequest()) throw new IceeBootException(ResponseMessage.Agent.MCP_CONNECT_FAILED);
            try {
                // 一段时间没有流量的连接先通过只读的 listTools 验活，失败后不重试业务工具。
                boolean check = !clock.instant().isBefore(session.lastUse.plus(CHECK_AFTER));
                // 已签名工具在实际调用前再次校验，防止缓存期内参数被远端替换。
                boolean verifyCall = !catalogOnly && !capability.mcp().toolSignatures().isEmpty();
                if (session.client == null || !fresh || check || verifyCall) discover(session, capability);
                T result = operation.apply(session);
                session.lastUse = clock.instant();
                session.breaker.onSuccess();
                return result;
            } catch (RuntimeException failure) {
                session.lastUse = clock.instant();
                session.breaker.onFailure();
                session.disconnect();
                throw new IceeBootException(ResponseMessage.Agent.MCP_CONNECT_FAILED);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IceeBootException(ResponseMessage.Agent.EXECUTION_CANCELLED);
        } finally {
            if (session.lock.isHeldByCurrentThread()) session.lock.unlock();
            boolean release;
            synchronized (sessions) {
                session.users--;
                release = closed && session.users == 0;
                if (release) sessions.remove(scope);
            }
            if (release) session.disconnect();
        }
    }

    /** 连接关闭与网络请求都在全局锁外进行。 */
    void reap() {
        List<McpClientWrapper> expired = new ArrayList<>();
        synchronized (sessions) {
            Instant now = clock.instant();
            sessions.values().removeIf(session -> {
                if (session.users != 0) return false;
                if (!closed && now.isBefore(session.lastUse.plus(IDLE_TIMEOUT))) return false;
                if (session.client != null) expired.add(session.client);
                session.client = null;
                return closed || !now.isBefore(session.validUntil);
            });
        }
        expired.forEach(Session::closeClient);
    }

    /** 停机时停止分配，执行中的连接在最后一次归还时关闭。 */
    @Override
    public void close() {
        synchronized (sessions) {
            closed = true;
        }
        reap();
    }

    /** 各轮独立的 MCP 视图，关闭单轮不会销毁池内连接。
     * @author CodeIcee
     */
    private final class Binding extends McpClientWrapper {
        private final Scope scope;
        private final Capability capability;
        private final List<McpSchema.Tool> tools;

        /** 只暴露发布时授权的签名。 */
        Binding(Scope scope, Capability capability, List<McpSchema.Tool> tools) {
            super(scope.server());
            this.scope = scope;
            this.capability = capability;
            this.tools = tools;
            tools.forEach(tool -> cachedTools.put(tool.name(), tool));
        }

        /** SDK 注册时复用已校验的目录。 */
        @Override
        public Mono<Void> initialize() {
            initialized = true;
            return Mono.empty();
        }

        /** 返回当前注册快照。 */
        @Override
        public Mono<List<McpSchema.Tool>> listTools() {
            return Mono.just(tools);
        }

        /** 兼容未提供元数据的 SDK 调用。 */
        @Override
        public Mono<McpSchema.CallToolResult> callTool(String name, Map<String, Object> arguments) {
            return callTool(name, arguments, null);
        }

        /** 保留工具元数据和原始名称，网络异常不重放有副作用的操作。 */
        @Override
        public Mono<McpSchema.CallToolResult> callTool(String name, Map<String, Object> arguments, Map<String, Object> meta) {
            return Mono.fromCallable(() -> {
                if (!initialized || !cachedTools.containsKey(name)) {
                    throw new IceeBootException(ResponseMessage.Agent.MCP_TOOL_NOT_FOUND.formatted(scope.server()));
                }
                return McpSessionPool.this.<McpSchema.CallToolResult>use(scope, capability, false, session -> {
                    if (!session.tools.contains(cachedTools.get(name))) {
                        throw new IceeBootException(ResponseMessage.Agent.MCP_TOOL_NOT_FOUND.formatted(scope.server()));
                    }
                    var result = session.client.callTool(name, arguments, meta).block(CALL_TIMEOUT);
                    if (result == null) throw new IceeBootException(ResponseMessage.Agent.MCP_CONNECT_FAILED);
                    return result;
                });
            }).subscribeOn(IO);
        }

        /** 结束单次装配的调用权限。 */
        @Override
        public void close() {
            initialized = false;
        }
    }
}
