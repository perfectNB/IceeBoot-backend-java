package com.iceeboot.framework.controller.agent;

import com.iceeboot.common.annotation.RequirePermission;
import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.core.domain.R;
import com.iceeboot.common.core.domain.PageResult;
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

/** 管理入口默认只授权超级管理员，按请求方法与路径动态校验权限，缺少配置时禁止放行。 */
@Tag(name = "智能体控制台")
@RequiredArgsConstructor
@RestController
@RequestMapping("/v1/agent-console")
public class AgentConsoleController {
    private final IAgentConfigurationService configs;
    private final IAgentExecutionService execution;
    private final IAgentPersistenceService store;
    private final ISysUserService users;

    private final AgentApiConverter converter;
    private final IAgentConversationService conversations;

    private Caller admin() {
        Long id = TokenUtils.getCurrentUserId();
        if (id == null || !users.getUserRoles(id).contains("superAdmin"))
            throw new IceeBootException(
                    ResultCodeEnum.FORBIDDEN.getCode(), ResponseMessage.Agent.SUPER_ADMIN_REQUIRED);
        return new Caller(id.toString(), TokenUtils.getToken());
    }

    @Operation(summary = "智能体用量概览")
    @GetMapping("/usage")
    @RequirePermission(dynamic = true)
    public R<UsageOverviewVO> usage(@RequestParam(defaultValue = "MONTH") UsagePeriod period) {
        admin();
        return R.ok(store.usageOverview(period));
    }

    @Operation(summary = "查询模型连接列表")
    @GetMapping("/models")
    @RequirePermission(dynamic = true)
    public R<List<AgentModelVO>> models() {
        admin();
        return R.ok(
                configs.models().stream()
                        .map(value -> converter.convert(value, AgentModelVO.class))
                        .toList());
    }

    @Operation(summary = "新增模型连接")
    @PostMapping("/models")
    @RequirePermission(dynamic = true)
    public R<AgentModelVO> saveModel(@Valid @RequestBody AgentModelDTO request) {
        admin();
        return R.ok(
                converter.convert(
                        configs.saveModel(converter.convert(request, ModelConfig.class)),
                        AgentModelVO.class));
    }

    @Operation(summary = "删除模型连接")
    @DeleteMapping("/models/{id}")
    @RequirePermission(dynamic = true)
    public R<Void> deleteModel(@PathVariable long id) {
        admin();
        store.deleteModel(id);
        return R.ok();
    }

    @Operation(summary = "直接调用模型")
    @PostMapping("/models/invoke")
    @RequirePermission(dynamic = true)
    public R<String> invokeModel(@Valid @RequestBody AgentModelInvokeDTO request) {
        Caller caller = admin();
        return R.ok(
                ResponseMessage.Agent.INVOKE_SUCCESS,
                execution.invokeModel(
                        converter.convert(request, ModelInvokeRequest.class), caller));
    }

    @Operation(summary = "查询能力列表")
    @GetMapping("/capabilities")
    @RequirePermission(dynamic = true)
    public R<List<AgentCapabilityVO>> capabilities() {
        admin();
        return R.ok(
                configs.capabilities().stream()
                        .map(value -> converter.convert(value, AgentCapabilityVO.class))
                        .toList());
    }

    @Operation(summary = "新增能力")
    @PostMapping("/capabilities")
    @RequirePermission(dynamic = true)
    public R<AgentCapabilityVO> saveCapability(@Valid @RequestBody AgentCapabilityDTO request) {
        admin();
        return R.ok(
                converter.convert(
                        configs.saveCapability(converter.convert(request, Capability.class)),
                        AgentCapabilityVO.class));
    }

    @Operation(summary = "删除能力")
    @DeleteMapping("/capabilities/{id}")
    @RequirePermission(dynamic = true)
    public R<Void> deleteCapability(@PathVariable long id) {
        admin();
        store.deleteCapability(id);
        return R.ok();
    }

    @Operation(summary = "查询智能体列表")
    @GetMapping("/agents")
    @RequirePermission(dynamic = true)
    public R<List<AgentVO>> agents() {
        admin();
        return R.ok(
                configs.agents().stream()
                        .map(value -> converter.convert(value, AgentVO.class))
                        .toList());
    }

    @Operation(summary = "分页查询智能体")
    @GetMapping(value = "/agents", params = {"pageNum", "!view"})
    @RequirePermission(dynamic = true)
    public R<PageResult<AgentVO>> getAgentPage(@RequestParam int pageNum, @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(defaultValue = "") String keyword, @RequestParam(required = false) Boolean published) {
        admin();
        if (pageNum < 1 || pageSize < 1 || pageSize > 100 || keyword.length() > 256)
            throw new IceeBootException(ResponseMessage.Agent.REQUEST_INVALID);
        var page = configs.getAgentPage(pageNum, pageSize, keyword.strip(), published);
        return R.ok(PageResult.of(page.getRecords().stream().map(row -> converter.convert(row, AgentVO.class)).toList(),
                page.getTotal(), page.getCurrent(), page.getSize()));
    }

    @Operation(summary = "查询智能体选项")
    @GetMapping(value = "/agents", params = "view=options")
    @RequirePermission(dynamic = true)
    public R<List<AgentOptionVO>> getAgentOptions() {
        admin();
        return R.ok(configs.getAgentOptions());
    }

    @Operation(summary = "查询智能体详情")
    @GetMapping("/agents/{id}")
    @RequirePermission(dynamic = true)
    public R<AgentVO> agent(@PathVariable long id) {
        admin();
        return R.ok(converter.convert(configs.agent(id), AgentVO.class));
    }

    @Operation(summary = "新增智能体")
    @PostMapping("/agents")
    @RequirePermission(dynamic = true)
    public R<AgentVO> saveAgent(@Valid @RequestBody AgentDefinitionDTO request) {
        admin();
        if (request.getId() != null) throw new IceeBootException(ResponseMessage.Agent.REQUEST_INVALID);
        return R.ok(
                converter.convert(
                        configs.saveAgent(converter.convert(request, AgentSpec.class)),
                        AgentVO.class));
    }

    @Operation(summary = "删除智能体")
    @DeleteMapping("/agents/{id}")
    @RequirePermission(dynamic = true)
    public R<Void> deleteAgent(@PathVariable long id) {
        admin();
        store.deleteAgent(id);
        return R.ok();
    }

    @Operation(summary = "查询智能体发布版本")
    @GetMapping("/agents/{id}/releases")
    @RequirePermission(dynamic = true)
    public R<List<AgentReleaseVO>> releases(@PathVariable long id) {
        admin();
        return R.ok(
                store.releases(id).stream()
                        .map(value -> converter.convert(value, AgentReleaseVO.class))
                        .toList());
    }

    @Operation(summary = "发布智能体")
    @PostMapping("/agents/{id}/publish")
    @RequirePermission(dynamic = true)
    public R<AgentReleaseVO> publish(@PathVariable long id,
            @Valid @RequestBody(required = false) AgentPublishDTO expected) {
        Caller caller = admin();
        return R.ok(converter.convert(configs.publish(id, caller.userId(), expected), AgentReleaseVO.class));
    }

    @Operation(summary = "调用智能体")
    @PostMapping("/agents/by-code/{code}/invoke")
    @RequirePermission(dynamic = true)
    public R<AgentInvokeVO> invoke(
            @PathVariable String code, @Valid @RequestBody AgentInvokeDTO request) {
        Caller caller = admin();
        return R.ok(
                converter.convert(
                        execution.invoke(
                                code, converter.convert(request, InvokeRequest.class), caller),
                        AgentInvokeVO.class));
    }

    @Operation(summary = "流式调用智能体")
    @PostMapping(value = "/agents/by-code/{code}/stream", produces = org.springframework.http.MediaType.TEXT_EVENT_STREAM_VALUE)
    @RequirePermission(dynamic = true)
    public org.springframework.web.servlet.mvc.method.annotation.SseEmitter stream(
            @PathVariable String code, @Valid @RequestBody AgentInvokeDTO request,
            jakarta.servlet.http.HttpServletResponse response) {
        Caller caller = admin();
        response.setHeader("X-Accel-Buffering", "no");
        response.setHeader("Cache-Control", "no-cache, no-transform");
        // 超时由执行服务统一控制，避免 Servlet 默认的短异步超时截断长工具调用。
        var emitter = new org.springframework.web.servlet.mvc.method.annotation.SseEmitter(0L);
        var subscription = new java.util.concurrent.atomic.AtomicReference<reactor.core.Disposable>();
        Runnable dispose = () -> { var value = subscription.get(); if (value != null) value.dispose(); };
        emitter.onCompletion(dispose);
        emitter.onTimeout(dispose);
        emitter.onError(error -> dispose.run());
        subscription.set(execution.stream(code, converter.convert(request, InvokeRequest.class), caller).subscribe(event -> {
            try {
                emitter.send(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.event().name("progress")
                        .id(Long.toString(event.sequence())).data(converter.convert(event, AgentProgressVO.class)));
            } catch (java.io.IOException error) { dispose.run(); }
        }, emitter::completeWithError, emitter::complete));
        return emitter;
    }

    @Operation(summary = "查询会话执行过程")
    @GetMapping("/agents/{id}/sessions/{sessionId}/events")
    @RequirePermission(dynamic = true)
    public R<List<AgentProgressVO>> progress(@PathVariable long id, @PathVariable String sessionId, @RequestParam String runId) {
        Caller caller = admin();
        return R.ok(conversations.progress(id, caller.userId(), sessionId, runId).stream()
                .map(event -> converter.convert(event, AgentProgressVO.class)).toList());
    }

    @Operation(summary = "查询执行记录列表")
    @GetMapping("/runs")
    @RequirePermission(dynamic = true)
    public R<List<AgentRunVO>> runs() {
        admin();
        return R.ok(
                store.runs().stream()
                        .map(value -> converter.convert(value, AgentRunVO.class))
                        .toList());
    }

    @Operation(summary = "查询执行记录详情")
    @GetMapping("/runs/{id}")
    @RequirePermission(dynamic = true)
    public R<AgentRunDetailVO> run(@PathVariable String id) {
        admin();
        return R.ok(converter.convert(store.runDetail(id), AgentRunDetailVO.class));
    }

    @Operation(summary = "更新模型连接")
    @PutMapping("/models")
    @RequirePermission(dynamic = true)
    public R<AgentModelVO> updateModelConfig(@Valid @RequestBody AgentModelUpdateDTO request) {
        admin();
        return R.ok(
                converter.convert(
                        configs.saveModel(converter.convert(request, ModelConfig.class)),
                        AgentModelVO.class));
    }

    @Operation(summary = "更新智能体")
    @PutMapping("/agents")
    @RequirePermission(dynamic = true)
    public R<AgentVO> updateAgentSpec(@Valid @RequestBody AgentDefinitionUpdateDTO request) {
        Caller caller = admin();
        if ((request.getPrivatePolicy() != null || request.getSharedPolicy() != null)
                && !users.getUserPermissions(Long.valueOf(caller.userId())).contains("ai:memory:policy-write:api")) {
            throw new IceeBootException(ResultCodeEnum.FORBIDDEN.getCode(), ResponseMessage.Agent.PERMISSION_DENIED);
        }
        var saved = configs.saveDraft(converter.convert(request, AgentSpec.class), request.getDraftRevision(),
                request.getPrivatePolicy(), request.getSharedPolicy());
        return R.ok(converter.convert(saved, AgentVO.class));
    }

    @Operation(summary = "更新能力")
    @PutMapping("/capabilities")
    @RequirePermission(dynamic = true)
    public R<AgentCapabilityVO> updateCapability(
            @Valid @RequestBody AgentCapabilityUpdateDTO request) {
        admin();
        return R.ok(
                converter.convert(
                        configs.saveCapability(converter.convert(request, Capability.class)),
                        AgentCapabilityVO.class));
    }

    @Operation(summary = "查询智能体会话")
    @GetMapping("/agents/{id}/sessions")
    @RequirePermission(dynamic = true)
    public R<List<AgentSessionVO>> sessions(@PathVariable long id, @RequestParam(defaultValue="0") int offset) {
        Caller caller=admin();
        return R.ok(conversations.sessions(id,caller.userId(),offset).stream()
                .map(converter::sessionVO).toList());
    }
    @Operation(summary = "创建智能体会话")
    @PostMapping("/agents/{id}/sessions")
    @RequirePermission(dynamic = true)
    public R<AgentSessionVO> createSession(@PathVariable long id,@Valid @RequestBody AgentSessionDTO request) {
        Caller caller=admin();
        AgentView agent=store.agent(id);
        PublishedAgent release=store.release(agent.activeReleaseId());
        return R.ok(converter.sessionVO(conversations.open(id,caller.userId(),java.util.UUID.randomUUID().toString(),
                release,request.getTitle())));
    }
    @Operation(summary = "查询会话消息")
    @GetMapping("/agents/{id}/sessions/{sessionId}/messages")
    @RequirePermission(dynamic = true)
    public R<List<AgentMessageVO>> messages(@PathVariable long id,@PathVariable String sessionId,
            @RequestParam(defaultValue="9223372036854775807") long beforeId) {
        Caller caller=admin();
        return R.ok(conversations.messages(id,caller.userId(),sessionId,beforeId).stream()
                .map(row->converter.convert(row,AgentMessageVO.class)).toList());
    }
}
