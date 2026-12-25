package com.iceeboot.framework.agent;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.agent.AgentConsoleExceptionHandler;
import com.iceeboot.common.utils.TokenUtils;
import com.iceeboot.framework.controller.agent.AgentMcpController;
import com.iceeboot.framework.enums.agent.CapabilityKind;
import com.iceeboot.framework.model.agent.*;
import com.iceeboot.framework.service.agent.impl.AgentWorkbenchServiceImpl;
import com.iceeboot.framework.service.agent.runtime.AgentRunControl;
import com.iceeboot.framework.service.agent.security.AgentSecrets;
import com.iceeboot.framework.service.system.ISysUserService;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.*;
import java.util.concurrent.atomic.*;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 本地模拟 Streamable HTTP MCP，覆盖真实 SDK 握手、资源编辑、发布和参数变更。
 * @author CodeIcee
 */
class AgentMcpDiscoveryTest {
    private AgentFixture fixture;
    private HttpServer server;
    private String url;
    private final AtomicInteger listed = new AtomicInteger();
    private final AtomicInteger calls = new AtomicInteger();
    private final AtomicReference<String> type = new AtomicReference<>("string");
    private static final Map<String, String> HEADERS = Map.of("X-Auth", "local-private-value");

    /** 仅在回环地址接收模拟请求。 */
    @BeforeEach
    void setup() throws Exception {
        fixture = new AgentFixture();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/mcp", this::handle);
        server.start();
        url = "http://127.0.0.1:" + server.getAddress().getPort() + "/mcp";
    }

    /** 关闭测试 HTTP 服务。 */
    @AfterEach
    void close() {
        if (server != null) server.stop(0);
    }

    /** 模拟标准 MCP 初始化和目录响应，明确记录意外发出的业务工具调用。 */
    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            if (!"POST".equals(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(405, -1);
                return;
            }
            if (!HEADERS.get("X-Auth").equals(exchange.getRequestHeaders().getFirst("X-Auth"))) {
                exchange.sendResponseHeaders(403, -1);
                return;
            }
            var message = fixture.json.readTree(exchange.getRequestBody());
            var method = message.path("method").asText();
            if (method.startsWith("notifications/")) {
                exchange.sendResponseHeaders(202, -1);
                return;
            }
            Object result;
            if ("initialize".equals(method)) {
                result = Map.of("protocolVersion", message.path("params").path("protocolVersion").asText(),
                        "capabilities", Map.of("tools", Map.of()), "serverInfo", Map.of("name", "test", "version", "1"));
            } else {
                if ("tools/call".equals(method)) calls.incrementAndGet();
                listed.incrementAndGet();
                var tools = new ArrayList<Map<String, Object>>();
                if (!"removed".equals(type.get())) {
                    tools.add(Map.of("name", "search", "description", "查询", "inputSchema", Map.of("type", "object",
                            "properties", Map.of("query", Map.of("type", type.get())))));
                }
                tools.add(Map.of("name", "delete", "description", "删除", "inputSchema", Map.of("type", "object")));
                result = Map.of("tools", tools);
            }
            var body = fixture.json.writeValueAsBytes(Map.of("jsonrpc", "2.0", "id", message.get("id"), "result", result));
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
        }
    }

    /** 获取签名后只绑定选中的工具。 */
    private Capability save(Long id, String endpoint, Map<String, String> headers, Map<String, String> signatures) {
        return fixture.configs.saveCapability(new Capability(id, CapabilityKind.MCP, "office", "测试服务", "",
                true, null, null, new McpConfig(endpoint, headers, List.of("search"), signatures), null));
    }

    /** 校验控制台发现接口、超级管理员身份、凭据遮蔽和无副作用约束。 */
    @Test
    void discoversWithoutSavingOrInvoking() throws Exception {
        var users = mock(ISysUserService.class);
        when(users.getUserRoles(1L)).thenReturn(List.of("superAdmin"));
        var mvc = MockMvcBuilders.standaloneSetup(new AgentMcpController(fixture.mcpsService(), users))
                .setControllerAdvice(new AgentConsoleExceptionHandler()).build();
        String request = fixture.store.json(Map.of("url", url, "headers", HEADERS));
        try (var tokens = mockStatic(TokenUtils.class)) {
            tokens.when(TokenUtils::getCurrentUserId).thenReturn(2L);
            mvc.perform(post("/v1/agent-console/mcps/discover").contentType(MediaType.APPLICATION_JSON).content(request))
                    .andExpect(status().is4xxClientError());
            assertThat(listed).hasValue(0);
            tokens.when(TokenUtils::getCurrentUserId).thenReturn(1L);
            var response = mvc.perform(post("/v1/agent-console/mcps/discover").contentType(MediaType.APPLICATION_JSON)
                            .content(request)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.result[0].name").value("search"))
                    .andExpect(jsonPath("$.result[0].inputSchema.properties.query.type").value("string"))
                    .andReturn().getResponse().getContentAsString();
            assertThat(response).doesNotContain("local-private-value", "X-Auth");
        }
        assertThat(fixture.configs.capabilities(CapabilityKind.MCP)).isEmpty();
        assertThat(calls).hasValue(0);
    }

    /** 预检、发布核对实时签名，拒绝下架或变更，旧的发布快照不受草稿变更影响。 */
    @Test
    void locksSelectedToolsAndRejectsSchemaDrift() {
        var catalog = fixture.configs.discoverMcp(null, url, HEADERS);
        assertThat(catalog).hasSize(2);
        var signature = catalog.getFirst().signature();
        assertThat(signature).matches("[a-f0-9]{64}");
        var signatures = Map.of("search", signature);
        var resource = save(null, url, HEADERS, signatures);
        assertThat(resource.mcp().toolSignatures()).isEqualTo(signatures);
        var masked = resource.mcp().headers();
        assertThat(masked).containsEntry("X-Auth", AgentSecrets.MASK);
        assertThat(fixture.configs.discoverMcp(resource.id(), url, masked)).isEqualTo(catalog);
        var agent = fixture.save("helper", fixture.model().id(), List.of(), List.of(),
                List.of(resource.id()), List.of(), false, null);
        var release = fixture.publish(agent);
        var config = release.capabilities().getFirst().mcp();
        assertThat(config.toolSignatures()).isEqualTo(signatures);
        assertThat(config.allowedTools()).containsExactly("search");
        var workbench = new AgentWorkbenchServiceImpl(fixture.configs, fixture.store, fixture.properties,
                fixture.json, mock(AgentRunControl.class));
        assertThat(workbench.preflight(agent.draft().id()).passed()).isTrue();
        type.set("integer");
        assertThat(workbench.preflight(agent.draft().id()).passed()).isFalse();
        assertThatThrownBy(() -> fixture.publish(agent))
                .hasMessage(ResponseMessage.Agent.MCP_SIGNATURE_CHANGED.formatted("office"));
        type.set("removed");
        assertThatThrownBy(() -> fixture.publish(agent))
                .hasMessage(ResponseMessage.Agent.MCP_TOOL_NOT_FOUND.formatted("office"));
        assertThat(fixture.store.agent(agent.draft().id()).activeReleaseId()).isEqualTo(release.releaseId());
        assertThat(calls).hasValue(0);
    }

    /** 原凭据不能流向新地址，不能把签名连接静默降为旧版白名单。 */
    @Test
    void refusesCredentialReuseAndSilentDowngrade() {
        var signatures = Map.of("search", "a".repeat(64));
        var saved = save(null, url, HEADERS, signatures);
        var masked = saved.mcp().headers();
        assertThatThrownBy(() -> fixture.configs.discoverMcp(saved.id(), url + "/other", masked))
                .hasMessage(ResponseMessage.Agent.MCP_HEADER_REENTER);
        assertThatThrownBy(() -> save(saved.id(), url + "/other", masked, signatures))
                .hasMessage(ResponseMessage.Agent.MCP_HEADER_REENTER);
        assertThatThrownBy(() -> save(saved.id(), url, masked, Map.of()))
                .hasMessage(ResponseMessage.Agent.MCP_SIGNATURE_REQUIRED);
        assertThatThrownBy(() -> save(null, url, HEADERS, Map.of("delete", "b".repeat(64))))
                .hasMessage(ResponseMessage.Agent.MCP_SIGNATURE_REQUIRED);
        assertThat(listed).hasValue(0);
    }
}
