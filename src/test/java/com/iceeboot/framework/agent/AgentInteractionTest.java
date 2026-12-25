package com.iceeboot.framework.agent;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.enums.agent.AgentProgressType;
import com.iceeboot.framework.model.agent.*;
import com.iceeboot.framework.service.agent.IAgentJobService;
import com.iceeboot.framework.service.agent.impl.*;
import com.iceeboot.framework.service.agent.runtime.*;
import com.iceeboot.framework.service.agent.security.AgentJobAccess;
import com.iceeboot.framework.service.agent.support.AgentJsonCodec;
import com.iceeboot.framework.service.system.ISysUserService;
import com.iceeboot.framework.vo.agent.AgentInteractionVO;
import com.sun.net.httpserver.HttpServer;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.ChatUsage;
import io.agentscope.core.model.GenerateOptions;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static com.iceeboot.framework.agent.HarnessExecutionTest.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 真实 Harness、任务队列和数据库，外部模型及项目接口在本机模拟。
 * @author CodeIcee
 */
class AgentInteractionTest {
    private static final Caller OWNER = new Caller("1", "token");
    private static final Duration WAIT = Duration.ofSeconds(12);
    private AgentFixture fixture;
    private AgentModelFactory models;
    private AgentRunControl control;
    private AgentEventNotifier notifier;
    private AgentExecutionServiceImpl execution;
    private AgentInteractionServiceImpl interactions;
    private AgentInteractionServiceImpl peer;
    private AgentJobStorage storage;
    private IAgentJobService jobs;
    private HttpServer server;
    private final AtomicInteger requests = new AtomicInteger();

    /** 第二个服务实例模拟刷新后路由到其他节点的答复请求。 */
    @BeforeEach
    void setUp() throws Exception {
        fixture = new AgentFixture();
        models = mock(AgentModelFactory.class);
        when(models.options(any(), any())).thenReturn(GenerateOptions.builder().build());
        control = new AgentRunControl(fixture.store, fixture.properties);
        var codec = new AgentJsonCodec(fixture.json);
        storage = new AgentJobStorage(fixture.jdbc, codec, fixture.secrets);
        interactions = new AgentInteractionServiceImpl(fixture.jdbc, codec, fixture.secrets, storage);
        peer = new AgentInteractionServiceImpl(fixture.jdbc, codec, fixture.secrets, storage);
        var harness = new HarnessRuntimeFactory(models, fixture.properties, fixture.secrets, fixture.store,
                mock(ISysUserService.class), fixture.conversations());
        ReflectionTestUtils.setField(harness, "interactions", interactions);
        execution = new AgentExecutionServiceImpl(fixture.store, harness, models, fixture.properties, fixture.json,
                fixture.quota(), control, fixture.conversations(), fixture.files());
        var access = mock(AgentJobAccess.class);
        when(access.fingerprint(OWNER)).thenReturn("digest");
        when(access.restore("1", "helper", "digest")).thenReturn(OWNER);
        notifier = new AgentEventNotifier(new DefaultListableBeanFactory().getBeanProvider(StringRedisTemplate.class));
        var worker = new AgentJobWorker(storage, execution, access, fixture.properties, control, notifier);
        jobs = new AgentJobServiceImpl(storage, codec, execution, worker, notifier, fixture.properties, access);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/send", exchange -> {
            requests.incrementAndGet();
            exchange.sendResponseHeaders(200, 2);
            exchange.getResponseBody().write(new byte[] {52, 50});
            exchange.close();
        });
        server.start();
    }

    /** 释放每个用例的模拟接口与运行线程。 */
    @AfterEach
    void tearDown() {
        server.stop(0);
        control.close();
        notifier.close();
    }

    /** 从旧版草稿生成包含实际 HTTP 工具的新发布版。 */
    private PublishedAgent publish(List<String> confirmations) {
        var tool = fixture.http("send", "http://127.0.0.1:" + server.getAddress().getPort() + "/send");
        var draft = fixture.draft("helper", fixture.model().id(), List.of(), List.of(tool.id()),
                List.of(), List.of(), false, null);
        var tree = fixture.json.valueToTree(draft);
        var fields = (com.fasterxml.jackson.databind.node.ObjectNode) tree;
        fields.put("askHumanEnabled", true);
        fields.set("confirmTools", fixture.json.valueToTree(confirmations));
        var view = fixture.configs.saveAgent(fixture.json.convertValue(fields, AgentSpec.class));
        assertThat(view.draft().confirmTools()).isEqualTo(confirmations);
        return fixture.publish(view);
    }

    /** 等待首条交互后断开订阅，任务仍须可查可答。 */
    private AgentInteractionVO submitAndWait() {
        var job = jobs.submit("helper", "req", new InvokeRequest("帮我处理", "session"), OWNER);
        var event = jobs.events("helper", job.runId(), 0, OWNER)
                .filter(item -> "WAITING_HUMAN".equals(item.status()) || item.type() == AgentProgressType.ERROR)
                .blockFirst(WAIT);
        assertThat(event).isNotNull();
        assertThat(event.status()).as(event.text()).isEqualTo("WAITING_HUMAN");
        var pending = peer.list("helper", job.runId(), OWNER);
        assertThat(pending).hasSize(1);
        assertThat(pending.getFirst().id()).isEqualTo(event.callId());
        return pending.getFirst();
    }

    /** 校验原任务只产生一个终态，确认流程不重新请求第一轮模型。 */
    private AgentProgress result(String id) {
        return jobs.events("helper", id, 0, OWNER).blockLast(WAIT);
    }

    /** 人工回答交给同一轮工具，控制台摘要与已消费的待办都不存答复正文。 */
    @Test
    void questionContinuesAfterReconnect() {
        assertThat(publish(List.of()).agent().askHumanEnabled()).isTrue();
        var count = new AtomicInteger();
        when(models.create(any(), any())).thenReturn(model((messages, tools) -> {
            if (count.incrementAndGet() == 1) {
                return tool("ask_human", Map.of("question", "选择城市", "options", List.of("北京", "上海")));
            }
            assertThat(fixture.store.json(messages)).contains("杭州");
            return text("已选择", 8, 2);
        }));
        var item = submitAndWait();
        assertThat(item.kind()).isEqualTo("QUESTION");
        assertThat(item.options()).containsExactly("北京", "上海");
        assertThatThrownBy(() -> peer.reply("helper", item.runId(), item.id(), OWNER, null, true))
                .hasMessage(ResponseMessage.Agent.HUMAN_CLOSED);
        peer.reply("helper", item.runId(), item.id(), OWNER, "杭州", null);
        assertThat(result(item.runId()).text()).isEqualTo("已选择");
        assertThat(count).hasValue(2);
        assertThat(fixture.store.runDetail(item.runId()).modelCalls()).allSatisfy(
                call -> assertThat(call.input()).doesNotContain("杭州"));
        assertThat(interactions.list("helper", item.runId(), OWNER).getFirst().status()).isEqualTo("ANSWERED");
        assertThat(fixture.jdbc.queryForObject("SELECT answer_cipher FROM t_agent_interaction", String.class)).isNull();
        assertThat(storage.read(item.runId(), 0)).filteredOn(event -> event.type() == AgentProgressType.TOOL_FINISHED)
                .allSatisfy(event -> assertThat(event.text()).doesNotContain("杭州"));
    }

    /** 模型请求有外部副作用的动作。 */
    private void sendRequest() {
        var count = new AtomicInteger();
        when(models.create(any(), any())).thenReturn(model((messages, tools) -> {
            if (count.incrementAndGet() == 1) return tool("send", Map.of());
            return text("已发送", 5, 3);
        }));
    }

    /** 其他账号、错误任务和重复决定均不得使原操作重复执行。 */
    @Test
    void exactConsentExecutesOnlyOnce() {
        publish(List.of("send"));
        sendRequest();
        var item = submitAndWait();
        assertThat(item.kind()).isEqualTo("CONFIRM");
        assertThat(item.toolName()).isEqualTo("send");
        var other = new Caller("2", "other");
        assertThatThrownBy(() -> peer.list("helper", item.runId(), other)).isInstanceOf(IceeBootException.class);
        assertThatThrownBy(() -> peer.reply("helper", item.runId(), item.id(), other, null, true))
                .hasMessage(ResponseMessage.Agent.HUMAN_CLOSED);
        assertThatThrownBy(() -> peer.reply("wrong", item.runId(), item.id(), OWNER, null, true))
                .hasMessage(ResponseMessage.Agent.HUMAN_CLOSED);
        assertThat(requests).hasValue(0);
        interactions.reply("helper", item.runId(), item.id(), OWNER, null, true);
        assertThatThrownBy(() -> peer.reply("helper", item.runId(), item.id(), OWNER, null, true))
                .hasMessage(ResponseMessage.Agent.HUMAN_CLOSED);
        assertThat(result(item.runId()).text()).isEqualTo("已发送");
        assertThat(requests).hasValue(1);
    }

    /** 用户拒绝时不执行工具，也不把拒绝解释成成功。 */
    @Test
    void refusalStopsBeforeAnySideEffect() {
        publish(List.of("*"));
        sendRequest();
        var item = submitAndWait();
        peer.reply("helper", item.runId(), item.id(), OWNER, null, false);
        assertThat(result(item.runId()).type()).isEqualTo(AgentProgressType.ERROR);
        assertThat(requests).hasValue(0);
    }

    /** 同一批次中即使首项已获授权，第二项被拒时也不得提前执行首项。 */
    @Test
    void holdsEntireBatchUntilEveryCallIsApproved() {
        publish(List.of("send"));
        when(models.create(any(), any())).thenReturn(model((messages, tools) -> ChatResponse.builder()
                .id("batch")
                .content(List.of(
                        ToolUseBlock.builder().id("a").name("send").input(Map.of()).content("{}").build(),
                        ToolUseBlock.builder().id("b").name("send").input(Map.of()).content("{}").build()))
                .usage(new ChatUsage(10, 3, 0.01)).finishReason("tool_calls").build()));
        var first = submitAndWait();
        peer.reply("helper", first.runId(), first.id(), OWNER, null, true);
        var second = jobs.events("helper", first.runId(), 0, OWNER)
                .filter(event -> "WAITING_HUMAN".equals(event.status()) && !first.id().equals(event.callId()))
                .blockFirst(WAIT);
        assertThat(second).isNotNull();
        assertThat(requests).hasValue(0);
        interactions.reply("helper", first.runId(), second.callId(), OWNER, null, false);
        assertThat(result(first.runId()).type()).isEqualTo(AgentProgressType.ERROR);
        assertThat(requests).hasValue(0);
    }

    /** 用户取消原任务后，从其他节点补发授权也不能触发请求。 */
    @Test
    void cancellationInvalidatesPendingApproval() {
        publish(List.of("*"));
        sendRequest();
        var item = submitAndWait();
        jobs.cancel("helper", item.runId(), OWNER);
        assertThatThrownBy(() -> peer.reply("helper", item.runId(), item.id(), OWNER, null, true))
                .hasMessage(ResponseMessage.Agent.HUMAN_CLOSED);
        assertThat(result(item.runId()).type()).isEqualTo(AgentProgressType.ERROR);
        assertThat(peer.list("helper", item.runId(), OWNER).getFirst().status()).isEqualTo("CANCELLED");
        assertThat(requests).hasValue(0);
    }

    /** 过期回答无法生效。 */
    @Test
    void expiresWithoutInvokingTool() {
        publish(List.of("send"));
        sendRequest();
        var item = submitAndWait();
        fixture.jdbc.update("UPDATE t_agent_interaction SET expires_at=0 WHERE id=?", item.id());
        assertThatThrownBy(() -> peer.reply("helper", item.runId(), item.id(), OWNER, null, true))
                .hasMessage(ResponseMessage.Agent.HUMAN_CLOSED);
        assertThat(result(item.runId()).type()).isEqualTo(AgentProgressType.ERROR);
        assertThat(requests).hasValue(0);
    }

    /** 没有待办渠道时必须拒绝，不能隐式同意。 */
    @Test
    void synchronousRunFailsClosed() {
        publish(List.of("*"));
        sendRequest();
        assertThatThrownBy(() -> execution.invoke("helper", new InvokeRequest("请求", "direct"), OWNER))
                .isInstanceOf(IceeBootException.class);
        assertThat(requests).hasValue(0);
    }

    /** 配置了不存在的名称时阻止发布。 */
    @Test
    void rejectsUnknownToolPolicy() {
        assertThatThrownBy(() -> publish(List.of("snd"))).hasMessage(ResponseMessage.Agent.CONFIRM_TOOLS_INVALID);
    }
}
