package com.iceeboot.framework.service.agent.runtime;

import com.iceeboot.config.agent.AgentProperties;
import com.iceeboot.framework.model.agent.*;
import io.agentscope.core.message.*;
import io.agentscope.core.middleware.ModelCallInput;
import io.agentscope.core.model.Model;
import io.agentscope.extensions.sandbox.e2b.*;
import io.agentscope.harness.agent.memory.compaction.ConversationCompactor;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import com.iceeboot.framework.service.agent.security.AgentSecrets;
import com.iceeboot.framework.service.agent.support.AgentJsonCodec;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 运行时资源与压缩边界。
 * @author CodeIcee
 */
class RuntimeIsolationTest {
    /** 独立的沙箱登记表，多个模拟节点共享同一数据源。 */
    private JdbcTemplate database() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        var database = new JdbcTemplate(source);
        database.execute("CREATE TABLE t_agent_sandbox_template (id BIGINT)");
        new ResourceDatabasePopulator(new org.springframework.core.io.ClassPathResource(
                "db/agent/V040__agent_sandbox_pool.sql")).execute(source);
        return database;
    }

    /** 使用平台拦截器，测试期间不连接云端。 */
    private SessionSandboxPool node(JdbcTemplate database, okhttp3.OkHttpClient client, Clock clock) {
        var properties = new AgentProperties();
        properties.setEncryptionKey(java.util.Base64.getEncoder().encodeToString(new byte[32]));
        properties.getE2b().setApiBaseUrl("https://platform.example.invalid");
        properties.getE2b().setApiKey("fixture-key");
        return new SessionSandboxPool(database, new AgentSecrets(properties),
                new AgentJsonCodec(new com.fasterxml.jackson.databind.ObjectMapper()),
                new SandboxPlatform(properties.getE2b(), client), clock);
    }

    /** 不同用户、会话、发布版本与环境均隔离，旧租约操作不得影响新持有人。 */
    @Test
    void sandboxIsExclusiveAndScoped() {
        var database = database();
        var pool = node(database, new okhttp3.OkHttpClient(), Clock.systemUTC());
        var second = node(database, new okhttp3.OkHttpClient(), Clock.systemUTC());
        var owner = new SessionSandboxPool.Key("1", "session", 1L, "release", "template", Map.of());
        var state = new E2bSandboxState();
        state.setSandboxId("cloud-01");
        var lease = pool.started(owner, null, state, System.currentTimeMillis(), 600, 0);
        assertThatThrownBy(() -> second.releaseIdle(lease.id)).hasMessageContaining("无法手动回收");
        assertThat(pool.offer(lease, 60, 300)).isTrue();
        for (var key : List.of(
                new SessionSandboxPool.Key("2", "session", 1L, "release", "template", Map.of()),
                new SessionSandboxPool.Key("1", "other", 1L, "release", "template", Map.of()),
                new SessionSandboxPool.Key("1", "session", 1L, "next", "template", Map.of()),
                new SessionSandboxPool.Key("1", "session", 1L, "release", "template", Map.of("a", "b")))) {
            assertThat(second.claim(key, state, 600, 0)).isNull();
        }
        var settings = new AgentProperties().getE2b();
        settings.setApiBaseUrl("https://platform.example.invalid");
        settings.setApiKey("fixture-key");
        var other = new SessionSandboxPool(database, null,
                new AgentJsonCodec(new com.fasterxml.jackson.databind.ObjectMapper()),
                new SandboxPlatform("different", settings, new okhttp3.OkHttpClient()), Clock.systemUTC());
        assertThat(other.claim(owner, state, 600, 0)).isNull();
        assertThat(other.instances()).isEmpty();
        assertThatThrownBy(() -> other.releaseIdle(lease.id)).hasMessageContaining("无法手动回收");
        var current = second.claim(owner, state, 600, 0);
        assertThat(current.id).isEqualTo(lease.id);
        assertThat(pool.claim(owner, state, 600, 0)).isNull();
        pool.forget(lease);
        assertThat(second.instances().getFirst().reuseCount()).isEqualTo(1);
        assertThat(second.offer(current, 60, 601)).isFalse();
        assertThat(database.queryForObject("SELECT connection_ciphertext FROM t_agent_sandbox_instance", String.class))
                .startsWith("enc:").doesNotContain("cloud-01", "fixture-key");
    }

    /** 续期只覆盖活动时间，永远不越过最大寿命，回收后不再续期。 */
    @Test
    void renewsOnlyActiveLeasesWithinLifetime() {
        var clock = mock(Clock.class);
        when(clock.millis()).thenReturn(100000L);
        var calls = new java.util.ArrayList<String>();
        var http = new okhttp3.OkHttpClient.Builder().addInterceptor(chain -> {
            var request = chain.request();
            var payload = new okio.Buffer();
            if (request.body() != null) request.body().writeTo(payload);
            calls.add(request.method() + " " + request.url().encodedPath() + " " + payload.readUtf8());
            return new okhttp3.Response.Builder().request(request).protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(200).message("fixture").body(okhttp3.ResponseBody.create("", null)).build();
        }).build();
        var pool = node(database(), http, clock);
        var owner = new SessionSandboxPool.Key("1", "session", 1L, "release", "template", Map.of());
        var state = new E2bSandboxState();
        state.setSandboxId("cloud-02");
        var lease = pool.started(owner, null, state, clock.millis(), 60, 145);
        pool.reap();
        assertThat(calls).isEmpty();
        when(clock.millis()).thenReturn(141000L);
        pool.reap();
        assertThat(lease.expires).isEqualTo(201000L);
        when(clock.millis()).thenReturn(182000L);
        pool.reap();
        assertThat(lease.expires).isEqualTo(242000L);
        when(clock.millis()).thenReturn(223000L);
        pool.reap();
        assertThat(lease.expires).isEqualTo(245000L);
        assertThat(pool.offer(lease, 5, 1)).isTrue();
        when(clock.millis()).thenReturn(229000L);
        pool.reap();
        assertThat(calls).containsExactly("POST /sandboxes/cloud-02/timeout {\"timeout\":60}",
                "POST /sandboxes/cloud-02/timeout {\"timeout\":60}",
                "POST /sandboxes/cloud-02/timeout {\"timeout\":22}", "DELETE /sandboxes/cloud-02 ");
        assertThat(pool.instances()).isEmpty();
    }

    /** 小窗口备用模型和显式输出上限共同限制输入。 */
    @Test
    void contextFollowsBothModels() {
        var agent = mock(PublishedAgent.class);
        when(agent.agent()).thenReturn(mock(AgentSpec.class));
        var primary = mock(ModelConfig.class);
        when(primary.contextWindow()).thenReturn(100000);
        when(agent.model()).thenReturn(primary);
        var policy = new AgentProperties.Context();
        assertThat(ContextBudget.calculate(agent, policy).trigger()).isEqualTo(80000);
        var backup = mock(ModelConfig.class);
        when(backup.contextWindow()).thenReturn(10000);
        when(agent.fallbackModel()).thenReturn(backup);
        when(agent.agent().generation()).thenReturn(new Generation(null, 4000, null, null, null, null));
        var budget = ContextBudget.calculate(agent, policy);
        assertThat(budget.maximum()).isEqualTo(5800);
        assertThat(budget.keep()).isLessThan(budget.trigger());
        policy.setCompactTriggerTokens(4096);
        assertThat(ContextBudget.calculate(agent, policy).trigger()).isEqualTo(4096);
    }

    /** 已有摘要或无可压缩历史时不允许重复请求。 */
    @Test
    void recoveryRequiresAFreshSummary() {
        var system = Msg.builder().role(MsgRole.SYSTEM).textContent("系统").build();
        var summary = Msg.builder().role(MsgRole.USER).name(ConversationCompactor.SUMMARY_MSG_NAME)
                .textContent("摘要").build();
        var model = mock(Model.class);
        var original = new ModelCallInput(List.of(system, summary), List.of(), null, model);
        assertThat(ContextRecovery.rebuild(original, original)).isSameAs(original);
        var next = Msg.builder().role(MsgRole.USER).name(ConversationCompactor.SUMMARY_MSG_NAME)
                .textContent("新摘要").build();
        var prepared = new ModelCallInput(List.of(system, next), List.of(), null, model);
        assertThat(ContextRecovery.rebuild(original, prepared).messages()).containsExactly(system, next);
    }

    /** 用内存平台验证两轮真实 SDK 生命周期只分配一次实例，关闭后只释放一次。 */
    @Test
    void workspaceReuseOnlyCreatesAndKillsOneInstance() throws Exception {
        var allocations = new java.util.concurrent.atomic.AtomicInteger();
        var reconnects = new java.util.concurrent.atomic.AtomicInteger();
        var deletions = new java.util.concurrent.atomic.AtomicInteger();
        var http = new okhttp3.OkHttpClient.Builder().addInterceptor(chain -> {
            var request = chain.request();
            byte[] payload;
            if (request.url().encodedPath().endsWith("/process.Process/Start")) {
                byte[] end = "{\"event\":{\"end\":{\"exitCode\":0}}}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
                payload = java.nio.ByteBuffer.allocate(5 + end.length).put((byte) 0).putInt(end.length).put(end).array();
            } else {
                if ("POST".equals(request.method()) && request.url().encodedPath().endsWith("/sandboxes")) {
                    allocations.incrementAndGet();
                }
                if (request.url().encodedPath().endsWith("/sandboxes/sample/connect")) reconnects.incrementAndGet();
                if ("DELETE".equals(request.method())) deletions.incrementAndGet();
                payload = "{\"sandboxID\":\"sample\",\"envdVersion\":\"0.4.0\",\"envdAccessToken\":\"fixture\"}"
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8);
            }
            return new okhttp3.Response.Builder().request(request).protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(200).message("fixture").body(okhttp3.ResponseBody.create(payload,
                            okhttp3.MediaType.get("application/connect+json"))).build();
        }).build();
        var database = database();
        var pool = node(database, http, Clock.systemUTC());
        var owner = new SessionSandboxPool.Key("1", "session", 1L, "version", "template", Map.of());
        var published = mock(PublishedAgent.class);
        var spec = mock(AgentSpec.class);
        when(published.agent()).thenReturn(spec);
        when(spec.code()).thenReturn("sample");
        for (int turn = 1; turn <= 2; turn++) {
            var recorder = new RunRecorder(null, "", published, new Caller("1", "token"),
                    mock(com.iceeboot.framework.service.agent.IAgentPersistenceService.class),
                    new java.util.concurrent.atomic.AtomicInteger(10));
            recorder.start(List.of());
            var workspace = new io.agentscope.harness.agent.sandbox.WorkspaceSpec();
            workspace.setRoot("/home/user/workspace");
            var filesystem = new ReleasedE2bFilesystemSpec().observe(recorder, ignored -> {});
            filesystem.configure(node(database, http, Clock.systemUTC()), owner, new SandboxConfig("template", 600, 60, true), 300);
            var context = filesystem.apiKey("test-key").apiBaseUrl("https://platform.example.invalid")
                    .domain("example.invalid").templateId("template").workspaceSpec(workspace)
                    .workspaceRoot(workspace.getRoot()).sandboxTimeoutSeconds(600).codec(E2bCodec.JSON).toSandboxContext();
            var options = (E2bSandboxClientOptions) context.getClientOptions();
            options.setHttpClient(http);
            @SuppressWarnings("unchecked")
            var client = (io.agentscope.harness.agent.sandbox.SandboxClient<E2bSandboxClientOptions>) context.getClient();
            var sandbox = client.create(workspace, context.getSnapshotSpec(), options);
            sandbox.start();
            if (turn == 1) assertThat(allocations).hasValue(0);
            sandbox.exec(io.agentscope.core.agent.RuntimeContext.empty(), "pwd", 5);
            sandbox.stop();
            sandbox.shutdown();
            recorder.succeed("完成");
            filesystem.release();
            assertThat(allocations).hasValue(1);
            assertThat(deletions).hasValue(0);
        }
        assertThat(reconnects).hasValue(1);
        var instance = pool.instances().getFirst();
        assertThat(instance.status()).isEqualTo("IDLE");
        assertThat(instance.reuseCount()).isEqualTo(1);
        pool.releaseIdle(instance.id());
        assertThat(pool.instances()).isEmpty();
        assertThat(deletions).hasValue(1);
    }

    /** 用户、智能体、模型限额分别隔离并在结束后释放。 */
    @Test
    void controlsPermitDimensionsIndependently() {
        var config = new AgentProperties();
        config.setMaxConcurrentRunsPerUser(1);
        config.setMaxConcurrentRunsPerAgent(1);
        config.setMaxConcurrentRequestsPerModel(1);
        var control = new AgentRunControl(null, config);
        try {
            control.acquire("u1", "a1");
            assertThat(control.available("u1", "a2")).isFalse();
            assertThat(control.available("u2", "a1")).isFalse();
            assertThat(control.available("u2", "a2")).isTrue();
            control.enterModel(1L);
            assertThatThrownBy(() -> control.enterModel(1L)).hasMessage(
                    com.iceeboot.common.constant.ResponseMessage.Agent.EXECUTION_CAPACITY_EXCEEDED);
            control.enterModel(2L);
            control.leaveModel(2L);
            control.leaveModel(1L);
            control.enterModel(1L);
            control.leaveModel(1L);
            control.release("u1", "a1");
            assertThat(control.available("u1", "a1")).isTrue();
        } finally {
            control.close();
        }
    }

    /** 真实用量高于估算时提前整理，不改变硬窗口和其他模型。 */
    @Test
    void calibratesOnlyTheObservedModel() {
        var feedback = new ContextFeedback();
        var config = mock(ModelConfig.class);
        var other = mock(ModelConfig.class);
        when(config.id()).thenReturn(1L);
        when(other.id()).thenReturn(2L);
        var message = Msg.builder().role(MsgRole.USER).textContent("测试".repeat(4096)).build();
        var input = new ModelCallInput(List.of(message), List.of(), null, mock(Model.class));
        feedback.record(config, input, 0);
        assertThat(feedback.ratio(config)).isOne();
        feedback.record(config, input, 50000);
        assertThat(feedback.ratio(config)).isEqualTo(1.5);
        assertThat(feedback.ratio(other)).isOne();
        var budget = new ContextBudget(10000, 6000, 1500).calibrated(feedback.ratio(config));
        assertThat(budget.maximum()).isEqualTo(10000);
        assertThat(budget.trigger()).isEqualTo(4000);
        assertThat(budget.keep()).isLessThanOrEqualTo(4000 / 3);
    }
}
