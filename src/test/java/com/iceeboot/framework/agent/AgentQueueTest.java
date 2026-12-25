package com.iceeboot.framework.agent;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.enums.agent.AgentProgressType;
import com.iceeboot.framework.model.agent.*;
import com.iceeboot.framework.service.agent.impl.*;
import com.iceeboot.framework.service.agent.runtime.AgentEventNotifier;
import com.iceeboot.framework.service.agent.support.AgentJsonCodec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.*;

/** 使用两个独立存储对象模拟跨节点认领和重启。
 * @author CodeIcee
 */
class AgentQueueTest {
    private AgentFixture fixture;
    private AgentJobStorage storage;
    private AgentJobStorage peer;

    /** 每个用例独占一份数据库。 */
    @BeforeEach
    void setup() throws Exception {
        fixture = new AgentFixture();
        var codec = new AgentJsonCodec(fixture.json);
        storage = new AgentJobStorage(fixture.jdbc, codec, fixture.secrets);
        peer = new AgentJobStorage(fixture.jdbc, codec, fixture.secrets);
    }

    /** 全部任务使用同一账号，容量上限三条。 */
    private void enqueue(String id, String session) {
        var pending = new AgentJobStorage.Pending(new InvokeRequest("私密输入", session), "登录摘要");
        storage.enqueue(id, "1", "chat", id, "fingerprint", pending, 3);
    }

    /** 同会话按提交顺序执行，其他会话可以并行，满载下重复提交仍返回原回执。 */
    @Test
    void holdsSessionOrderWithoutBlockingOtherSessions() {
        enqueue("first", "same");
        enqueue("second", "same");
        enqueue("third", "another");
        enqueue("third", "another");
        assertThatThrownBy(() -> enqueue("fourth", "other")).hasMessage(ResponseMessage.Agent.JOB_QUEUE_FULL);
        assertThat(peer.require("1", "chat", "third").queuePosition()).isEqualTo(3);
        assertThat(peer.waiting(10, 900)).extracting(AgentJobStorage.Claim::id).containsExactly("first", "third");
        var first = storage.waiting(10, 900).getFirst();
        var other = peer.waiting(10, 900).getFirst();
        assertThat(storage.claim(first)).isTrue();
        assertThat(peer.claim(other)).isFalse();
        assertThat(peer.input(other)).isNull();
        assertThat(storage.input(first).input().input()).isEqualTo("私密输入");
        String cipher = fixture.jdbc.queryForObject("SELECT request_cipher FROM t_agent_job WHERE run_id='first'", String.class);
        assertThat(cipher).doesNotContain("私密输入", "登录摘要");
        assertThat(storage.start(first, 900)).isTrue();
        assertThat(peer.waiting(10, 900)).extracting(AgentJobStorage.Claim::id).containsExactly("third");
        storage.fail("first");
        assertThat(peer.waiting(10, 900).getFirst().id()).isEqualTo("second");
        assertThatThrownBy(() -> peer.ownedCode("2", "first")).isInstanceOf(IceeBootException.class);
    }

    /** 认领者失联只允许在外部执行开始前交接。 */
    @Test
    void reclaimsOnlyBeforeStartingAndRejectsExpiredClaims() {
        enqueue("lost", "a");
        var old = storage.waiting(1, 900).getFirst();
        assertThat(storage.claim(old)).isTrue();
        fixture.jdbc.update("UPDATE t_agent_job SET claim_until=TIMESTAMPADD(SECOND,-1,CURRENT_TIMESTAMP)");
        var fresh = peer.waiting(1, 900).getFirst();
        assertThat(peer.claim(fresh)).isTrue();
        assertThat(storage.start(old, 900)).isFalse();
        assertThat(peer.start(fresh, 900)).isTrue();
        assertThat(storage.waiting(10, 900)).isEmpty();
        enqueue("late", "b");
        var late = storage.waiting(1, 900).getFirst();
        assertThat(storage.claim(late)).isTrue();
        fixture.jdbc.update("UPDATE t_agent_job SET queued_at=TIMESTAMPADD(HOUR,-1,CURRENT_TIMESTAMP)");
        assertThat(storage.start(late, 900)).isFalse();
        assertThat(peer.waiting(1, 900)).isEmpty();
        peer.expireQueue(900);
        assertThat(storage.require("1", "chat", "late").error()).isEqualTo(ResponseMessage.Agent.JOB_EXPIRED);
    }

    /** 排队期间取消必须阻止已认领的节点开始运行。 */
    @Test
    void cancellationWinsBeforeStart() {
        enqueue("stop", "a");
        var claim = storage.waiting(1, 900).getFirst();
        assertThat(storage.claim(claim)).isTrue();
        peer.cancel("stop");
        assertThat(storage.start(claim, 900)).isFalse();
        assertThat(storage.require("1", "chat", "stop").status()).isEqualTo("CANCELLED");
        assertThat(storage.input(claim)).isNull();
    }

    /** 已完成的对话恢复最终结果，续接客户端只收到未读取的终态。 */
    @Test
    void recoversCommittedAnswerWithoutRerunningTools() {
        enqueue("lost", "s");
        var claim = storage.waiting(1, 900).getFirst();
        assertThat(storage.claim(claim)).isTrue();
        assertThat(storage.start(claim, 900)).isTrue();
        storage.append("lost", List.of(new AgentProgress(1, AgentProgressType.TEXT_DELTA, "lost", "lost", "",
                "chat", "", "部分", "", "", "RUNNING", 1)), "RUNNING");
        fixture.jdbc.update("""
                INSERT INTO t_agent_message(agent_id,user_id,session_id,run_id,role,content,status)
                VALUES(1,'1','s','lost','assistant','完整结果','SUCCEEDED')
                """);
        fixture.jdbc.update("UPDATE t_agent_job SET updated_at=TIMESTAMPADD(MINUTE,-5,CURRENT_TIMESTAMP)");
        peer.sweep();
        peer.sweep();
        var job = storage.require("1", "chat", "lost");
        assertThat(job.lastSequence()).isEqualTo(2);
        assertThat(job.output()).isEqualTo("完整结果");
        var notifier = new AgentEventNotifier(new DefaultListableBeanFactory().getBeanProvider(StringRedisTemplate.class));
        var service = new AgentJobServiceImpl(storage, null, null, null, notifier, fixture.properties, null);
        var caller = new Caller("1", "token");
        var events = service.events("chat", "lost", 1, caller).collectList().block(Duration.ofSeconds(2));
        assertThat(events).singleElement().satisfies(event -> {
            assertThat(event.type()).isEqualTo(AgentProgressType.RUN_FINISHED);
            assertThat(event.text()).isEqualTo("完整结果");
        });
        assertThat(service.events("chat", "lost", 2, caller).collectList().block(Duration.ofSeconds(2))).isEmpty();
        notifier.close();
    }
}
