package com.iceeboot.framework.controller.agent;

import com.iceeboot.common.annotation.RequirePermission;
import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.core.domain.R;
import com.iceeboot.common.enums.ResultCodeEnum;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.common.utils.TokenUtils;
import com.iceeboot.framework.dto.create.agent.*;
import com.iceeboot.framework.dto.update.agent.*;
import com.iceeboot.framework.enums.agent.*;
import com.iceeboot.framework.model.agent.*;
import com.iceeboot.framework.service.agent.*;
import com.iceeboot.framework.service.agent.IAgentPersistenceService;
import com.iceeboot.framework.service.agent.convert.AgentApiConverter;
import com.iceeboot.framework.service.system.ISysUserService;
import com.iceeboot.framework.vo.agent.*;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import jakarta.validation.Valid;

import lombok.RequiredArgsConstructor;

import org.springframework.web.bind.annotation.*;

import java.util.List;

import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** 控制台异步执行入口。
 * @author CodeIcee
 */
@Tag(name = "智能体任务")
@RequiredArgsConstructor
@RestController
@RequestMapping("/v1/agents/{code}/runs")
public class AgentJobController {
    private final IAgentJobService jobs;
    private final ISysUserService users;
    private final AgentApiConverter converter;

    /** 订阅和取消均须重新验证当前登录用户。 */
    private Caller admin() {
        Long id = TokenUtils.getCurrentUserId();
        if (id == null || !users.getUserRoles(id).contains("superAdmin"))
            throw new IceeBootException(
                    ResultCodeEnum.FORBIDDEN.getCode(), ResponseMessage.Agent.SUPER_ADMIN_REQUIRED);
        return new Caller(id.toString(), TokenUtils.getToken());
    }

    /** 客户端只提供幂等标识，不指定内部执行编号。 */
    @Operation(summary = "提交智能体任务")
    @PostMapping
    @RequirePermission(dynamic = true)
    public R<AgentJobVO> submit(@PathVariable String code, @Valid @RequestBody AgentJobDTO input) {
        return R.ok(jobs.submit(code, input.getRequestId(),
                new InvokeRequest(input.getInput(), input.getSessionId(), input.getAttachmentIds()), admin()));
    }

    /** 查询任务回执。 */
    @Operation(summary = "查询智能体任务")
    @GetMapping("/{runId}")
    @RequirePermission(dynamic = true)
    public R<AgentJobVO> status(@PathVariable String code, @PathVariable String runId) {
        return R.ok(jobs.status(code, runId, admin()));
    }

    /** 只断开事件订阅，执行任务由显式取消接口管理。 */
    @Operation(summary = "续接智能体输出")
    @GetMapping(value = "/{runId}/events", produces = "text/event-stream")
    @RequirePermission(dynamic = true)
    public SseEmitter stream(@PathVariable String code, @PathVariable String runId,
            @RequestParam(defaultValue = "0") long after,
            @RequestHeader(value = "Last-Event-ID", required = false) Long lastEvent,
            jakarta.servlet.http.HttpServletResponse response) {
        if (lastEvent != null) after = Math.max(after, lastEvent);
        var events = jobs.events(code, runId, after, admin());
        response.setHeader("X-Accel-Buffering", "no");
        response.setHeader("Cache-Control", "no-store, no-transform");
        var emitter = new SseEmitter(0L);
        var reader = reactor.core.Disposables.swap();
        emitter.onCompletion(reader::dispose);
        emitter.onTimeout(reader::dispose);
        emitter.onError(error -> reader.dispose());
        reader.update(events.subscribe(event -> {
            try {
                var frame = SseEmitter.event().name("progress");
                if (event.sequence() > 0) frame.id(Long.toString(event.sequence()));
                emitter.send(frame.data(converter.convert(event, AgentProgressVO.class)));
            } catch (java.io.IOException error) {
                reader.dispose();
            }
        }, emitter::completeWithError, emitter::complete));
        return emitter;
    }

    /** 停止指定任务。 */
    @Operation(summary = "停止智能体任务")
    @PostMapping("/{runId}/cancel")
    @RequirePermission(dynamic = true)
    public R<AgentJobVO> cancel(@PathVariable String code, @PathVariable String runId) {
        return R.ok(jobs.cancel(code, runId, admin()));
    }
}
