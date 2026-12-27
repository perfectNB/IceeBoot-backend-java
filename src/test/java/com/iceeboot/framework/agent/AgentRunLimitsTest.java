package com.iceeboot.framework.agent;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.dto.create.agent.AgentDefinitionDTO;
import com.iceeboot.framework.enums.agent.*;
import com.iceeboot.framework.model.agent.*;
import com.iceeboot.framework.service.agent.impl.AgentExecutionServiceImpl;
import com.iceeboot.framework.service.agent.runtime.*;
import com.iceeboot.framework.service.system.ISysUserService;
import com.iceeboot.framework.vo.agent.AgentDefinitionVO;
import com.sun.net.httpserver.HttpServer;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.middleware.ActingInput;
import io.agentscope.core.model.GenerateOptions;
import jakarta.validation.Validation;
import org.junit.jupiter.api.*;
import reactor.core.publisher.Flux;

import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.*;

import static com.iceeboot.framework.agent.HarnessExecutionTest.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 使用真实发布、数据库、Harness 和本地工具验证父子预算及无进展保护。
 * @author CodeIcee
 */
class AgentRunLimitsTest {
    private static final Caller OWNER = new Caller("1", "login");
    private AgentFixture fixture;
    private ModelConfig priced;

    /** 使用每百万输入一元、输出两元的本地计价配置。 */
    @BeforeEach
    void setup() throws Exception {
        fixture = new AgentFixture();
        priced = fixture.configs.saveModel(new ModelConfig(null, "已定价", Provider.GPT, Protocol.OPENAI_CHAT,
                "https://example.invalid", "fake", "priced", 16384, true, null, BigDecimal.ONE, BigDecimal.valueOf(2)));
    }

    /** 模拟控制台从历史版本草稿补充策略。 */
    private AgentSpec limited(AgentSpec draft, Map<String, ?> policy) {
        ObjectNode root = fixture.json.valueToTree(draft);
        root.set("runLimits", fixture.json.valueToTree(policy));
        return fixture.json.convertValue(root, AgentSpec.class);
    }

    /** 保存发布带共享执行策略的根任务。 */
    private PublishedAgent publish(Map<String, ?> policy) {
        var draft = fixture.draft("root", priced.id(), List.of(), List.of(), List.of(), List.of(), false, null);
        return fixture.publish(fixture.configs.saveAgent(limited(draft, policy)));
    }

    /** 给根智能体创建任务和真实用量账本。 */
    private RunRecorder recorder(PublishedAgent release) {
        var recorder = new RunRecorder(null, "", release, OWNER, fixture.store, new AtomicInteger(100));
        recorder.start(List.of());
        return recorder;
    }

    /** 返回一次固定用量，避免测试调用真实外部模型。 */
    private void call(RunRecorder recorder) {
        recorder.observe(model((messages, tools) -> text("完成", 10, 2)))
                .stream(List.of(), List.of(), null).blockLast();
    }

    /** 验证接口转换、极值、无签名旧记录及发布时对费用预算的检查。 */
    @Test
    void validatesAndVersionsLimits() {
        var draft = fixture.draft("draft", priced.id(), List.of(), List.of(), List.of(), List.of(), false, null);
        assertThat(draft.runLimits()).isNull();
        var invalid = limited(draft, Map.of("repeatWarn", 3, "repeatStop", 2));
        assertThatThrownBy(() -> fixture.configs.saveAgent(invalid)).hasMessage(ResponseMessage.Agent.REPEAT_THRESHOLDS_INVALID);
        var dto = fixture.json.convertValue(limited(draft, Map.of("maxCost", -1)), AgentDefinitionDTO.class);
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            assertThat(factory.getValidator().validate(dto)).extracting(v -> v.getPropertyPath().toString())
                    .contains("runLimits.maxCost");
        }
        var unpriced = fixture.draft("free", fixture.model().id(), List.of(), List.of(), List.of(), List.of(), false, null);
        var saved = fixture.configs.saveAgent(limited(unpriced, Map.of("maxCost", 1)));
        assertThatThrownBy(() -> fixture.publish(saved)).hasMessage(ResponseMessage.Agent.LIMIT_PRICE_REQUIRED);
        var release = publish(Map.of("maxTotalTokens", 50));
        var view = fixture.json.convertValue(release.agent(), AgentDefinitionVO.class);
        assertThat(view.getRunLimits().maxTotalTokens()).isEqualTo(50);
        var next = limited(release.agent(), Map.of("maxTotalTokens", 100));
        fixture.configs.saveAgent(next);
        assertThat(fixture.store.release(release.releaseId()).agent().runLimits().maxTotalTokens()).isEqualTo(50);
        assertThat(fixture.store.getAgentByCode("root").draft().runLimits().maxTotalTokens()).isEqualTo(100);
    }

    /** 子任务消耗被合并，跨节点恢复不重置 Token，首个触发拦截的调用不进入账本。 */
    @Test
    void sharesParentBudgetAcrossChildrenAndResume() throws Exception {
        var root = publish(Map.of("maxTotalTokens", 24, "maxModelRequests", 4));
        var parent = recorder(root);
        var child = parent.child(root, OWNER);
        child.start(List.of());
        call(parent);
        call(child);
        String checkpoint = fixture.json.writeValueAsString(parent.budgetState());
        var resumed = recorder(root);
        resumed.restoreBudget(fixture.json.readValue(checkpoint, RunBudget.State.class));
        assertThat(resumed.budgetState().modelsLeft()).isEqualTo(2);
        assertThat(resumed.budgetState().inputs()).isEqualTo(20);
        assertThatThrownBy(() -> call(resumed)).hasMessage(ResponseMessage.Agent.LIMIT_TOKENS);
        assertThat(fixture.store.runDetail(parent.id).modelCalls()).hasSize(2);
    }

    /** 使用真实账本的计费结果，并验证同一用户的新任务仍受当日费用限制。 */
    @Test
    void chargesActualPriceAndRespectsDailyOwnerBoundary() {
        var root = publish(Map.of("maxCost", "0.000014", "maxDailyCost", "0.000014"));
        var parent = recorder(root);
        var child = parent.child(root, OWNER);
        child.start(List.of());
        call(child);
        assertThat(parent.budgetState().cost()).isEqualByComparingTo("0.000014");
        assertThatThrownBy(() -> call(parent)).hasMessage(ResponseMessage.Agent.LIMIT_COST);
        assertThatThrownBy(() -> call(recorder(root))).hasMessage(ResponseMessage.Agent.LIMIT_DAILY_COST);
        assertThat(fixture.store.dailyCost(root.agent().id(), "2")).isEqualByComparingTo(BigDecimal.ZERO);
    }

    /** 首包前失败与备用模型分别计数。没有用量的成功响应不能继续无限计费。 */
    @Test
    void countsFallbackAttemptsAndRefusesUnknownUsage() {
        var root = publish(Map.of("maxModelRequests", 2, "maxInputTokens", 100));
        var parent = recorder(root);
        var child = parent.child(root, OWNER);
        child.start(List.of());
        assertThatThrownBy(() -> parent.observe(model((messages, tools) -> {
            throw new IllegalStateException("模拟首包前连接失败");
        })).stream(List.of(), List.of(), null).blockLast()).isInstanceOf(IllegalStateException.class);
        call(child);
        assertThatThrownBy(() -> call(parent)).hasMessage(ResponseMessage.Agent.EXECUTION_MODEL_BUDGET_EXCEEDED);

        var unavailable = recorder(root);
        unavailable.observe(model((messages, tools) -> io.agentscope.core.model.ChatResponse.builder()
                .id("unknown").content(List.of(io.agentscope.core.message.TextBlock.builder().text("已返回").build()))
                .finishReason("stop").build())).stream(List.of(), List.of(), null).blockLast();
        assertThatThrownBy(() -> call(unavailable)).hasMessage(ResponseMessage.Agent.LIMIT_USAGE_UNKNOWN);
    }

    /** 组合调用必须整批校验，已拒绝的批次不扣次数。 */
    @Test
    void blocksWholeBatchBeforeDispatch() {
        var parent = recorder(publish(Map.of("maxToolCalls", 2, "maxCallsPerTool", 1)));
        var first = ToolUseBlock.builder().name("send").id("first").input(Map.of()).build();
        var other = ToolUseBlock.builder().name("query").id("second").input(Map.of()).build();
        var fired = new AtomicInteger();
        parent.onActing(null, null, new ActingInput(List.of(first)), batch -> Flux.empty()).blockLast();
        assertThatThrownBy(() -> parent.onActing(null, null, new ActingInput(List.of(first)), batch -> {
            fired.incrementAndGet();
            return Flux.empty();
        }).blockLast()).hasMessage(ResponseMessage.Agent.LIMIT_TOOLS);
        assertThatThrownBy(() -> parent.onActing(null, null, new ActingInput(List.of(other, first)), batch -> {
            fired.incrementAndGet();
            return Flux.empty();
        }).blockLast()).hasMessage(ResponseMessage.Agent.LIMIT_TOOLS);
        assertThat(fired).hasValue(0);
        assertThat(parent.budgetState().calls()).isEqualTo(1);
    }

    /** 沙箱工具超时会取消执行流，普通只读工具仍可继续。 */
    @Test
    void capsSandboxExecution() {
        var draft = fixture.draft("box", priced.id(), List.of(), List.of(), List.of(), List.of(), true, 1L);
        var release = new PublishedAgent("release", 1, limited(draft, Map.of("maxSandboxSeconds", 1)),
                priced, List.of(), List.of());
        var parent = new RunRecorder(null, "", release, OWNER, fixture.store, new AtomicInteger(100));
        var shell = ToolUseBlock.builder().name("execute").id("shell").input(Map.of()).build();
        var cancelled = new AtomicBoolean();
        assertThatThrownBy(() -> parent.onActing(null, null, new ActingInput(List.of(shell)),
                batch -> Flux.<io.agentscope.core.event.AgentEvent>never().doOnCancel(() -> cancelled.set(true)))
                .blockLast(Duration.ofSeconds(4))).hasMessage(ResponseMessage.Agent.LIMIT_SANDBOX);
        assertThat(cancelled).isTrue();
        var read = ToolUseBlock.builder().name("query").id("query").input(Map.of()).build();
        parent.onActing(null, null, new ActingInput(List.of(read)), batch -> Flux.empty()).blockLast();
    }

    /** 真实 Harness 反复请求同一工具时，先提示模型，再在执行下一次请求前强制停止。 */
    @Test
    void warnsModelAndStopsRepeatedOperation() throws Exception {
        var requests = new AtomicInteger();
        var warned = new AtomicBoolean();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/data", exchange -> {
            requests.incrementAndGet();
            byte[] body = "42".getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try (var control = new AgentRunControl(fixture.store, fixture.properties)) {
            var remote = fixture.http("lookup", "http://127.0.0.1:" + server.getAddress().getPort() + "/data");
            var draft = fixture.draft("loop", priced.id(), List.of(), List.of(remote.id()), List.of(), List.of(), false, null);
            fixture.publish(fixture.configs.saveAgent(limited(draft, Map.of("repeatWarn", 2, "repeatStop", 4))));
            var models = mock(AgentModelFactory.class);
            when(models.options(any(), any())).thenReturn(GenerateOptions.builder().build());
            when(models.create(any(), any())).thenReturn(model((messages, tools) -> {
                if (fixture.store.json(messages).contains("没有取得进展")) warned.set(true);
                var call = ToolUseBlock.builder().id(UUID.randomUUID().toString()).name("lookup")
                        .input(Map.of()).content("{}").build();
                return io.agentscope.core.model.ChatResponse.builder().id(UUID.randomUUID().toString())
                        .content(List.of(call)).usage(new io.agentscope.core.model.ChatUsage(10, 3, 0.01))
                        .finishReason("tool_calls").build();
            }));
            var harness = new HarnessRuntimeFactory(models, fixture.properties, fixture.secrets,
                    fixture.store, mock(ISysUserService.class), fixture.conversations());
            var service = new AgentExecutionServiceImpl(fixture.store, harness, models, fixture.properties,
                    fixture.json, fixture.quota(), control, fixture.conversations(), fixture.files());
            assertThatThrownBy(() -> service.invoke("loop", new InvokeRequest("查一下", null), OWNER))
                    .isInstanceOf(IceeBootException.class).hasMessage(ResponseMessage.Agent.LIMIT_REPEAT);
            assertThat(warned).isTrue();
            assertThat(requests).hasValue(3);
            assertThat(fixture.store.runs().getFirst().error()).isEqualTo(ResponseMessage.Agent.LIMIT_REPEAT);
        } finally {
            server.stop(0);
        }
    }
}
