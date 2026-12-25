package com.iceeboot.framework.agent;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.framework.enums.agent.*;
import com.iceeboot.framework.model.agent.*;
import com.iceeboot.framework.service.agent.impl.AgentExecutionServiceImpl;
import com.iceeboot.framework.service.agent.runtime.*;
import com.iceeboot.framework.service.system.ISysUserService;
import io.agentscope.core.model.GenerateOptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import static com.iceeboot.framework.agent.HarnessExecutionTest.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 使用实际 Harness 和数据库，模型、外部工具均在本机模拟。
 * @author CodeIcee
 */
class AgentPlanTest {
    private AgentFixture fixture;
    private AgentModelFactory models;
    private AgentExecutionServiceImpl execution;
    private final Caller caller = new Caller("1", "local");

    /** 复用实际装配和进度记录。 */
    @BeforeEach
    void setup() throws Exception {
        fixture = new AgentFixture();
        models = mock(AgentModelFactory.class);
        when(models.options(any(), any())).thenReturn(GenerateOptions.builder().build());
        var factory = new HarnessRuntimeFactory(models, fixture.properties, fixture.secrets, fixture.store,
                mock(ISysUserService.class), fixture.conversations());
        execution = new AgentExecutionServiceImpl(fixture.store, factory, models, fixture.properties, fixture.json,
                fixture.quota(), new AgentRunControl(fixture.store, fixture.properties), fixture.conversations(), fixture.files());
    }

    /** 保存带有当前验收要求的版本。 */
    private PublishedAgent publish(Map<String, ?> limits) {
        var skill = fixture.configs.saveCapability(new Capability(null, CapabilityKind.SKILL, "brief",
                "摘要", "生成简报", true, new SkillConfig("BRIEF_ONLY_MARKER", Map.of(), List.of()), null, null, null));
        var spec = fixture.draft("writer", fixture.model().id(), List.of(skill.id()), List.of(), List.of(), List.of(), false, null);
        ObjectNode fields = fixture.json.valueToTree(spec);
        fields.put("planMode", true);
        fields.set("runLimits", fixture.json.valueToTree(limits));
        return fixture.publish(fixture.configs.saveAgent(fixture.json.convertValue(fields, AgentSpec.class)));
    }

    /** 同一会话只对当前轮次注入选定技能正文，拒绝未绑定技能。 */
    @Test
    void selectsBoundSkillOnlyForThisTurn() {
        var agent = publish(Map.of()).agent().id();
        var count = new AtomicInteger();
        when(models.create(any(), any())).thenReturn(model((messages, tools) -> {
            var input = fixture.store.json(messages);
            if (count.incrementAndGet() == 1) assertThat(input).contains("BRIEF_ONLY_MARKER");
            else assertThat(input).doesNotContain("BRIEF_ONLY_MARKER");
            return text("简报", 8, 2);
        }));
        var first = execution.invoke("writer", new InvokeRequest("做摘要", "mine", List.of(), List.of("brief"), null), caller);
        assertThat(fixture.conversations().progress(agent, "1", "mine", first.runId()))
                .anyMatch(event -> event.type() == AgentProgressType.SKILLS && event.text().contains("brief"));
        execution.invoke("writer", new InvokeRequest("讲个故事", "mine"), caller);
        assertThatThrownBy(() -> execution.invoke("writer",
                new InvokeRequest("无权限", "mine", List.of(), List.of("private"), null), caller))
                .hasMessage(ResponseMessage.Agent.SKILL_NOT_BOUND);
        assertThat(count).hasValue(2);
    }

    /** 一次额外模型请求只允许改写正文，工具和费用仍由运行时统一控制。 */
    @Test
    void reviewsOnlyOnceAndBillsBothCalls() {
        publish(Map.of("reviewCriteria", "必须有标题", "maxModelRequests", 2));
        var count = new AtomicInteger();
        when(models.create(any(), any())).thenReturn(model((messages, tools) -> {
            if (count.incrementAndGet() == 1) return text("正文", 8, 2);
            assertThat(tools).isEmpty();
            assertThat(fixture.store.json(messages)).contains("必须有标题", "正文");
            return text("REWRITE\n标题\n正文", 12, 4);
        }));
        var result = execution.invoke("writer", new InvokeRequest("做摘要", "mine"), caller);
        assertThat(result.output()).isEqualTo("标题\n正文");
        assertThat(result.inputTokens()).isEqualTo(20);
        assertThat(result.outputTokens()).isEqualTo(6);
        assertThat(count).hasValue(2);
    }

    /** 不能借助复核超出根任务模型请求上限。 */
    @Test
    void cannotBypassBudget() {
        publish(Map.of("reviewCriteria", "需要摘要", "maxModelRequests", 1));
        when(models.create(any(), any())).thenReturn(model((messages, tools) -> text("摘要", 3, 1)));
        assertThatThrownBy(() -> execution.invoke("writer", new InvokeRequest("任务", "mine"), caller))
                .hasMessage(ResponseMessage.Agent.EXECUTION_MODEL_BUDGET_EXCEEDED);
    }

    /** 模拟模型为每次工具调用分配独立标识。 */
    private io.agentscope.core.model.ChatResponse todo(String status) {
        Map<String, Object> args = Map.of("todos", List.of(
                Map.of("content", "整理材料", "status", "completed"),
                Map.of("content", "生成简报", "status", status)));
        return io.agentscope.core.model.ChatResponse.builder().id(java.util.UUID.randomUUID().toString())
                .content(List.of(io.agentscope.core.message.ToolUseBlock.builder().id("call_" + status)
                        .name("todo_write").input(args).content(fixture.store.json(args)).build()))
                .finishReason("tool_calls").build();
    }

    /** 确认真实的任务清单事件能落库，拒绝未完成计划并从上一次中断续接。 */
    @Test
    void resumesOnlyLatestFailedPlan() {
        var agent = publish(Map.of("requirePlan", true)).agent().id();
        var files = fixture.files();
        String file1 = files.uploadForCode("writer", caller, "mine", "first.txt", "FIRST_DOCUMENT".getBytes()).id();
        String file2 = files.uploadForCode("writer", caller, "mine", "second.txt", "SECOND_DOCUMENT".getBytes()).id();
        var count = new AtomicInteger();
        when(models.create(any(), any())).thenReturn(model((messages, tools) -> {
            int call = count.incrementAndGet();
            if (call == 1) return todo("in_progress");
            if (call == 3) {
                assertThat(fixture.store.json(messages)).contains("接续中断的工作", "整理材料", "BRIEF_ONLY_MARKER")
                        .containsSubsequence("SECOND_DOCUMENT", "FIRST_DOCUMENT");
                return todo("completed");
            }
            return text("简报", 4, 2);
        }));
        assertThatThrownBy(() -> execution.invoke("writer", new InvokeRequest("做简报", "mine", List.of(file2, file1), List.of("brief"), null), caller))
                .hasMessage(ResponseMessage.Agent.PLAN_INCOMPLETE);
        var rows = fixture.conversations().messages(agent, "1", "mine", Long.MAX_VALUE);
        var run = rows.getLast().getRunId();
        assertThat(fixture.conversations().progress(agent, "1", "mine", run))
                .anyMatch(event -> event.type() == AgentProgressType.PLAN && event.text().contains("in_progress"));
        var next = new InvokeRequest("继续", "mine", List.of(), List.of(), run);
        assertThat(execution.invoke("writer", next, caller).output()).isEqualTo("简报");
        assertThatThrownBy(() -> execution.invoke("writer", next, caller)).hasMessage(ResponseMessage.Agent.PLAN_UNAVAILABLE);
        assertThat(count).hasValue(4);
    }
}
