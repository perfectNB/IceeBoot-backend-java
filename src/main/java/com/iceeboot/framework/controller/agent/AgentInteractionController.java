package com.iceeboot.framework.controller.agent;

import com.iceeboot.common.annotation.RequirePermission;
import com.iceeboot.common.core.domain.R;
import com.iceeboot.framework.dto.create.agent.AgentInteractionReplyDTO;
import com.iceeboot.framework.service.agent.IAgentInteractionService;
import com.iceeboot.framework.service.agent.security.AgentJobAccess;
import com.iceeboot.framework.vo.agent.AgentInteractionVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** 控制台人工协作入口，任务归属始终取自当前登录人。
 * @author CodeIcee
 */
@RestController
@RequiredArgsConstructor
@Tag(name = "智能体人工协作")
@RequestMapping("/v1/agents/{code}/runs/{runId}/interactions")
public class AgentInteractionController {
    private final IAgentInteractionService interactions;
    private final AgentJobAccess access;

    /** 刷新和断线重连时恢复待办。 */
    @Operation(summary = "查询人工待办")
    @GetMapping
    @RequirePermission(dynamic = true)
    public R<List<AgentInteractionVO>> list(@PathVariable String code, @PathVariable String runId) {
        return R.ok(interactions.list(code, runId, access.admin()));
    }

    /** 一次答复仅处理一个待办。 */
    @Operation(summary = "答复人工待办")
    @PostMapping("/{id}/reply")
    @RequirePermission(dynamic = true)
    public R<Boolean> reply(@PathVariable String code, @PathVariable String runId, @PathVariable String id,
            @Valid @RequestBody AgentInteractionReplyDTO reply) {
        interactions.reply(code, runId, id, access.admin(), reply.answer(), reply.approved());
        return R.ok(true);
    }
}
