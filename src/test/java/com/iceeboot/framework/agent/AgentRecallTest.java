package com.iceeboot.framework.agent;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.framework.dto.create.agent.AgentRecallDTO;
import com.iceeboot.framework.dto.update.agent.MemoryRequest;
import com.iceeboot.framework.mapper.agent.*;
import com.iceeboot.framework.model.agent.*;
import com.iceeboot.framework.model.agent.memory.MemoryData.*;
import com.iceeboot.framework.service.agent.impl.*;
import com.iceeboot.framework.service.agent.memory.*;
import com.iceeboot.framework.service.agent.runtime.*;
import com.iceeboot.framework.service.agent.support.AgentJsonCodec;
import com.iceeboot.framework.service.system.ISysUserService;
import com.iceeboot.framework.vo.agent.AgentRecallVO;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.ToolSchema;
import io.agentscope.core.tool.Toolkit;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

import static com.iceeboot.framework.enums.agent.MemoryScope.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 使用真实会话、发布版本、画像和 Harness 验证只读召回。
 * @author CodeIcee
 */
class AgentRecallTest {
    private AgentFixture fixture;
    private MemorySettingsService settings;
    private MemoryProfileService profiles;
    private AgentRecallServiceImpl recall;
    private AgentRecallTools tools;
    private AgentView agent;
    private long agentId;
    private final Caller caller = new Caller("7", "session");

    /** 每个用例独立建库，避免复用上一个用户的会话。 */
    @BeforeEach
    void setup() throws Exception {
        fixture = new AgentFixture();
        var dataSource = new DataSourceTransactionManager(fixture.jdbc.getDataSource());
        var mapper = fixture.mapper(AgentMemoryMapper.class);
        var codec = new AgentJsonCodec(fixture.json);
        var jobs = fixture.mapper(AgentMemoryJobMapper.class);
        settings = AgentFixture.transactional(fixture.memorySettings(), dataSource);
        profiles = AgentFixture.transactional(
                new MemoryProfileService(mapper, jobs, settings, codec, fixture.secrets), dataSource);
        var memory = new MemoryRecallService(profiles, settings, mapper, fixture.secrets, codec);
        recall = new AgentRecallServiceImpl(fixture.conversations(), fixture.store, fixture.conversationMapper(),
                memory, fixture.secrets, codec);
        tools = new AgentRecallTools(recall, codec);
        agent = fixture.save("recall", fixture.model().id(), List.of(), List.of(), List.of(), List.of(), false, null);
        agentId = agent.draft().id();
    }

    /** 用真实会话服务写入测试轮次，失败的助手消息及对应用户提问均不可召回。 */
    private void turn(PublishedAgent release, String user, String session, String input, String output, String status) {
        var conversations = fixture.conversations();
        var row = conversations.open(agentId, user, session, release, "归档");
        String run = UUID.randomUUID().toString();
        conversations.begin(row, run, input);
        conversations.finish(row, run, output, status);
        conversations.release(row, run);
    }

    /** 共享会话名不能跨用户、跨智能体或通过篡改游标访问原文。 */
    @Test
    void historyUsesOnlyCommittedTurnsAndBindsCursorToTheSearch() {
        var release = fixture.publish(agent);
        assertThat(recall.hasHistory(agentId, "7", "s")).isFalse();
        turn(release, "7", "s", "旅行失败", "旅行失败回复", "FAILED");
        assertThat(recall.hasHistory(agentId, "7", "s")).isFalse();
        turn(release, "8", "s", "旅行他人", "他人的内容", "SUCCEEDED");
        turn(release, "7", "other", "旅行其他会话", "其他内容", "SUCCEEDED");
        for (int i = 0; i < 8; i++) turn(release, "7", "s", "旅行" + i, "答复", "SUCCEEDED");
        var request = new AgentRecallDTO("HISTORY", "旅行", null, null);
        var first = recall.search(agentId, "7", "s", request);
        assertThat(first.items()).extracting(AgentRecallVO.Item::text)
                .containsExactly("旅行7", "旅行6", "旅行5", "旅行4", "旅行3", "旅行2");
        var second = new AgentRecallDTO("HISTORY", "旅行", first.nextCursor(), null);
        var page = recall.search(agentId, "7", "s", second);
        assertThat(page.items()).extracting(AgentRecallVO.Item::text).containsExactly("旅行1", "旅行0");
        assertThat(page.nextCursor()).isNull();
        assertThatThrownBy(() -> recall.search(agentId, "8", "s", second)).hasMessage(ResponseMessage.Agent.REQUEST_INVALID);
        assertThatThrownBy(() -> recall.search(agentId, "7", "other", second)).hasMessage(ResponseMessage.Agent.REQUEST_INVALID);
        assertThatThrownBy(() -> recall.search(agentId + 1, "7", "s", request)).hasMessage(ResponseMessage.Agent.SESSION_NOT_FOUND);
        assertThatThrownBy(() -> recall.search(agentId, "7", "s", new AgentRecallDTO("HISTORY", "旅行", "fake", null)))
                .hasMessage(ResponseMessage.Agent.REQUEST_INVALID);
        var percent = new AgentRecallDTO("HISTORY", "%", null, null);
        assertThat(recall.search(agentId, "7", "s", percent).items()).isEmpty();
    }

    /** 命中上下文可以从头展开，分页边界不切断 Unicode 代理对。 */
    @Test
    void historyExpandsLongMessagesWithoutSplittingSurrogatePairs() {
        var release = fixture.publish(agent);
        String longMessage = "甲".repeat(3999) + "🥝" + "乙".repeat(2000) + "ABC 旅行";
        turn(release, "7", "s", "问", longMessage, "SUCCEEDED");
        var hit = recall.search(agentId, "7", "s", new AgentRecallDTO("HISTORY", "abc 旅行", null, null))
                .items().getFirst();
        assertThat(hit.truncated()).isTrue();
        assertThat(hit.text()).endsWith("ABC 旅行");
        var first = recall.search(agentId, "7", "s", new AgentRecallDTO("HISTORY", "abc", null, hit.messageId()));
        var second = recall.search(agentId, "7", "s",
                new AgentRecallDTO("HISTORY", "abc", first.nextCursor(), hit.messageId()));
        assertThat(second.items().getFirst().text()).startsWith("🥝");
        assertThat(first.items().getFirst().text() + second.items().getFirst().text()).isEqualTo(longMessage);
        assertThat(second.nextCursor()).isNull();
        turn(release, "8", "s", "abc", "其他原文", "SUCCEEDED");
        var stolen = new AgentRecallDTO("HISTORY", "abc", null, hit.messageId());
        assertThat(recall.search(agentId, "8", "s", stolen).items()).isEmpty();
    }

    /** 读取范围由已发布策略与当前授权取交集，字段遗忘、停用、撤销均立即生效。 */
    @Test
    void memoryRespectsPublishedPoliciesFieldGrantsAndForgetting() {
        var policy = new MemoryRequest.PolicyDTO(0, true, false, "测试", Map.of("city", FieldType.TEXT, "food", FieldType.TEXT));
        var before = fixture.publish(agent);
        settings.save(AGENT_USER, agentId, policy);
        settings.save(USER, agentId, policy);
        settings.share("7", agentId, new MemoryRequest.GrantDTO(0, Set.of("city"), Set.of("food")));
        var release = fixture.publish(agent);
        turn(before, "7", "previous", "问", "回答", "SUCCEEDED");
        turn(release, "7", "s", "问", "回答", "SUCCEEDED");
        profiles.edit(USER, 0, "7", "city", "黄山", 0);
        profiles.edit(USER, 0, "7", "food", "黄瓜", 2);
        profiles.edit(AGENT_USER, agentId, "7", "city", "黄冈", 0);
        var request = new AgentRecallDTO("MEMORY", "黄", null, null);
        assertThat(recall.search(agentId, "7", "s", request).items()).extracting(AgentRecallVO.Item::text)
                .containsExactly("黄冈", "黄山");
        assertThat(recall.search(agentId, "7", "previous", request).items()).extracting(AgentRecallVO.Item::text)
                .containsExactly("黄山");
        settings.share("7", agentId, new MemoryRequest.GrantDTO(1, Set.of(), Set.of()));
        profiles.edit(AGENT_USER, agentId, "7", "city", null, 2);
        assertThat(recall.search(agentId, "7", "s", request).items()).isEmpty();
        settings.save(AGENT_USER, agentId, new MemoryRequest.PolicyDTO(1, false, false, "停用", policy.fields()));
        assertThat(recall.canReadMemory(release, "7")).isFalse();
    }

    /** 挂载工具时排除定时任务、子智能体和空白会话。 */
    @Test
    void noPrivateToolsForAnonymousOrDelegatedRuns() {
        var release = fixture.publish(agent);
        var toolkit = new Toolkit();
        tools.register(toolkit, release, caller, "empty",
                new RunRecorder("r", "", release, caller, fixture.store, new AtomicInteger()));
        assertThat(toolkit.getToolNames()).doesNotContain("recall_history", "agent_memory_search");
        turn(release, "7", "s", "提问", "答复", "SUCCEEDED");
        tools.register(toolkit, release, new Caller("7", null), "s",
                new RunRecorder("r", "", release, caller, fixture.store, new AtomicInteger()));
        tools.register(toolkit, release, caller, "s",
                new RunRecorder("r", "parent", release, caller, fixture.store, new AtomicInteger()));
        assertThat(toolkit.getToolNames()).doesNotContain("recall_history", "agent_memory_search");
        tools.register(toolkit, release, caller, "s",
                new RunRecorder("r", "", release, caller, fixture.store, new AtomicInteger()));
        assertThat(toolkit.getToolNames()).contains("recall_history").doesNotContain("agent_memory_search");
    }

    /** 使用与实际运行相同的 Harness，只替换模型 HTTP 请求。 */
    private AgentExecutionServiceImpl execution(AgentModelFactory models, AgentRunControl control) {
        when(models.options(any(), any())).thenReturn(GenerateOptions.builder().build());
        var harness = new HarnessRuntimeFactory(models, fixture.properties, fixture.secrets, fixture.store,
                mock(ISysUserService.class), fixture.conversations());
        ReflectionTestUtils.setField(harness, "recallTools", tools);
        return new AgentExecutionServiceImpl(fixture.store, harness, models, fixture.properties, fixture.json,
                fixture.quota(), control, fixture.conversations(), fixture.files());
    }

    /** 真实调用链中，模型可以查到较早的原文，工具事件和账本里只保留本轮摘要。 */
    @Test
    void harnessRetrievesOriginalTextAndDoesNotPersistTheRawResult() {
        var release = fixture.publish(agent);
        turn(release, "7", "s", "旅行目的地是布拉格", "记录了", "SUCCEEDED");
        var models = mock(AgentModelFactory.class);
        var calls = new AtomicInteger();
        when(models.create(any(), any())).thenReturn(HarnessExecutionTest.model((messages, schemas) -> {
            assertThat(schemas).extracting(ToolSchema::getName).contains("recall_history");
            if (calls.getAndIncrement() == 0) {
                assertThat(fixture.store.json(messages)).doesNotContain("布拉格");
                return HarnessExecutionTest.tool("recall_history", Map.of("query", "旅行"));
            }
            assertThat(fixture.store.json(messages)).contains("旅行目的地是布拉格", "本会话原文");
            return HarnessExecutionTest.text("收到", 10, 3);
        }));
        try (var control = new AgentRunControl(fixture.store, fixture.properties)) {
            var service = execution(models, control);
            var result = service.invoke("recall", new InvokeRequest("上次提到哪里？", "s"), caller);
            assertThat(result.output()).isEqualTo("收到");
            assertThat(calls).hasValue(2);
            var detail = fixture.store.runDetail(result.runId());
            assertThat(fixture.store.json(detail.modelCalls())).doesNotContain("布拉格");
            var events = fixture.conversations().progress(agentId, "7", "s", result.runId());
            assertThat(fixture.store.json(events)).doesNotContain("布拉格");
            when(models.create(any(), any())).thenReturn(HarnessExecutionTest.model((messages, schemas) -> {
                assertThat(fixture.store.json(messages)).doesNotContain("布拉格");
                return HarnessExecutionTest.text("新一轮", 2, 1);
            }));
            service.invoke("recall", new InvokeRequest("开始新任务", "s"), caller);
        }
    }

    /** 只有已采纳的历史事实可以查到，遗忘后即使重新填写字段也不能读取旧事实。 */
    @Test
    void memoryToolFindsOlderAcceptedFactsBeyondTheCurrentProfile() {
        settings.save(AGENT_USER, agentId, new MemoryRequest.PolicyDTO(0, true, false, "地点",
                Map.of("city", FieldType.TEXT)));
        fixture.publish(agent);
        profiles.edit(AGENT_USER, agentId, "7", "city", "泉州西街", 0);
        fixture.jdbc.update("UPDATE t_agent_memory_change SET origin='MODEL' WHERE status='APPLIED'");
        profiles.edit(AGENT_USER, agentId, "7", "city", "厦门", 2);
        var models = mock(AgentModelFactory.class);
        var calls = new AtomicInteger();
        when(models.create(any(), any())).thenReturn(HarnessExecutionTest.model((messages, schemas) -> {
            assertThat(schemas).extracting(ToolSchema::getName).contains("agent_memory_search");
            if (calls.getAndIncrement() == 0) {
                assertThat(fixture.store.json(messages)).contains("厦门").doesNotContain("泉州西街");
                return HarnessExecutionTest.tool("agent_memory_search", Map.of("query", "西街"));
            }
            assertThat(fixture.store.json(messages)).contains("泉州西街", "历史值");
            return HarnessExecutionTest.text("好的", 10, 3);
        }));
        try (var control = new AgentRunControl(fixture.store, fixture.properties)) {
            var result = execution(models, control).invoke("recall", new InvokeRequest("还记得吗？", "s"), caller);
            assertThat(calls).hasValue(2);
            assertThat(fixture.store.json(fixture.store.runDetail(result.runId()).modelCalls())).doesNotContain("泉州西街");
        }
        var query = new AgentRecallDTO("MEMORY", "西街", null, null);
        fixture.jdbc.update("UPDATE t_agent_memory_change SET status='PENDING' WHERE origin='MODEL'");
        assertThat(recall.search(agentId, "7", "s", query).items()).isEmpty();
        fixture.jdbc.update("UPDATE t_agent_memory_change SET status='APPLIED' WHERE origin='MODEL'");
        profiles.edit(AGENT_USER, agentId, "7", "city", null, 3);
        profiles.edit(AGENT_USER, agentId, "7", "city", "海口", 4);
        assertThat(recall.search(agentId, "7", "s", query).items()).isEmpty();
    }
}
