package com.iceeboot.framework.service.agent.runtime;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.enums.agent.AgentProgressType;
import com.iceeboot.framework.enums.agent.CapabilityKind;
import com.iceeboot.framework.model.agent.*;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.core.tool.mcp.McpClientWrapper;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 用内存客户端测试真实 Toolkit 注册、目录校验和连接回收。
 * @author CodeIcee
 */
class McpSessionPoolTest {
    private final Clock clock = mock(Clock.class);
    private final RunRecorder recorder = mock(RunRecorder.class);
    private final Caller caller = new Caller("user", "request");
    private final Capability server = server("docs", "header");
    private final List<McpClientWrapper> connections = new ArrayList<>();

    /** 构造发布版本中的单个 MCP 服务。 */
    private Capability server(String code, String credential) {
        return new Capability(1L, CapabilityKind.MCP, code, code, "", true, null, null,
                new McpConfig("https://example.invalid/mcp", Map.of("Authorization", credential), List.of("search")), null);
    }

    /** 模拟 SDK 初始化后的目录缓存。 */
    private McpClientWrapper connect(Capability capability) {
        var client = mock(McpClientWrapper.class);
        var tool = tool("search", "查询");
        when(client.initialize()).thenReturn(Mono.empty());
        when(client.getCachedTool("search")).thenReturn(tool);
        when(client.listTools()).thenReturn(Mono.just(List.of(tool, tool("delete", "未授权"))));
        when(client.callTool(anyString(), anyMap(), any())).thenReturn(Mono.just(mock(McpSchema.CallToolResult.class)));
        connections.add(client);
        return client;
    }

    /** 创建含对象参数的远程工具签名。 */
    private McpSchema.Tool tool(String name, String description) {
        return McpSchema.Tool.builder().name(name).description(description)
                .inputSchema(new McpSchema.JsonSchema("object", Map.of(), List.of(), false, null, null))
                .build();
    }

    /** 使用真实的 SDK 注册逻辑核对权限过滤与名称空间。 */
    private McpClientWrapper register(McpSessionPool pool, String release, String session, Caller current,
                                      Capability... services) {
        var agent = mock(AgentSpec.class);
        when(agent.id()).thenReturn(10L);
        PublishedAgent published = new PublishedAgent(release, 1, agent, null, List.of(services), List.of());
        var toolkit = new Toolkit();
        List<AutoCloseable> resources = new ArrayList<>();
        pool.register(published, current, session, toolkit, recorder, resources);
        assertThat(toolkit.getToolNames()).contains("docs__search").doesNotContain("docs__delete", "broken__search");
        assertThat(resources).hasSize(1);
        return (McpClientWrapper) resources.getFirst();
    }

    /** 同一登录会话可以复用，旧视图关闭不得影响其他轮次。 */
    @Test
    void reusesHealthyConnectionsAndReconnectsOnlyForActualToolCalls() {
        when(clock.instant()).thenReturn(Instant.EPOCH);
        try (var pool = new McpSessionPool(this::connect, clock)) {
            var first = register(pool, "v1", "session", caller, server);
            first.close();
            var second = register(pool, "v1", "session", caller, server);
            var client = connections.getFirst();
            verify(client, times(1)).initialize();
            verify(client, never()).listTools();
            assertThatThrownBy(() -> first.callTool("search", Map.of()).block()).isInstanceOf(IceeBootException.class);
            assertThatThrownBy(() -> second.callTool("delete", Map.of()).block()).isInstanceOf(IceeBootException.class);
            var metadata = Map.<String, Object>of("trace", "example");
            second.callTool("search", Map.of(), metadata).block();
            verify(client).callTool("search", Map.of(), metadata);
            when(clock.instant()).thenReturn(Instant.EPOCH.plusSeconds(35));
            second.callTool("search", Map.of()).block();
            verify(client).listTools();
            when(clock.instant()).thenReturn(Instant.EPOCH.plusSeconds(160));
            pool.reap();
            verify(client).close();
            var third = register(pool, "v1", "session", caller, server);
            assertThat(connections).hasSize(1);
            third.callTool("search", Map.of()).block();
            assertThat(connections).hasSize(2);
        }
        verify(connections.getLast()).close();
    }

    /** 版本、用户、会话、用户凭据和服务凭据各自隔离。 */
    @Test
    void scopesConnectionsAndCatalogsByLoginSessionAndConfig() {
        try (var pool = new McpSessionPool(this::connect, Clock.systemUTC())) {
            register(pool, "v1", "session", caller, server);
            register(pool, "v2", "session", caller, server);
            register(pool, "v1", "other", caller, server);
            register(pool, "v1", "session", new Caller("other", caller.accessToken()), server);
            register(pool, "v1", "session", new Caller("user", "rotated"), server);
            register(pool, "v1", "session", caller, server("docs", "rotated"));
            assertThat(connections).hasSize(6);
        }
    }

    /** 一个服务连续故障时仅熔断该服务，健康服务始终保留。 */
    @Test
    void isolatesColdStartFailuresAndOpensCircuit() {
        var attempts = new AtomicInteger();
        var broken = server("broken", "header");
        try (var pool = new McpSessionPool(capability -> {
            if (capability == broken) {
                attempts.incrementAndGet();
                throw new IceeBootException(ResponseMessage.Agent.MCP_CONNECT_FAILED);
            }
            return connect(capability);
        }, Clock.systemUTC())) {
            for (int attempt = 0; attempt < 4; attempt++) {
                register(pool, "v1", "session", caller, broken, server);
                pool.reap();
            }
            assertThat(attempts).hasValue(3);
            verify(recorder, times(4)).progress(eq(AgentProgressType.PHASE_FINISHED), anyString(),
                    eq(""), eq("MCP_broken"), eq(""), eq("SKIPPED"));
        }
    }

    /** 执行失败时不自动重放，不泄露上游错误，失效连接下次重建。 */
    @Test
    void safeFailureDoesNotReplayAnOperation() {
        try (var pool = new McpSessionPool(this::connect, Clock.systemUTC())) {
            var binding = register(pool, "v1", "session", caller, server);
            var failed = connections.getFirst();
            when(failed.callTool("search", Map.of(), null)).thenReturn(Mono.error(new RuntimeException("private")));
            assertThatThrownBy(() -> binding.callTool("search", Map.of()).block())
                    .isInstanceOf(IceeBootException.class).hasMessage(ResponseMessage.Agent.MCP_CONNECT_FAILED);
            assertThat(connections).hasSize(1);
            verify(failed).callTool("search", Map.of(), null);
            verify(failed).close();
            binding.callTool("search", Map.of()).block();
            assertThat(connections).hasSize(2);
        }
    }

    /** 签名工具即使还在目录缓存期，也须拒绝参数变化后继续发送原请求。 */
    @Test
    void verifiesPinnedSchemaImmediatelyBeforeDispatch() {
        var signature = McpToolDirectory.describe(tool("search", "查询")).signature();
        var config = new McpConfig(server.mcp().url(), server.mcp().headers(), List.of("search"), Map.of("search", signature));
        var signed = new Capability(1L, CapabilityKind.MCP, "docs", "docs", "", true, null, null, config, null);
        when(clock.instant()).thenReturn(Instant.EPOCH);
        try (var pool = new McpSessionPool(this::connect, clock)) {
            var binding = register(pool, "v1", "session", caller, signed);
            var client = connections.getFirst();
            binding.callTool("search", Map.of()).block();
            var changed = McpSchema.Tool.builder().name("search").description("查询")
                    .inputSchema(new McpSchema.JsonSchema("object", Map.of("id", Map.of("type", "number")),
                            List.of("id"), false, null, null)).build();
            when(client.listTools()).thenReturn(Mono.just(List.of(changed)));
            assertThatThrownBy(() -> binding.callTool("search", Map.of()).block()).isInstanceOf(IceeBootException.class);
            verify(client, times(1)).callTool(anyString(), anyMap(), any());
            verify(client).close();
        }
    }

    /** 长时间空闲后目录变更不能把旧参数送给新签名。 */
    @Test
    void rejectsChangedSchemaBeforeSending() {
        when(clock.instant()).thenReturn(Instant.EPOCH);
        try (var pool = new McpSessionPool(this::connect, clock)) {
            var binding = register(pool, "v1", "session", caller, server);
            var client = connections.getFirst();
            when(client.listTools()).thenReturn(Mono.just(List.of(tool("search", "改为写操作"))));
            when(clock.instant()).thenReturn(Instant.EPOCH.plusSeconds(45));
            assertThatThrownBy(() -> binding.callTool("search", Map.of()).block())
                    .isInstanceOf(IceeBootException.class);
            verify(client, never()).callTool(anyString(), anyMap(), any());
            verify(client).close();
        }
    }

    /** 关闭池时仍在运行的请求应正常返回，随后释放最后一个使用者的连接。 */
    @Test
    void shutdownDrainsInFlightCall() throws Exception {
        try (var pool = new McpSessionPool(this::connect, Clock.systemUTC())) {
            var binding = register(pool, "v1", "session", caller, server);
            var client = connections.getFirst();
            var entered = new java.util.concurrent.CountDownLatch(1);
            var result = reactor.core.publisher.Sinks.<McpSchema.CallToolResult>one();
            when(client.callTool("search", Map.of(), null)).thenReturn(
                    result.asMono().doOnSubscribe(ignored -> entered.countDown()));
            var completion = binding.callTool("search", Map.of()).toFuture();
            assertThat(entered.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            pool.close();
            verify(client, never()).close();
            result.tryEmitValue(mock(McpSchema.CallToolResult.class));
            assertThat(completion.get(5, java.util.concurrent.TimeUnit.SECONDS)).isNotNull();
            verify(client).close();
        }
    }
}
