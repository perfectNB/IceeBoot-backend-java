package com.iceeboot.framework.controller.agent;

import com.iceeboot.common.annotation.RequirePermission;
import com.iceeboot.common.core.domain.R;
import com.iceeboot.framework.service.agent.IAgentSandboxPoolService;
import com.iceeboot.framework.service.agent.security.AgentJobAccess;
import com.iceeboot.framework.vo.agent.AgentSandboxInstanceVO;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.List;

/** 沙箱运维入口。
 * @author CodeIcee
 */
@RequiredArgsConstructor
@RestController
@RequestMapping("/v1/agent-console")
public class AgentSandboxInstanceController {
    private final IAgentSandboxPoolService sandboxPool;
    private final AgentJobAccess access;

    /** 只返回运行信息，不包含云端标识与凭据。 */
    @Operation(summary = "查看沙箱实例")
    @GetMapping("/sandbox-instances")
    @RequirePermission(dynamic = true)
    public R<List<AgentSandboxInstanceVO>> sandboxInstances() {
        access.admin();
        return R.ok(sandboxPool.instances());
    }

    /** 由服务原子判断空闲状态后回收。 */
    @Operation(summary = "释放空闲沙箱")
    @PostMapping("/sandbox-instances/{id}/release")
    @RequirePermission(dynamic = true)
    public R<Boolean> releaseSandbox(@PathVariable String id) {
        access.admin();
        sandboxPool.releaseIdle(id);
        return R.ok(true);
    }
}
