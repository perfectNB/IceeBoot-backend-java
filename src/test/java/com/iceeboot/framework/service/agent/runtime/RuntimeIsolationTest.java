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
import java.util.concurrent.TimeUnit;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 运行时资源与压缩边界。
 * @author CodeIcee
 */
class RuntimeIsolationTest {
    /** 不同会话和版本不能取走连接，单次借用后立即移出池。 */
    @Test
    void sandboxIsExclusiveAndScoped() {
        var pool = new SessionSandboxPool();
        var owner = new SessionSandboxPool.Key("1", "session", 1L, "release", "template");
        long expires = System.nanoTime() + TimeUnit.MINUTES.toNanos(10);
        var state = new E2bSandboxState();
        state.setWorkspaceSpec(new io.agentscope.harness.agent.sandbox.WorkspaceSpec());
        var entry = new SessionSandboxPool.Idle(state, new E2bSandboxClientOptions(), expires, expires);
        pool.offer(owner, entry);
        assertThat(pool.take(new SessionSandboxPool.Key("2", "session", 1L, "release", "template"), 1)).isNull();
        assertThat(pool.take(new SessionSandboxPool.Key("1", "another", 1L, "release", "template"), 1)).isNull();
        assertThat(pool.take(new SessionSandboxPool.Key("1", "session", 1L, "next", "template"), 1)).isNull();
        assertThat(pool.take(owner, 300)).isSameAs(entry);
        assertThat(pool.take(owner, 300)).isNull();
        pool.offer(owner, entry);
        assertThat(pool.take(owner, 601)).isNull();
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
        var pool = new SessionSandboxPool();
        var owner = new SessionSandboxPool.Key("1", "session", 1L, "version", "template");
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
            filesystem.configure(pool, owner, new SandboxConfig("template", 600, 60, true), 300);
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
        pool.reap(true);
        assertThat(deletions).hasValue(1);
    }
}
