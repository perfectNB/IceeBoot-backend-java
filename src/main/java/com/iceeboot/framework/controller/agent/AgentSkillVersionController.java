package com.iceeboot.framework.controller.agent;

import com.iceeboot.common.annotation.RequirePermission;
import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.core.domain.R;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.common.utils.TokenUtils;
import com.iceeboot.framework.dto.create.agent.AgentPublishModelDTO;
import com.iceeboot.framework.dto.create.agent.AgentPublishSkillDTO;
import com.iceeboot.framework.service.agent.IAgentSkillVersionService;
import com.iceeboot.framework.service.system.ISysUserService;
import com.iceeboot.framework.vo.agent.*;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** 技能归档、引用检查与单项发布。
 * @author CodeIcee
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/agent-console")
public class AgentSkillVersionController {
    private final IAgentSkillVersionService versions;
    private final ISysUserService users;

    /** 动态权限之外，仅允许超级管理员访问技能快照。 */
    private String admin() {
        Long userId = TokenUtils.getCurrentUserId();
        if (userId == null || !users.getUserRoles(userId).contains("superAdmin")) {
            throw new IceeBootException(403, ResponseMessage.Agent.SUPER_ADMIN_REQUIRED);
        }
        return userId.toString();
    }

    /** 获取技能版本与实际受影响的智能体。 */
    @GetMapping("/skills/{id}/versions")
    @RequirePermission(dynamic = true)
    @Operation(summary = "查看技能版本和引用")
    public R<AgentSkillHistoryVO> history(@PathVariable long id) {
        admin();
        return R.ok(versions.history(id));
    }

    /** 比较正文、工具和资源。 */
    @GetMapping("/skills/{id}/versions/diff")
    @RequirePermission(dynamic = true)
    @Operation(summary = "比较技能版本")
    public R<AgentSkillDiffVO> diff(@PathVariable long id, @RequestParam int from, @RequestParam int to) {
        admin();
        return R.ok(versions.diff(id, from, to));
    }

    /** 只恢复技能库，不触发线上发布。 */
    @PostMapping("/skills/{id}/versions/{version}/rollback")
    @RequirePermission(dynamic = true)
    @Operation(summary = "恢复技能版本")
    public R<AgentSkillVO> rollback(@PathVariable long id, @PathVariable int version, @RequestParam int expectedVersion) {
        admin();
        return R.ok(versions.restore(id, version, expectedVersion));
    }

    /** 预览来源差异，不自动更新。 */
    @PostMapping("/skills/{id}/github/check")
    @RequirePermission(dynamic = true)
    @Operation(summary = "检查技能来源更新")
    public R<AgentSkillDiffVO> github(@PathVariable long id) {
        admin();
        return R.ok(versions.upstream(id));
    }

    /** 发布已直接挂载技能的指定版本。 */
    @PostMapping("/agents/{id}/releases/skill")
    @RequirePermission(dynamic = true)
    @Operation(summary = "发布单项技能")
    public R<AgentReleaseVO> skill(@PathVariable long id, @Valid @RequestBody AgentPublishSkillDTO input) {
        return R.ok(versions.publishSkill(id, input.expectedReleaseId(), input.skillId(), input.version(), admin()));
    }

    /** 保留正式提示词及其他已发布能力。 */
    @PostMapping("/agents/{id}/releases/model")
    @RequirePermission(dynamic = true)
    @Operation(summary = "单独切换模型")
    public R<AgentReleaseVO> model(@PathVariable long id, @Valid @RequestBody AgentPublishModelDTO input) {
        return R.ok(versions.switchModel(id, input.expectedReleaseId(), input.modelId(), admin()));
    }
}
