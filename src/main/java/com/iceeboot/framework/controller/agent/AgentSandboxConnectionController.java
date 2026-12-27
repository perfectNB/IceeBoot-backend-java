package com.iceeboot.framework.controller.agent;

import com.iceeboot.common.annotation.RequirePermission;
import com.iceeboot.common.core.domain.R;
import com.iceeboot.framework.dto.create.agent.SandboxConnectionDTO;
import com.iceeboot.framework.service.agent.IAgentSandboxConnectionService;
import com.iceeboot.framework.service.agent.security.AgentJobAccess;
import com.iceeboot.framework.vo.agent.SandboxConnectionVO;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/agent-console/sandbox-connections")
public class AgentSandboxConnectionController {
    private final IAgentSandboxConnectionService service;
    private final AgentJobAccess access;

    @Operation(summary = "查看沙箱连接")
    @GetMapping
    @RequirePermission(dynamic = true)
    public R<List<SandboxConnectionVO>> list() {
        access.admin();
        return R.ok(service.list());
    }

    @Operation(summary = "新增沙箱连接")
    @PostMapping
    @RequirePermission(dynamic = true)
    public R<Boolean> create(@Valid @RequestBody SandboxConnectionDTO request) {
        access.admin();
        service.create(request);
        return R.ok(true);
    }

    @Operation(summary = "更新沙箱连接")
    @PutMapping("/{code}")
    @RequirePermission(dynamic = true)
    public R<Boolean> update(@PathVariable String code, @Valid @RequestBody SandboxConnectionDTO request) {
        access.admin();
        service.update(code, request);
        return R.ok(true);
    }

    @Operation(summary = "测试沙箱连接")
    @PostMapping("/{code}/test")
    @RequirePermission(dynamic = true)
    public R<Boolean> test(@PathVariable String code) {
        access.admin();
        service.test(code);
        return R.ok(true);
    }
}
