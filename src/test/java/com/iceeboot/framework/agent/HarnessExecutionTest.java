package com.iceeboot.framework.agent;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.iceeboot.framework.enums.agent.*;
import com.iceeboot.framework.model.agent.*;
import com.iceeboot.framework.service.agent.IAgentExecutionService;
import com.iceeboot.framework.service.agent.runtime.*;
import com.iceeboot.framework.service.system.ISysUserService;
import com.sun.net.httpserver.HttpServer;

import io.agentscope.core.message.*;
import io.agentscope.core.model.*;

import org.junit.jupiter.api.*;

import reactor.core.publisher.Flux;

import java.net.InetSocketAddress;
import java.util.*;
import java.util.concurrent.atomic.*;
import java.util.function.BiFunction;

class HarnessExecutionTest {
    AgentFixture f;
    AgentModelFactory models;
    ISysUserService users;
    IAgentExecutionService service;

    @BeforeEach
    void setup() throws Exception {
        f = new AgentFixture();
        models = mock(AgentModelFactory.class);
        users = mock(ISysUserService.class);
        when(models.options(any(), any())).thenReturn(GenerateOptions.builder().build());
        var factory = new HarnessRuntimeFactory(models, f.properties, f.secrets, f.store, users, f.conversations());
        service =
                new com.iceeboot.framework.service.agent.impl.AgentExecutionServiceImpl(
                        f.store,
                        factory,
                        models,
                        f.properties,
                        f.json,
                        f.quota(),
                        new AgentRunControl(f.store, f.properties), f.conversations(), f.files());
    }

    static Model model(BiFunction<List<Msg>, List<ToolSchema>, ChatResponse> handler) {
        return new Model() {
            public String getModelName() {
                return "test-model";
            }

            public int getContextWindowSize() {
                return 16384;
            }

            public Flux<ChatResponse> stream(
                    List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                return Flux.defer(() -> Flux.just(handler.apply(messages, tools)));
            }
        };
    }

    static ChatResponse text(String value, int in, int out) {
        return ChatResponse.builder()
                .id(UUID.randomUUID().toString())
                .content(List.of(TextBlock.builder().text(value).build()))
                .usage(new ChatUsage(in, out, 0.01))
                .finishReason("stop")
                .build();
    }

    static ChatResponse tool(String name, Map<String, Object> input) {
        return ChatResponse.builder()
                .id(UUID.randomUUID().toString())
                .content(
                        List.of(
                                ToolUseBlock.builder()
                                        .id("call_1")
                                        .name(name)
                                        .input(input)
                                        .content(
                                                new com.fasterxml.jackson.databind.ObjectMapper()
                                                        .valueToTree(input)
                                                        .toString())
                                        .build()))
                .usage(new ChatUsage(10, 3, 0.01))
                .finishReason("tool_calls")
                .build();
    }

    @Test
    void harnessExecutesBoundHttpToolAndRecordsEachModelRequest() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/data",
                e -> {
                    requests.incrementAndGet();
                    byte[] body = "{\"value\":42}".getBytes();
                    e.sendResponseHeaders(200, body.length);
                    e.getResponseBody().write(body);
                    e.close();
                });
        server.start();
        try {
            var m = f.model();
            var t = f.http("lookup", "http://127.0.0.1:" + server.getAddress().getPort() + "/data");
            f.publish(
                    f.save(
                            "analyst",
                            m.id(),
                            List.of(),
                            List.of(t.id()),
                            List.of(),
                            List.of(),
                            false,
                            null));
            AtomicInteger calls = new AtomicInteger();
            when(models.create(any(), any()))
                    .thenReturn(
                            model(
                                    (messages, tools) -> {
                                        assertThat(tools)
                                                .extracting(ToolSchema::getName)
                                                .doesNotContain("execute", "read_file");
                                        if (calls.getAndIncrement() == 0)
                                            return tool("lookup", Map.of());
                                        assertThat(f.store.json(messages)).contains("42");
                                        return text("结果是42", 20, 5);
                                    }));
            var result =
                    service.invoke(
                            "analyst", new InvokeRequest("查询数据", null), new Caller("1", "token"));
            assertThat(result.output()).isEqualTo("结果是42");
            assertThat(result.inputTokens()).isEqualTo(30);
            assertThat(result.outputTokens()).isEqualTo(8);
            assertThat(requests).hasValue(1);
            var detail = f.store.runDetail(result.runId());
            assertThat(detail.modelCalls()).hasSize(2);
            when(models.create(any(), any())).thenReturn(model((messages, tools) -> {
                assertThat(f.store.json(messages)).contains("42", "lookup");
                return text("仍然是42", 20, 5);
            }));
            service.invoke("analyst",new InvokeRequest("刚才工具返回了什么",result.sessionId()),new Caller("1","token"));
            assertThat(detail.agents().getFirst().status()).isEqualTo("SUCCEEDED");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void fallbackIsDistinctAndOnlyItsReportedUsageIsPriced() {
        var primary = f.model();
        var backup = f.configs.saveModel(new ModelConfig(null, "备用连接", Provider.GPT, Protocol.OPENAI_CHAT,
                "https://example.invalid/v1", "test-key", "backup-model", 16384, true, null,
                java.math.BigDecimal.valueOf(2), java.math.BigDecimal.valueOf(8)));
        var agent = f.save("failover", primary.id(), List.of(), List.of(), List.of(), List.of(), false, null);
        var draft = f.json.valueToTree(agent.draft());
        var fields = (com.fasterxml.jackson.databind.node.ObjectNode) draft;
        fields.put("fallbackModelConfigId", primary.id());
        assertThatThrownBy(() -> f.configs.saveAgent(f.json.convertValue(fields, AgentSpec.class)))
                .hasMessageContaining("兜底模型");
        fields.put("fallbackModelConfigId", backup.id());
        f.publish(f.configs.saveAgent(f.json.convertValue(fields, AgentSpec.class)));
        var attempts = new AtomicInteger();
        when(models.create(any(), any())).thenAnswer(call -> {
            ModelConfig selected = call.getArgument(0);
            return model((messages, tools) -> {
                attempts.incrementAndGet();
                if (selected.id().equals(primary.id())) throw new IllegalStateException("primary unavailable");
                return text("备用回答", 1000, 500);
            });
        });
        var answer = service.invoke("failover", new InvokeRequest("测试", null), new Caller("1", "token"));
        assertThat(answer.output()).isEqualTo("备用回答");
        assertThat(attempts).hasValue(2);
        var usage = f.store.usageOverview(UsagePeriod.ALL);
        assertThat(usage.models()).filteredOn(row -> row.getLabel().equals("backup-model")).singleElement()
                .satisfies(row -> assertThat(row.getCostCny()).isEqualByComparingTo("0.006"));
        assertThat(usage.agents()).singleElement().satisfies(row -> {
            assertThat(row.getLabel()).isEqualTo("failover");
            assertThat(row.getCalls()).isEqualTo(2);
            assertThat(row.getPricedCalls()).isEqualTo(1);
        });
        f.jdbc.update("UPDATE t_agent_model SET output_price_per_million=100 WHERE id=?", backup.id());
        assertThat(f.store.usageOverview(UsagePeriod.ALL).agents().getFirst().getCostCny())
                .isEqualByComparingTo("0.006");
        // Once a partial answer is delivered, a second provider must not replay the request.
        var backupCalls = new AtomicInteger();
        Model partial = mock(Model.class);
        when(partial.getModelName()).thenReturn(primary.model());
        when(partial.getContextWindowSize()).thenReturn(16384);
        when(partial.stream(any(), any(), any())).thenReturn(Flux.concat(
                Flux.just(text("部分内容", 10, 1)), Flux.error(new IllegalStateException("disconnected"))));
        when(models.create(any(), any())).thenAnswer(call -> {
            ModelConfig config = call.getArgument(0);
            if (config.id().equals(primary.id())) return partial;
            backupCalls.incrementAndGet();
            return model((messages, tools) -> text("意外重放", 10, 1));
        });
        assertThatThrownBy(() -> service.invoke("failover", new InvokeRequest("部分输出", null), new Caller("1", "token")))
                .isInstanceOf(RuntimeException.class);
        assertThat(backupCalls).hasValue(0);
        fields.putNull("fallbackModelConfigId");
        assertThat(f.configs.saveAgent(f.json.convertValue(fields, AgentSpec.class)).draft().fallbackModelConfigId()).isNull();
    }

    @Test
    void unknownToolsCannotExecute() {
        var m = f.model();
        f.publish(
                f.save(
                        "no_tools",
                        m.id(),
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        false,
                        null));
        AtomicInteger calls = new AtomicInteger();
        when(models.create(any(), any()))
                .thenReturn(
                        model(
                                (messages, tools) ->
                                        calls.getAndIncrement() == 0
                                                ? tool("execute", Map.of())
                                                : text("没有该工具", 3, 1)));
        var r =
                service.invoke(
                        "no_tools", new InvokeRequest("尝试工具", null), new Caller("1", "token"));
        assertThat(r.output()).isEqualTo("没有该工具");
    }

    @Test
    void childAgentUsesOwnHarnessAndTokensAreCountedOnce() {
        var m = f.model();
        var child =
                f.save("child", m.id(), List.of(), List.of(), List.of(), List.of(), false, null);
        f.publish(child);
        f.publish(
                f.save(
                        "parent",
                        m.id(),
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(child.draft().id()),
                        false,
                        null));
        AtomicInteger calls = new AtomicInteger();
        Model parentModel =
                model(
                        (messages, tools) -> {
                            if (calls.getAndIncrement() == 0) {
                                var target =
                                        tools.stream()
                                                .filter(t -> t.getName().equals("agent_child"))
                                                .findFirst()
                                                .orElseThrow();
                                return tool(target.getName(), Map.of("task", "计算一下"));
                            }
                            assertThat(f.store.json(messages)).contains("子智能体完成");
                            return text("父智能体完成", 20, 5);
                        });
        when(models.create(any(), any()))
                .thenReturn(parentModel, model((messages, tools) -> text("子智能体完成", 7, 2)));
        var result =
                service.invoke("parent", new InvokeRequest("开始", null), new Caller("1", "token"));
        var detail = f.store.runDetail(result.runId());
        assertThat(detail.agents()).hasSize(2);
        assertThat(detail.modelCalls()).hasSize(3);
        assertThat(result.inputTokens()).isEqualTo(37);
        assertThat(result.outputTokens()).isEqualTo(10);
        assertThat(detail.agents())
                .filteredOn(r -> r.agentCode().equals("child"))
                .allMatch(r -> r.parentRunId().equals(result.runId()));
    }

    @Test
    void usageIsLastStreamSnapshotNotSum() {
        var p =
                f.publish(
                        f.save(
                                "count",
                                f.model().id(),
                                List.of(),
                                List.of(),
                                List.of(),
                                List.of(),
                                false,
                                null));
        RunRecorder recorder =
                new RunRecorder(
                        null, "", p, new Caller("1", "token"), f.store, new AtomicInteger(10));
        recorder.start(List.of(new UserMessage("input")));
        Model delegate =
                new Model() {
                    public String getModelName() {
                        return "m";
                    }

                    public Flux<ChatResponse> stream(
                            List<Msg> a, List<ToolSchema> b, GenerateOptions c) {
                        return Flux.just(text("a", 5, 1), text("b", 5, 2));
                    }
                };
        recorder.observe(delegate).stream(List.of(), List.of(), null).blockLast();
        var detail = f.store.runDetail(recorder.id);
        assertThat(detail.totalInputTokens()).isEqualTo(5);
        assertThat(detail.totalOutputTokens()).isEqualTo(2);
    }

    @Test
    void missingE2bCannotFallBackToLocalShell() {
        var m = f.model();
        var template =
                f.configs.saveCapability(
                        new Capability(
                                null,
                                CapabilityKind.SANDBOX,
                                "e2b",
                                "E2B",
                                "测试",
                                true,
                                null,
                                null,
                                null,
                                new SandboxConfig("test-template", 600)));
        f.publish(
                f.save(
                        "sandbox",
                        m.id(),
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        true,
                        template.id()));
        when(models.create(any(), any()))
                .thenReturn(model((messages, tools) -> text("不应执行", 1, 1)));
        assertThatThrownBy(
                        () ->
                                service.invoke(
                                        "sandbox",
                                        new InvokeRequest("curl", null),
                                        new Caller("1", "token")))
                .hasMessageContaining("E2B");
        assertThat(f.store.runs().getFirst().status()).isEqualTo("FAILED");
    }

    @Test
    void failedChildConstructionIsRecordedAsFailedNotLeftRunning() {
        var m = f.model();
        var template =
                f.configs.saveCapability(
                        new Capability(
                                null,
                                CapabilityKind.SANDBOX,
                                "child_e2b",
                                "E2B",
                                "测试",
                                true,
                                null,
                                null,
                                null,
                                new SandboxConfig("test-template", 600)));
        var child =
                f.save(
                        "child_fail",
                        m.id(),
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        true,
                        template.id());
        f.publish(child);
        f.publish(
                f.save(
                        "parent_fail",
                        m.id(),
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(child.draft().id()),
                        false,
                        null));
        AtomicInteger calls = new AtomicInteger();
        when(models.create(any(), any()))
                .thenReturn(
                        model(
                                (messages, tools) ->
                                        calls.getAndIncrement() == 0
                                                ? tool("agent_child_fail", Map.of("task", "执行"))
                                                : text("子调用未完成", 5, 2)));
        var result =
                service.invoke(
                        "parent_fail", new InvokeRequest("开始", null), new Caller("1", "token"));
        assertThat(f.store.runDetail(result.runId()).agents())
                .filteredOn(r -> r.agentCode().equals("child_fail"))
                .singleElement()
                .extracting(RunView::status)
                .isEqualTo("FAILED");
    }

    @Test
    void sameSessionCannotRunConcurrentlyAndRejectedCallDoesNotReleaseAnotherLock()
            throws Exception {
        var m = f.model();
        f.publish(
                f.save(
                        "session_agent",
                        m.id(),
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        false,
                        null));
        var response = reactor.core.publisher.Sinks.<ChatResponse>one();
        var entered = new java.util.concurrent.CountDownLatch(1);
        when(models.create(any(), any()))
                .thenReturn(
                        new Model() {
                            public String getModelName() {
                                return "test-model";
                            }

                            public int getContextWindowSize() {
                                return 16384;
                            }

                            public Flux<ChatResponse> stream(
                                    List<Msg> a, List<ToolSchema> b, GenerateOptions c) {
                                return response.asMono()
                                        .doOnSubscribe(s -> entered.countDown())
                                        .flux();
                            }
                        });
        var first =
                java.util.concurrent.CompletableFuture.supplyAsync(
                        () ->
                                service.invoke(
                                        "session_agent",
                                        new InvokeRequest("开始", "same_session"),
                                        new Caller("1", "token")));
        assertThat(entered.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        try {
            for (int i = 0; i < 2; i++)
                assertThatThrownBy(
                                () ->
                                        service.invoke(
                                                "session_agent",
                                                new InvokeRequest("开始", "same_session"),
                                                new Caller("1", "token")))
                        .hasMessageContaining("当前会话正在执行");
        } finally {
            response.tryEmitValue(text("完成", 5, 1));
        }
        assertThat(first.get(5, java.util.concurrent.TimeUnit.SECONDS).output()).isEqualTo("完成");
    }

    @Test
    void databaseContextSurvivesNewRuntimeAndWorkspaceAndPinsPublishedVersion() throws Exception {
        var m=f.model();
        var agent=f.save("chat",m.id(),List.of(),List.of(),List.of(),List.of(),false,null);
        f.publish(agent);
        AtomicInteger calls=new AtomicInteger();
        when(models.create(any(),any())).thenReturn(model((messages,tools)-> {
            String prompt=f.store.json(messages);
            if(calls.getAndIncrement()==1) assertThat(prompt).contains("remember_orange","answer_one");
            return text(calls.get()==1?"answer_one":"answer_two",3,2);
        }));
        var first=service.invoke("chat",new InvokeRequest("remember_orange","same"),new Caller("1","token"));
        assertThat(first.sessionId()).isEqualTo("same");
        int version=f.conversations().require(agent.draft().id(),"1","same").getVersion();
        f.publish(agent);
        f.properties.setWorkspace(java.nio.file.Files.createTempDirectory("empty-workspace").toString());
        var secondRuntime=new com.iceeboot.framework.service.agent.impl.AgentExecutionServiceImpl(
            f.store,new HarnessRuntimeFactory(models,f.properties,f.secrets,f.store,users,f.conversations()),
            models,f.properties,f.json,f.quota(),new AgentRunControl(f.store,f.properties),f.conversations(),f.files());
        secondRuntime.invoke("chat",new InvokeRequest("what did I say","same"),new Caller("1","token"));
        assertThat(f.conversations().require(agent.draft().id(),"1","same").getVersion()).isEqualTo(version);
        assertThat(f.conversations().messages(agent.draft().id(),"1","same",Long.MAX_VALUE)).hasSize(4);
        assertThat(f.jdbc.queryForObject("SELECT COUNT(*) FROM t_agent_session_state",Integer.class)).isPositive();
        when(models.create(any(),any())).thenReturn(model((messages,tools)-> {
            assertThat(f.store.json(messages)).doesNotContain("remember_orange","answer_one");
            return text("isolated",1,1);
        }));
        service.invoke("chat",new InvokeRequest("different user","same"),new Caller("2","token"));
        service.invoke("chat",new InvokeRequest("different session","other"),new Caller("1","token"));
        var other=f.save("other_chat",m.id(),List.of(),List.of(),List.of(),List.of(),false,null);
        f.publish(other);
        service.invoke("other_chat",new InvokeRequest("different agent","same"),new Caller("1","token"));
    }

    @Test
    void databaseLeasePreventsConcurrentNodesAndHistoryIsScopedAndPaged() throws Exception {
        var m=f.model(); var agent=f.save("history",m.id(),List.of(),List.of(),List.of(),List.of(),false,null);
        f.publish(agent);
        var session=f.conversations().open(agent.draft().id(),"1","shared",f.store.release(f.store.agent(agent.draft().id()).activeReleaseId()),"history");
        var node1=f.conversations(); var node2=f.conversations();
        node1.begin(session,"lease1","hello");
        assertThatThrownBy(()->node2.begin(session,"lease2","concurrent")).hasMessageContaining("正在执行");
        assertThatThrownBy(()->node2.messages(agent.draft().id(),"2","shared",Long.MAX_VALUE)).hasMessageContaining("会话不存在");
        node1.finish(session,"lease1","done","SUCCEEDED");node1.release(session,"lease1");
        for(int i=0;i<51;i++) {
            String run="history_"+i;
            node2.begin(session,run,"q");node2.finish(session,run,"a","SUCCEEDED");node2.release(session,run);
        }
        var latest=node2.messages(agent.draft().id(),"1","shared",Long.MAX_VALUE);
        assertThat(latest).hasSize(100);
        assertThat(node2.messages(agent.draft().id(),"1","shared",latest.getFirst().getId())).hasSize(4);
        var context=io.agentscope.core.agent.RuntimeContext.builder().userId("1").sessionId("cas").build();
        var key=new io.agentscope.core.session.SessionKey("1",agent.draft().id().toString(),"cas");
        var log1=node1.logStore().open(key,context);
        var log2=node2.logStore().open(key,context);
        var writer=log1.acquire("node1",java.time.Duration.ofMinutes(1));
        assertThatThrownBy(()->log2.acquire("node2",java.time.Duration.ofMinutes(1))).isInstanceOf(RuntimeException.class);
        log1.release(writer);
        log2.release(log2.acquire("node2",java.time.Duration.ofMinutes(1)));
    }
}
