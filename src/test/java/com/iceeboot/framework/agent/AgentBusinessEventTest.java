package com.iceeboot.framework.agent;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.common.utils.TokenUtils;
import com.iceeboot.framework.dto.update.agent.AgentEventUpdateDTO;
import com.iceeboot.framework.model.agent.*;
import com.iceeboot.framework.service.agent.*;
import com.iceeboot.framework.service.agent.event.*;
import com.iceeboot.framework.service.agent.impl.*;
import com.iceeboot.framework.service.agent.security.AgentJobAccess;
import com.iceeboot.framework.service.agent.support.AgentJsonCodec;
import jakarta.validation.Validation;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 真实数据库队列与事务，测试不发起外部模型、沙箱或 HTTP 请求。
 * @author CodeIcee
 */
class AgentBusinessEventTest {
    private static final List<String> ALL = List.of("WAITING_HUMAN", "ARTIFACT", "FINISHED");
    private static final String URL = "https://example.org/hooks";
    private static final String KEY = "test-event-key-".repeat(3);
    private final AgentBusinessEvent event = new AgentBusinessEvent("order.paid", "order-1", "整理订单", "chat");
    private final AgentJobAccess access = mock(AgentJobAccess.class);
    private AgentFixture fixture;
    private AgentBusinessEventServiceImpl service;
    private AgentEventOutbox outbox;
    private AgentClient client;
    private long agentId;
    private DataSourceTransactionManager manager;

    /** 使用已发布智能体与真实入队服务，只替换工作线程与登录上下文。 */
    @BeforeEach
    void prepare() throws Exception {
        fixture = new AgentFixture();
        manager = new DataSourceTransactionManager(fixture.jdbc.getDataSource());
        var published = fixture.publish(fixture.save("helper", fixture.model().id(), List.of(), List.of(),
                List.of(), List.of(), false, null));
        agentId = published.agent().id();
        var caller = new Caller("2", "session");
        when(access.current("helper")).thenReturn(caller);
        when(access.fingerprint(caller)).thenReturn("digest");
        var codec = new AgentJsonCodec(fixture.json);
        var storage = AgentFixture.transactional(new AgentJobStorage(fixture.jdbc, codec, fixture.secrets), manager);
        var jobs = new AgentJobServiceImpl(storage, codec, null, mock(AgentJobWorker.class), null, fixture.properties, access);
        client = new AgentClient(null, jobs, storage, access, fixture.json,
                Validation.buildDefaultValidatorFactory().getValidator(), null, fixture.files());
        service = AgentFixture.transactional(new AgentBusinessEventServiceImpl(fixture.jdbc, fixture.store,
                client, fixture.secrets), manager);
        outbox = AgentFixture.transactional(new AgentEventOutbox(fixture.jdbc), manager);
        service.save(agentId, new AgentEventUpdateDTO("order.paid", true, URL, KEY, "", ALL));
    }

    /** 普通异步任务和控制台走相同的入队逻辑，只生成所订阅的通知。 */
    @Test
    void includesOrdinarySubmissions() {
        var config = service.settings(agentId);
        service.save(agentId, new AgentEventUpdateDTO("order.paid", true, "", "", config.revision(), List.of("ARTIFACT")));
        var job = client.submit("helper", "生成产物", "chat", "direct");
        fixture.jdbc.update("INSERT INTO t_agent_run_file(run_id,file_id,purpose) VALUES(?,'doc','OUTPUT')", job.runId());
        fixture.jdbc.update("UPDATE t_agent_job SET status='SUCCEEDED'");
        outbox.collect();
        var logs = service.deliveries(agentId, 0);
        assertThat(logs).hasSize(1);
        assertThat(logs.getFirst().type()).isEqualTo("ARTIFACT");
        assertThat(logs.getFirst().channel()).isEqualTo("SPRING");
    }

    /** 重复业务事件复用任务，参数有变化则拒绝，业务事务回滚不会留下待执行任务。 */
    @Test
    void idempotentAndAtomic() {
        new TransactionTemplate(manager).executeWithoutResult(status -> {
            service.trigger(event);
            status.setRollbackOnly();
        });
        assertThat(fixture.jdbc.queryForObject("SELECT COUNT(*) FROM t_agent_job", Integer.class)).isZero();
        assertThat(fixture.jdbc.queryForObject("SELECT COUNT(*) FROM t_agent_event_run", Integer.class)).isZero();
        var job = service.trigger(event);
        assertThat(service.trigger(event).runId()).isEqualTo(job.runId());
        assertThatThrownBy(() -> service.trigger(new AgentBusinessEvent("order.paid", "order-1", "另一份", "chat")))
                .hasMessage(ResponseMessage.Agent.REQUEST_CONFLICT);
        when(access.current("helper")).thenThrow(new IceeBootException(ResponseMessage.Agent.CALL_FORBIDDEN));
        assertThatThrownBy(() -> service.trigger(event)).hasMessage(ResponseMessage.Agent.CALL_FORBIDDEN);
    }

    /** 地址替换不能沿用旧密钥，轮换加密主密钥不影响原始签名。 */
    @Test
    void protectsSecretAndRevision() {
        var config = service.settings(agentId);
        assertThat(config.secret()).isEqualTo("********");
        assertThatThrownBy(() -> service.save(agentId,
                new AgentEventUpdateDTO("order.paid", true, URL + "/b", config.secret(), config.revision(), ALL)))
                .hasMessage(ResponseMessage.Agent.EVENT_WEBHOOK_INVALID);
        fixture.rotation().rotate();
        var cipher = fixture.jdbc.queryForObject("SELECT secret_cipher FROM t_agent_event_binding", String.class);
        assertThat(cipher).doesNotContain(KEY);
        assertThat(fixture.secrets.decrypt(cipher)).isEqualTo(KEY);
        service.save(agentId, new AgentEventUpdateDTO("order.paid", false, URL, config.secret(), config.revision(), ALL));
        assertThatThrownBy(() -> service.trigger(event)).hasMessage(ResponseMessage.Agent.EVENT_UNBOUND);
        assertThatThrownBy(() -> service.save(agentId,
                new AgentEventUpdateDTO("order.paid", true, URL, KEY, config.revision(), ALL)))
                .hasMessage(ResponseMessage.Agent.EVENT_CONFLICT);
    }

    /** 删除智能体后旧通知失效，其事件名可供新智能体绑定。 */
    @Test
    void deletedBindingDoesNotLeakOrBlockReuse() {
        service.trigger(event);
        fixture.jdbc.update("UPDATE t_agent_job SET status='FAILED'");
        outbox.collect();
        long id = service.deliveries(agentId, 0).getFirst().id();
        fixture.store.deleteAgent(agentId);
        assertThat(outbox.claim(id, System.currentTimeMillis()).active()).isFalse();
        assertThat(fixture.jdbc.queryForObject("SELECT COUNT(*) FROM t_agent_event_binding", Integer.class)).isZero();
    }

    /** 快速答复后即使任务已完成，仍可补发待办和文件通知，重复扫描不重复创建通知。 */
    @Test
    void collectsReferencesAndChecksArtifactOwnership() {
        var job = service.trigger(event);
        var files = fixture.files();
        var caller = new Caller("2", "session");
        var input = files.uploadForCode("helper", caller, "chat", "in.txt", "input".getBytes());
        files.bind(agentId, "2", "chat", job.runId(), List.of(input.id()));
        var output = files.artifact(agentId, "2", "chat", job.runId(), "out.txt", "output".getBytes());
        var other = files.artifact(agentId, "2", "chat", "previous", "out2.txt", "previous".getBytes());
        fixture.jdbc.update("""
                INSERT INTO t_agent_interaction(id,run_id,actor_run_id,agent_code,kind,tool_name,question,options_json,preview,status,expires_at,created_at)
                VALUES('wait',?,?,'helper','QUESTION','ask_human','secret','[]','secret','ANSWERED',1,1)
                """, job.runId(), job.runId());
        fixture.jdbc.update("UPDATE t_agent_job SET status='SUCCEEDED'");
        outbox.collect();
        outbox.collect();
        var logs = service.deliveries(agentId, 0);
        assertThat(logs).hasSize(6);
        assertThat(logs).extracting("referenceId").containsOnly("wait", job.runId(), output.id());
        assertThat(logs.toString()).doesNotContain(KEY, "secret", "整理订单", "out.txt");
        try (var auth = mockStatic(TokenUtils.class)) {
            auth.when(TokenUtils::getCurrentUserId).thenReturn(2L);
            assertThat(client.artifacts(job.runId())).extracting("id").containsExactly(output.id());
            assertThat(client.downloadArtifact(job.runId(), output.id()).content()).isEqualTo("output".getBytes());
            assertThatThrownBy(() -> client.downloadArtifact(job.runId(), input.id())).hasMessage(ResponseMessage.Agent.FILE_NOT_FOUND);
            assertThatThrownBy(() -> client.downloadArtifact(job.runId(), other.id())).hasMessage(ResponseMessage.Agent.FILE_NOT_FOUND);
            auth.when(TokenUtils::getCurrentUserId).thenReturn(3L);
            assertThatThrownBy(() -> client.artifacts(job.runId())).isInstanceOf(IceeBootException.class);
        }
    }

    /** 退避、过期租约、失败重投及过期配置隔离。 */
    @Test
    void retriesOnlyFailedNotice() {
        service.trigger(event);
        fixture.jdbc.update("UPDATE t_agent_job SET status='FAILED'");
        outbox.collect();
        var id = service.deliveries(agentId, 0).stream().filter(r -> "WEBHOOK".equals(r.channel())).findFirst().orElseThrow().id();
        long now = System.currentTimeMillis() + 100;
        var stale = outbox.claim(id, now);
        assertThat(outbox.claim(id, now)).isNull();
        now += 61000;
        for (int i = 0; i < 4; i++) {
            var attempt = outbox.claim(id, now);
            assertThat(attempt.active()).isTrue();
            outbox.finish(stale, true, "旧租约", now);
            outbox.finish(attempt, false, "HTTP 500", now);
            assertThat(outbox.pending(now + 100)).doesNotContain(id);
            now += 310000;
        }
        assertThat(outbox.claim(id, now)).isNull();
        assertThatThrownBy(() -> service.retry(agentId + 1, id)).isInstanceOf(IceeBootException.class);
        service.retry(agentId, id);
        assertThatThrownBy(() -> service.retry(agentId, id)).hasMessage(ResponseMessage.Agent.EVENT_RETRY_REJECTED);
        var config = service.settings(agentId);
        service.save(agentId, new AgentEventUpdateDTO(config.eventName(), true, URL + "/new", KEY, config.revision(), ALL));
        var skipped = outbox.claim(id, now);
        assertThat(skipped.active()).isFalse();
        assertThat(skipped.notice().deliveryId()).isEqualTo(stale.notice().deliveryId());
        assertThat(fixture.jdbc.queryForObject("SELECT COUNT(*) FROM t_agent_job", Integer.class)).isOne();
    }
}
