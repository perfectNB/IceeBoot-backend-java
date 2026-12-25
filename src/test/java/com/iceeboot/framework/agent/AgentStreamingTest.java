package com.iceeboot.framework.agent;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.iceeboot.framework.enums.agent.*;
import com.iceeboot.framework.model.agent.*;
import com.iceeboot.framework.service.agent.impl.AgentExecutionServiceImpl;
import com.iceeboot.framework.service.agent.runtime.*;
import com.iceeboot.framework.service.agent.support.AgentProgressPreview;
import com.iceeboot.framework.service.system.ISysUserService;
import io.agentscope.core.message.*;
import io.agentscope.core.model.*;
import org.junit.jupiter.api.*;
import reactor.core.publisher.*;
import reactor.test.StepVerifier;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

class AgentStreamingTest {
    AgentFixture f;
    AgentRunControl control;
    AgentModelFactory models;
    AgentExecutionServiceImpl execution;
    @BeforeEach void setup() throws Exception {
        f = new AgentFixture(); models = mock(AgentModelFactory.class);
        when(models.options(any(), any())).thenReturn(GenerateOptions.builder().build());
        control = new AgentRunControl(f.store, f.properties);
        execution = new AgentExecutionServiceImpl(f.store,
                new HarnessRuntimeFactory(models, f.properties, f.secrets, f.store, mock(ISysUserService.class), f.conversations()),
                models, f.properties, f.json, f.quota(), control, f.conversations(), f.files());
    }
    @AfterEach void close() { control.close(); }
    PublishedAgent publish(String code) {
        return f.publish(f.save(code, f.model().id(), List.of(), List.of(), List.of(), List.of(), false, null));
    }
    Model streaming(Flux<ChatResponse> responses) {
        return new Model() {
            public String getModelName() { return "stream-test"; }
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) { return responses; }
        };
    }
    static ChatResponse chunk(String text, String finish) {
        return ChatResponse.builder().id("reply").content(List.of(TextBlock.builder().text(text).build())).finishReason(finish).build();
    }
    @Test void deliversTextBeforeModelFinishesAndPersistsOrderedProgressWithSessionIsolation() {
        PublishedAgent agent = publish("streaming");
        Sinks.Empty<Void> gate = Sinks.empty();
        when(models.create(any(), any())).thenReturn(streaming(Flux.concat(Flux.just(chunk("第一段", null)), gate.asMono().thenMany(Flux.just(chunk("第二段", "stop"))))));
        List<AgentProgress> events = new CopyOnWriteArrayList<>();
        StepVerifier.create(execution.stream("streaming", new InvokeRequest("你好", "stream_session"), new Caller("1", "token")).doOnNext(events::add))
                .thenConsumeWhile(event -> event.type() != AgentProgressType.TEXT_DELTA)
                .assertNext(event -> { assertThat(event.text()).contains("第一段"); assertThat(f.conversations().messages(agent.agent().id(), "1", "stream_session", Long.MAX_VALUE).getLast().getStatus()).isEqualTo("RUNNING"); })
                .then(() -> gate.tryEmitEmpty())
                .thenConsumeWhile(event -> event.type() != AgentProgressType.RUN_FINISHED)
                .assertNext(event -> assertThat(event.text()).isEqualTo("第一段第二段"))
                .expectComplete().verify(Duration.ofSeconds(10));
        String root = events.getFirst().rootRunId();
        var saved = f.conversations().progress(agent.agent().id(), "1", "stream_session", root);
        assertThat(saved).anyMatch(e -> e.type()==AgentProgressType.PHASE_FINISHED && e.callId().equals("ENVIRONMENT") && e.durationMs()!=null);
        assertThat(saved).filteredOn(e -> e.type()==AgentProgressType.MODEL_FINISHED).hasSize(1).allSatisfy(e -> {
            assertThat(e.durationMs()).isNotNegative();assertThat(e.usageKnown()).isFalse();
        });
        assertThat(saved).anyMatch(e -> e.type()==AgentProgressType.PHASE_FINISHED && e.callId().equals("CONTEXT_RESTORE") && e.durationMs()!=null);
        assertThat(saved).isNotEmpty().noneMatch(e -> e.type() == AgentProgressType.TEXT_DELTA);
        assertThat(saved).extracting(AgentProgress::sequence).isSorted().doesNotHaveDuplicates();
        assertThat(f.conversations().messages(agent.agent().id(), "1", "stream_session", Long.MAX_VALUE).getLast().getContent()).isEqualTo("第一段第二段");
        assertThatThrownBy(() -> f.conversations().progress(agent.agent().id(), "2", "stream_session", root)).hasMessageContaining("会话");
        f.conversations().open(agent.agent().id(), "2", "stream_session", agent, "other");
        assertThat(f.conversations().progress(agent.agent().id(), "2", "stream_session", root)).isEmpty();
    }
    @Test void finishedRunDoesNotPublishLateSdkProgress() {
        var agent=publish("late_progress");
        var recorder=new RunRecorder(null,"",agent,new Caller("1","token"),f.store,new AtomicInteger(10));
        var events=new ArrayList<AgentProgress>();recorder.observeProgress(events::add);
        recorder.start(List.of(new UserMessage("task")));
        recorder.beginStage("initial","准备");
        var child=recorder.child(agent,new Caller("1","token"));child.start(List.of(new UserMessage("child task")));
        recorder.finish("CANCELLED","已取消");
        int count=events.size();
        recorder.progress(AgentProgressType.PHASE,"迟到事件","","","","RUNNING");
        recorder.beginStage("late","迟到阶段");recorder.endStage("late","SUCCEEDED");
        child.progress(AgentProgressType.PHASE,"迟到子任务","","","","RUNNING");child.finish("CANCELLED","已取消");
        assertThat(events).hasSize(count);
        assertThat(events.getLast().type()).isEqualTo(AgentProgressType.AGENT_FINISHED);
    }
    @Test void longConversationCompactsThroughMeteredModelWithoutChangingVisibleHistory() {
        f.properties.getContext().setCompactTriggerTokens(4096);
        f.properties.getContext().setKeepRecentTokens(1024);
        var agent = publish("compact_context");
        AtomicInteger summaries = new AtomicInteger();
        when(models.create(any(),any())).thenReturn(HarnessExecutionTest.model((messages,tools) -> {
            if (messages.stream().anyMatch(m -> m.getTextContent().contains("Context Extraction Assistant"))) {
                summaries.incrementAndGet();
                return HarnessExecutionTest.text("历史摘要：保留用户目标和已完成事项",100,20);
            }
            return HarnessExecutionTest.text("已记录",10,2);
        }));
        for (int i=0;i<8;i++) execution.invoke("compact_context",new InvokeRequest("用户事实".repeat(1500)+i,"long_context"),new Caller("1","token"));
        assertThat(summaries.get()).isPositive();
        var history = f.conversations().messages(agent.agent().id(),"1","long_context",Long.MAX_VALUE);
        assertThat(history).hasSize(16);
        assertThat(history.getFirst().getContent()).hasSize(6001);
        var events=f.conversations().progress(agent.agent().id(),"1","long_context",history.getLast().getRunId());
        assertThat(events).anyMatch(e->e.type()==AgentProgressType.PHASE_FINISHED && e.callId().equals("CONTEXT_COMPACTION"));
        assertThat(events).filteredOn(e->e.type()==AgentProgressType.MODEL_FINISHED).hasSize(2);
        assertThat(events).filteredOn(e->e.type()==AgentProgressType.MODEL_FIRST_TOKEN).hasSize(1);
    }
    @Test void cancellationReturnsTerminalStatusAndReleasesSessionWithoutLosingPartialReply() {
        PublishedAgent agent = publish("cancel_stream");
        when(models.create(any(), any())).thenReturn(streaming(Flux.concat(Flux.just(chunk("已经生成的内容", null)), Flux.never())));
        var events = execution.stream("cancel_stream", new InvokeRequest("取消测试", "cancel_session"), new Caller("1", "token"))
                .doOnNext(event -> { if(event.type() == AgentProgressType.TEXT_DELTA) execution.cancel(event.rootRunId()); })
                .collectList().block(Duration.ofSeconds(10));
        assertThat(events.getLast().type()).isEqualTo(AgentProgressType.ERROR);
        assertThat(events.getLast().status()).isEqualTo("CANCELLED");
        var messages = f.conversations().messages(agent.agent().id(), "1", "cancel_session", Long.MAX_VALUE);
        assertThat(messages.getLast().getStatus()).isEqualTo("CANCELLED");
        assertThat(messages.getLast().getContent()).isEqualTo("已经生成的内容");
        assertThat(f.jdbc.queryForObject("SELECT owner FROM t_agent_session WHERE agent_id=? AND user_id=? AND session_id=?", String.class, agent.agent().id(), "1", "cancel_session")).isEmpty();
    }
    @Test void streamingChildRunsShareRootAndHaveDistinctAgentIdentities() {
        var model = f.model();
        var child = f.publish(f.save("child_stream", model.id(), List.of(), List.of(), List.of(), List.of(), false, null));
        f.publish(f.save("parent_stream", model.id(), List.of(), List.of(), List.of(), List.of(child.agent().id()), false, null));
        AtomicInteger calls = new AtomicInteger();
        when(models.create(any(), any())).thenReturn(HarnessExecutionTest.model((messages, tools) ->
                calls.incrementAndGet() == 1 ? HarnessExecutionTest.tool("agent_child_stream", Map.of("task", "获取资料")) : HarnessExecutionTest.text("资料结果", 1, 1)));
        var events = execution.stream("parent_stream", new InvokeRequest("委派任务", "parent_session"), new Caller("1", "token")).collectList().block(Duration.ofSeconds(10));
        assertThat(events).anyMatch(e -> e.type() == AgentProgressType.TOOL_STARTED && e.toolName().equals("agent_child_stream"));
        assertThat(events).anyMatch(e -> e.type() == AgentProgressType.AGENT_FINISHED && e.agentCode().equals("child_stream") && !e.parentRunId().isEmpty() && e.text().contains("资料结果"));
        assertThat(events).extracting(AgentProgress::rootRunId).containsOnly(events.getFirst().rootRunId());
        assertThat(events).extracting(AgentProgress::sequence).isSorted().doesNotHaveDuplicates();
    }
    @Test void sseEndpointFlushesTypedEventsAndProviderAnalysisBeforeCompletion() throws Exception {
        publish("sse_api");
        Sinks.Empty<Void> gate = Sinks.empty();
        ChatResponse thinking = ChatResponse.builder().id("reply").content(List.of(ThinkingBlock.builder().thinking("provider-analysis-text").build())).build();
        when(models.create(any(), any())).thenReturn(streaming(Flux.concat(Flux.just(thinking, chunk("first-piece", null)), gate.asMono().thenMany(Flux.just(chunk("-last", "stop"))))));
        var users = mock(ISysUserService.class);
        when(users.getUserRoles(1L)).thenReturn(List.of("superAdmin"));
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(
                new com.iceeboot.framework.controller.agent.AgentConsoleController(f.configs, execution, f.store, users,
                        new com.iceeboot.framework.service.agent.convert.AgentApiConverter(f.json), f.conversations()))
                .setControllerAdvice(new com.iceeboot.common.exception.agent.AgentConsoleExceptionHandler()).build();
        try (var tokens = mockStatic(com.iceeboot.common.utils.TokenUtils.class)) {
            tokens.when(com.iceeboot.common.utils.TokenUtils::getCurrentUserId).thenReturn(1L);
            tokens.when(com.iceeboot.common.utils.TokenUtils::getToken).thenReturn("token");
            var result = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/v1/agent-console/agents/by-code/sse_api/stream")
                    .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content("{\"input\":\"test\",\"sessionId\":\"http_session\"}"))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.request().asyncStarted())
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().string("X-Accel-Buffering", "no")).andReturn();
            long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            while (!result.getResponse().getContentAsString().contains("first-piece") && System.nanoTime() < deadline) Thread.sleep(10);
            assertThat(result.getResponse().getContentAsString()).contains("event:progress", "TEXT_DELTA", "first-piece").contains("REASONING_DELTA", "provider-analysis-text").doesNotContain("RUN_FINISHED");
            gate.tryEmitEmpty();
            result.getAsyncResult(5000);
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch(result))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
            assertThat(result.getResponse().getContentAsString()).contains("RUN_FINISHED", "first-piece-last", "REASONING_FINISHED", "provider-analysis-text");
        } finally { gate.tryEmitEmpty(); }
    }

    private boolean cleanupPending(PublishedAgent agent, String session) {
        // 消息终态先写入，资源关闭后才释放会话；等待两个异步结果，避免抢在 finally 前断言。
        String status = f.conversations().messages(agent.agent().id(), "1", session, Long.MAX_VALUE)
                .getLast().getStatus();
        String owner = f.jdbc.queryForObject(
                "SELECT owner FROM t_agent_session WHERE agent_id=? AND user_id=? AND session_id=?",
                String.class, agent.agent().id(), "1", session);
        return status.equals("RUNNING") || !owner.isEmpty();
    }

    @Test void clientDisconnectCancelsExecutionAndReleasesTheConversationLease() throws Exception {
        PublishedAgent agent = publish("disconnect");
        when(models.create(any(), any())).thenReturn(streaming(Flux.concat(Flux.just(chunk("partial", null)), Flux.never())));
        StepVerifier.create(execution.stream("disconnect", new InvokeRequest("test", "disconnect_session"), new Caller("1", "token")))
                .thenConsumeWhile(event -> event.type() != AgentProgressType.TEXT_DELTA).expectNextCount(1).thenCancel().verify(Duration.ofSeconds(5));
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (cleanupPending(agent, "disconnect_session") && System.nanoTime() < deadline) Thread.sleep(10);
        assertThat(f.conversations().messages(agent.agent().id(), "1", "disconnect_session", Long.MAX_VALUE).getLast().getStatus()).isEqualTo("CANCELLED");
        assertThat(f.jdbc.queryForObject("SELECT owner FROM t_agent_session WHERE agent_id=? AND user_id=? AND session_id=?", String.class, agent.agent().id(), "1", "disconnect_session")).isEmpty();
    }

    @Test void disconnectDuringProviderAnalysisPreservesItsPartialContentAndReleasesLease() throws Exception {
        var agent = publish("analysis_disconnect");
        var analysis = ChatResponse.builder().id("analysis-reply").content(List.of(ThinkingBlock.builder().thinking("partial-provider-analysis").build())).build();
        when(models.create(any(),any())).thenReturn(streaming(Flux.concat(Flux.just(analysis),Flux.never())));
        var received = new CopyOnWriteArrayList<AgentProgress>();
        StepVerifier.create(execution.stream("analysis_disconnect",new InvokeRequest("test","analysis_session"),new Caller("1","token")).doOnNext(received::add))
                .thenConsumeWhile(event -> event.type()!=AgentProgressType.REASONING_DELTA).expectNextCount(1).thenCancel().verify(Duration.ofSeconds(5));
        long deadline=System.nanoTime()+Duration.ofSeconds(5).toNanos();
        while(cleanupPending(agent, "analysis_session") && System.nanoTime()<deadline) Thread.sleep(10);
        assertThat(f.conversations().messages(agent.agent().id(),"1","analysis_session",Long.MAX_VALUE).getLast().getStatus()).isEqualTo("CANCELLED");
        assertThat(f.conversations().progress(agent.agent().id(),"1","analysis_session",received.getFirst().rootRunId()))
                .anyMatch(event -> event.type()==AgentProgressType.REASONING_FINISHED && event.status().equals("CANCELLED") && event.text().equals("partial-provider-analysis"))
                .noneMatch(event -> event.type()==AgentProgressType.REASONING_DELTA);
        assertThat(f.jdbc.queryForObject("SELECT owner FROM t_agent_session WHERE agent_id=? AND user_id=? AND session_id=?",String.class,agent.agent().id(),"1","analysis_session")).isEmpty();
    }

    @Test void exhaustedRoundsExposeTheActualFailureInStreamAndRunLedger() {
        var skill=f.configs.saveCapability(new Capability(null,CapabilityKind.SKILL,"round_skill","轮次测试","测试",true,new SkillConfig("测试技能",Map.of(),List.of()),null,null,null));
        f.publish(f.save("round_limit",f.model().id(),List.of(skill.id()),List.of(),List.of(),List.of(),false,null));
        var calls=new AtomicInteger();
        when(models.create(any(),any())).thenReturn(HarnessExecutionTest.model((messages,tools) -> ChatResponse.builder().id("round-"+calls.incrementAndGet())
                .content(List.of(ToolUseBlock.builder().id("load-"+calls.get()).name("load_skill_through_path").input(Map.of("skillId","round_skill_iceeboot-release","path","SKILL.md")).build()))
                .finishReason("tool_calls").build()));
        var events=execution.stream("round_limit",new InvokeRequest("test","round_session"),new Caller("1","token")).collectList().block(Duration.ofSeconds(10));
        var failure=events.getLast();
        assertThat(failure.type()).isEqualTo(AgentProgressType.ERROR);
        assertThat(failure.text()).contains("最大执行轮次");
        assertThat(f.store.runDetail(failure.rootRunId()).agents()).anySatisfy(run -> {
            assertThat(run.error()).contains("最大执行轮次");
            assertThat(run.errorCode()).isEqualTo("MAX_ROUNDS_EXCEEDED");
        });
    }

    @Test void progressPreviewsHideCredentialFieldsAndLimitResultLength() {
        String preview = AgentProgressPreview.input(Map.of("authorization", "Bearer example-private", "nested", Map.of("apiKey", "private-api", "query", "weather"), "environment", Map.of("DATABASE_PASSWORD", "private-db")));
        assertThat(preview).contains("weather", "已隐藏").doesNotContain("example-private", "private-api", "private-db");
        assertThat(AgentProgressPreview.text("password=private-password token=private-token Bearer private-bearer")).doesNotContain("private-password", "private-token", "private-bearer");
        assertThat(AgentProgressPreview.text("x".repeat(10000))).hasSizeLessThan(2100).contains("截断");
    }

    /** 复用真实存储和流式运行时，仅替换上游模型。 */
    private com.iceeboot.framework.service.agent.IAgentJobService jobs() {
        var codec = new com.iceeboot.framework.service.agent.support.AgentJsonCodec(f.json);
        var storage = new com.iceeboot.framework.service.agent.impl.AgentJobStorage(f.jdbc, codec, f.secrets);
        var access = mock(com.iceeboot.framework.service.agent.security.AgentJobAccess.class);
        when(access.fingerprint(any())).thenReturn("digest");
        when(access.restore(anyString(), anyString(), anyString())).thenReturn(new Caller("1", "token"));
        var notifier = new AgentEventNotifier(new org.springframework.beans.factory.support.DefaultListableBeanFactory()
                .getBeanProvider(org.springframework.data.redis.core.StringRedisTemplate.class));
        var worker = new com.iceeboot.framework.service.agent.impl.AgentJobWorker(
                storage, execution, access, f.properties, control, notifier);
        return new com.iceeboot.framework.service.agent.impl.AgentJobServiceImpl(
                storage, codec, execution, worker, notifier, f.properties, access);
    }

    /** 断开观察者后任务仍继续，重试不重复生成，游标能落在批次内部。 */
    @Test
    void backgroundExecutionSurvivesDisconnectAndReplaysAcrossReaders() {
        publish("replay");
        Sinks.Empty<Void> gate = Sinks.empty();
        when(models.create(any(), any())).thenReturn(streaming(Flux.concat(
                Flux.just(chunk("第一段", null)), gate.asMono().thenMany(Flux.just(chunk("第二段", "stop"))))));
        var service = jobs();
        var caller = new Caller("1", "token");
        var input = new InvokeRequest("继续", "session_resume");
        var job = service.submit("replay", "req1", input, caller);
        String id = job.runId();
        var first = service.events("replay", id, 0, caller)
                .filter(event -> event.type() == AgentProgressType.TEXT_DELTA).blockFirst(Duration.ofSeconds(10));
        assertThat(first.text()).isEqualTo("第一段");
        assertThat(first.rootRunId()).isEqualTo(id);
        var secondNode = jobs();
        assertThat(secondNode.submit("replay", "req1", input, caller).runId()).isEqualTo(id);
        assertThatThrownBy(() -> secondNode.submit("replay", "req1", new InvokeRequest("不同", null), caller))
                .hasMessageContaining("请求标识");
        assertThatThrownBy(() -> service.cancel("replay", id, new Caller("2", "another")))
                .hasMessageContaining("不存在");
        assertThatThrownBy(() -> service.events("other", id, 0, caller)).hasMessageContaining("不存在");
        gate.tryEmitEmpty();
        var remaining = secondNode.events("replay", id, first.sequence(), caller)
                .collectList().block(Duration.ofSeconds(10));
        assertThat(remaining).isNotEmpty().allMatch(event -> event.sequence() > first.sequence());
        assertThat(remaining.getLast().type()).isEqualTo(AgentProgressType.RUN_FINISHED);
        assertThat(remaining.getLast().text()).isEqualTo("第一段第二段");
        var done = service.status("replay", id, caller);
        assertThat(done.status()).isEqualTo("SUCCEEDED");
        assertThat(service.events("replay", id, done.lastSequence(), caller).collectList()
                .block(Duration.ofSeconds(2))).isEmpty();
        assertThat(f.jdbc.queryForList("SELECT payload FROM t_agent_job_chunk", String.class))
                .isNotEmpty().allMatch(text -> text.startsWith("enc:") && !text.contains("第一段"));
        verify(models, times(1)).create(any(), any());
    }

    /** 从另一执行控制器写入取消标记，原节点心跳应终止执行。 */
    @Test
    void remoteCancellationStopsTheProducer() {
        publish("remote_stop");
        when(models.create(any(), any())).thenReturn(streaming(Flux.concat(
                Flux.just(chunk("等待", null)), Flux.never())));
        var service = jobs();
        var caller = new Caller("1", "token");
        var job = service.submit("remote_stop", "stop", new InvokeRequest("测试", "stop_session"), caller);
        var first = service.events("remote_stop", job.runId(), 0, caller)
                .filter(event -> event.type() == AgentProgressType.TEXT_DELTA).blockFirst(Duration.ofSeconds(10));
        try (var remote = new AgentRunControl(f.store, f.properties)) {
            remote.cancel(job.runId());
        }
        var last = service.events("remote_stop", job.runId(), first.sequence(), caller).blockLast(Duration.ofSeconds(10));
        assertThat(last.status()).isEqualTo("CANCELLED");
        assertThat(service.status("remote_stop", job.runId(), caller).status()).isEqualTo("CANCELLED");
    }

    /** 只有当前租约持有人能续租，已失效的任务不得重新获得所有权。 */
    @Test
    void sessionLeaseIsFencedByOwnerAndExpiry() {
        var agent = publish("lease");
        var service = f.conversations();
        var session = service.open(agent.agent().id(), "1", "lease_session", agent, "租约");
        service.begin(session, "current", "测试");
        assertThat(service.renew(session, "other")).isFalse();
        assertThat(service.renew(session, "current")).isTrue();
        f.jdbc.update("UPDATE t_agent_session SET lease_until=1");
        assertThat(service.renew(session, "current")).isFalse();
        service.begin(session, "next", "接管");
        service.release(session, "current");
        assertThat(service.renew(session, "next")).isTrue();
    }

    /** 发布新模板后按需启动，纯文本对话不访问真实云端。 */
    @Test
    void lazySandboxSkipsCloudForTextOnlyTurns() {
        var cloud = f.properties.getE2b();
        cloud.setApiKey("test-key");
        cloud.setApiBaseUrl("http://127.0.0.1:1");
        cloud.setDomain("example.invalid");
        var template = f.configs.saveCapability(new Capability(null, CapabilityKind.SANDBOX,
                "lazy_template", "模板", "", true, null, null, null,
                new SandboxConfig("test-template", 600, 60, true)));
        var agent = f.publish(f.save("lazy_chat", f.model().id(), List.of(), List.of(),
                List.of(), List.of(), true, template.id()));
        assertThat(agent.capabilities().getFirst().sandbox().idleSeconds()).isEqualTo(60);
        when(models.create(any(), any())).thenReturn(streaming(Flux.just(chunk("无需执行脚本", "stop"))));
        assertThat(execution.invoke("lazy_chat", new InvokeRequest("你好", "lazy_session"),
                new Caller("1", "token")).output()).isEqualTo("无需执行脚本");
    }

    /** 回收过期事件但保留请求号，异常退出的执行不得重放。 */
    @Test
    void sweepInterruptsOrphansAndOnlyExpiresOldEvents() {
        var storage = new com.iceeboot.framework.service.agent.impl.AgentJobStorage(f.jdbc,
                new com.iceeboot.framework.service.agent.support.AgentJsonCodec(f.json), f.secrets);
        for (var id : List.of("orphan", "fresh", "old")) {
            var pending = new com.iceeboot.framework.service.agent.impl.AgentJobStorage.Pending(
                    new InvokeRequest("测试", id), "digest");
            storage.enqueue(id, "1", "chat", id, "hash", pending, 10);
            var claim = storage.waiting(1, 900).getFirst();
            assertThat(storage.claim(claim)).isTrue();
            assertThat(storage.start(claim, 900)).isTrue();
        }
        storage.append("old", List.of(new AgentProgress(1, AgentProgressType.RUN_FINISHED, "old",
                "old", "", "chat", "", "完成", "", "", "SUCCEEDED", 1)), "SUCCEEDED");
        f.jdbc.update("UPDATE t_agent_job SET updated_at=TIMESTAMPADD(DAY,-2,CURRENT_TIMESTAMP) WHERE run_id<>'fresh'");
        storage.sweep();
        storage.sweep();
        assertThat(storage.require("1", "chat", "orphan").status()).isEqualTo("INTERRUPTED");
        assertThat(storage.require("1", "chat", "fresh").status()).isEqualTo("RUNNING");
        assertThat(storage.duplicate("1", "old", "hash").status()).isEqualTo("SUCCEEDED");
        assertThat(storage.read("old", 0)).isEmpty();
    }
}
