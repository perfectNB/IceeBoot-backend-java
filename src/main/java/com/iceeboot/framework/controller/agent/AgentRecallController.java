package com.iceeboot.framework.controller.agent;

import com.iceeboot.common.annotation.RequirePermission;
import com.iceeboot.common.core.domain.R;
import com.iceeboot.framework.dto.create.agent.AgentRecallDTO;
import com.iceeboot.framework.service.agent.IAgentRecallService;
import com.iceeboot.framework.service.agent.security.AgentJobAccess;
import com.iceeboot.framework.vo.agent.AgentRecallVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** 与模型工具共用同一检索范围，管理员也只能查询自己的会话。
 * @author CodeIcee
 */
@Tag(name = "智能体会话检索")
@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/agent-console")
public class AgentRecallController {
    private final IAgentRecallService recallService;
    private final AgentJobAccess access;

    /** 查询当前会话生效的历史和记忆，不接受前端指定用户或发布版本。 */
    @Operation(summary = "检索会话原文和记忆")
    @PostMapping("/agents/{id}/sessions/{sessionId}/recall")
    @RequirePermission(dynamic = true)
    public R<AgentRecallVO> recall(@PathVariable long id, @PathVariable String sessionId,
            @RequestBody @Valid AgentRecallDTO request) {
        return R.ok(recallService.search(id, access.admin().userId(), sessionId, request));
    }
}
