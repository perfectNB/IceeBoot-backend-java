package com.iceeboot.framework.agent;

import cn.dev33.satoken.stp.StpUtil;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.utils.TokenUtils;
import com.iceeboot.config.agent.AgentProperties;
import com.iceeboot.framework.entity.system.UserDO;
import com.iceeboot.framework.enums.agent.AgentProgressType;
import com.iceeboot.framework.model.agent.*;
import com.iceeboot.framework.service.agent.*;
import com.iceeboot.framework.service.agent.impl.AgentJobStorage;
import com.iceeboot.framework.service.agent.security.AgentJobAccess;
import com.iceeboot.framework.service.system.ISysUserService;
import com.iceeboot.framework.vo.agent.AgentJobVO;
import jakarta.validation.Validation;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

import java.util.List;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 验证业务入口的身份、输出校验和事件过滤边界。
 * @author CodeIcee
 */
class AgentClientTest {
    private final IAgentExecutionService execution = mock(IAgentExecutionService.class);
    private final IAgentJobService jobs = mock(IAgentJobService.class);
    private final AgentJobStorage storage = mock(AgentJobStorage.class);
    private final AgentJobAccess access = mock(AgentJobAccess.class);
    private final Caller caller = new Caller("2", "session");

    /** 同一组选项经普通调用与队列提交后仍保留传入的技能、会话和附件。 */
    @Test
    void forwardsTurnOptions() {
        when(access.current("chat")).thenReturn(caller);
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var client = new AgentClient(execution, jobs, storage, access, new ObjectMapper(), factory.getValidator(), null, null);
            var options = AgentOptions.builder().sessionId("s").skillCodes(List.of("brief")).attachmentIds(List.of("f")).build();
            client.chat("chat", "摘要", options);
            client.submitWithOptions("chat", "摘要", "request", options);
            var expected = new InvokeRequest("摘要", "s", List.of("f"), List.of("brief"), null);
            verify(execution).invoke("chat", expected, caller);
            verify(jobs).submit("chat", "request", expected, caller);
        }
    }

    /** 结构化业务响应。
     * @author CodeIcee
     */
    private record Answer(@NotBlank String text) {}

    /** 拒绝类型校验失败或包含尾随内容的模型响应。 */
    @Test
    void validatesStructuredResultsAndRejectsTrailingTokens() {
        when(access.current("chat")).thenReturn(caller);
        when(execution.invoke(eq("chat"), any(), eq(caller))).thenReturn(
                new InvokeResult("r", "{\"text\":\"完成\"}", 1, 1, true),
                new InvokeResult("r", "{\"text\":\"\"}", 1, 1, true),
                new InvokeResult("r", "{\"text\":\"完成\"}{}", 1, 1, true));
        try (var validators = Validation.buildDefaultValidatorFactory()) {
            var client = new AgentClient(execution, jobs, storage, access, new ObjectMapper(), validators.getValidator(), null, null);
            assertThat(client.chat("chat", "测试", Answer.class).text()).isEqualTo("完成");
            assertThatThrownBy(() -> client.chat("chat", "测试", Answer.class)).hasMessage(ResponseMessage.Agent.JOB_OUTPUT_INVALID);
            assertThatThrownBy(() -> client.chat("chat", "测试", Answer.class)).hasMessage(ResponseMessage.Agent.JOB_OUTPUT_INVALID);
            assertThatThrownBy(() -> client.submit("chat", "输入", "s", "")).hasMessage(ResponseMessage.Agent.INVALID_INVOCATION);
        }
    }

    /** 用同一根任务产生工具、子任务和根任务事件。 */
    private AgentProgress event(long sequence, String id, AgentProgressType type) {
        return new AgentProgress(sequence, type, "root", id, "", "chat", "", "内容", "", "", "RUNNING", 1);
    }

    /** 业务端不得收到原始工具、分析通道和子任务信息。 */
    @Test
    void bindsOwnerAndFiltersPrivilegedEvents() {
        try (var token = mockStatic(TokenUtils.class)) {
            token.when(TokenUtils::getCurrentUserId).thenReturn(2L);
            when(access.current("chat")).thenReturn(caller);
            when(storage.ownedCode("2", "root")).thenReturn("chat");
            when(jobs.events("chat", "root", 1, caller)).thenReturn(Flux.just(
                    event(2, "child", AgentProgressType.TEXT_DELTA), event(3, "root", AgentProgressType.TOOL_FINISHED),
                    event(4, "root", AgentProgressType.REASONING_DELTA), event(5, "root", AgentProgressType.TEXT_DELTA),
                    event(6, "root", AgentProgressType.RUN_FINISHED)));
            var client = new AgentClient(execution, jobs, storage, access, null, null, null, null);
            assertThat(client.events("root", 1).collectList().block()).extracting(AgentProgress::sequence).containsExactly(5L, 6L);
            client.result("root");
            client.cancel("root");
            verify(jobs).status("chat", "root", caller);
            verify(jobs).cancel("chat", "root", caller);
            verify(access, times(3)).current("chat");
        }
    }

    /** 业务流只收到根任务待办编号，纯文本流无法给出决定时必须取消任务。 */
    @Test
    void sanitizesWaitingEventAndStopsTextOnlyStream() {
        var pending = new AgentProgress(1, AgentProgressType.PHASE, "root", "child", "root", "helper",
                "确认工具", "参数", "item", "send", "WAITING_HUMAN", 1);
        var job = new AgentJobVO("root", "s", "RUNNING", 1, null, null, null);
        when(access.current("chat")).thenReturn(caller);
        when(storage.ownedCode("2", "root")).thenReturn("chat");
        when(jobs.submit(eq("chat"), anyString(), any(), eq(caller))).thenReturn(job);
        when(jobs.events("chat", "root", 0L, caller)).thenReturn(Flux.just(pending));
        try (var validators = Validation.buildDefaultValidatorFactory(); var token = mockStatic(TokenUtils.class)) {
            token.when(TokenUtils::getCurrentUserId).thenReturn(2L);
            var interactions = mock(IAgentInteractionService.class);
            var client = new AgentClient(execution, jobs, storage, access, new ObjectMapper(),
                    validators.getValidator(), interactions, null);
            assertThat(client.events("root", 0).blockFirst()).isEqualTo(new AgentProgress(1, AgentProgressType.PHASE,
                    "root", "root", "", "chat", "等待用户答复", "", "item", "", "WAITING_HUMAN", 1));
            client.interactions("root");
            client.answer("root", "question", "答复");
            client.confirm("root", "item", false);
            verify(interactions).list("chat", "root", caller);
            verify(interactions).reply("chat", "root", "question", caller, "答复", null);
            verify(interactions).reply("chat", "root", "item", caller, null, false);
            verify(jobs, never()).cancel("chat", "root", caller);
            assertThatThrownBy(() -> client.stream("chat", "发送").blockLast(java.time.Duration.ofSeconds(5)))
                    .hasMessage(ResponseMessage.Agent.HUMAN_REQUIRED);
            verify(jobs).cancel("chat", "root", caller);
        }
    }

    /** 排队后登录失效、权限撤销、账号禁用都必须阻止执行。 */
    @Test
    void verifiesOriginalSessionAndActivePermissionAtDispatch() {
        var properties = new AgentProperties();
        properties.getInvocationPermissions().put("chat", "order:read:api");
        var users = mock(ISysUserService.class);
        var user = new UserDO();
        user.setStatus("active");
        when(users.getById(2L)).thenReturn(user);
        when(users.getUserPermissions(2L)).thenReturn(List.of("order:read:api"));
        var guard = new AgentJobAccess(properties, users);
        String digest = guard.fingerprint(caller);
        try (var login = mockStatic(StpUtil.class)) {
            login.when(() -> StpUtil.getTokenValueListByLoginId(2L)).thenReturn(List.of("another"));
            assertThatThrownBy(() -> guard.restore("2", "chat", digest)).hasMessage(ResponseMessage.Agent.JOB_SESSION_EXPIRED);
            login.when(() -> StpUtil.getTokenValueListByLoginId(2L)).thenReturn(List.of("another", "session"));
            login.when(() -> StpUtil.getLoginIdByToken("session")).thenReturn(2L);
            assertThat(guard.restore("2", "chat", digest)).isEqualTo(caller);
            when(users.getUserPermissions(2L)).thenReturn(List.of());
            assertThatThrownBy(() -> guard.restore("2", "chat", digest)).hasMessage(ResponseMessage.Agent.JOB_SESSION_EXPIRED);
            when(users.getUserRoles(2L)).thenReturn(List.of("superAdmin"));
            user.setStatus("inactive");
            assertThatThrownBy(() -> guard.restore("2", "chat", digest)).hasMessage(ResponseMessage.Agent.JOB_SESSION_EXPIRED);
        }
    }
}
