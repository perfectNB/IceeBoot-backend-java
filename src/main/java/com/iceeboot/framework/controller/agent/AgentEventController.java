package com.iceeboot.framework.controller.agent;

import com.iceeboot.common.annotation.RequirePermission;
import com.iceeboot.common.core.domain.R;
import com.iceeboot.framework.dto.update.agent.AgentEventUpdateDTO;
import com.iceeboot.framework.service.agent.IAgentBusinessEventService;
import com.iceeboot.framework.service.agent.security.AgentJobAccess;
import com.iceeboot.framework.vo.agent.AgentDeliveryVO;
import com.iceeboot.framework.vo.agent.AgentEventVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** 仅向超级管理员提供配置和投递记录，不对外暴露业务事件触发请求。
 * @author CodeIcee
 */
@RestController
@RequiredArgsConstructor
@Tag(name = "智能体业务事件")
@RequestMapping("/v1/agent-console/agents/{id}/events")
public class AgentEventController {
    private final IAgentBusinessEventService eventService;
    private final AgentJobAccess access;

    /** 读取当前智能体绑定。 */
    @GetMapping
    @RequirePermission(dynamic = true)
    @Operation(summary = "查询智能体事件配置")
    public R<AgentEventVO> settings(@PathVariable long id) {
        access.admin();
        return R.ok(eventService.settings(id));
    }

    /** 地址或密钥变更后禁止向新目标发送旧通知。 */
    @PutMapping
    @RequirePermission(dynamic = true)
    @Operation(summary = "保存智能体事件配置")
    public R<AgentEventVO> save(@PathVariable long id, @Valid @RequestBody AgentEventUpdateDTO request) {
        access.admin();
        return R.ok(eventService.save(id, request));
    }

    /** 投递日志按智能体隔离。 */
    @GetMapping("/deliveries")
    @RequirePermission(dynamic = true)
    @Operation(summary = "查询智能体通知记录")
    public R<List<AgentDeliveryVO>> deliveries(@PathVariable long id, @RequestParam(defaultValue = "0") int offset) {
        access.admin();
        return R.ok(eventService.deliveries(id, offset));
    }

    /** 同一个失败通知只能被重新排队一次。 */
    @PostMapping("/deliveries/{deliveryId}/retry")
    @RequirePermission(dynamic = true)
    @Operation(summary = "重投智能体通知")
    public R<Void> retry(@PathVariable long id, @PathVariable long deliveryId) {
        access.admin();
        eventService.retry(id, deliveryId);
        return R.ok();
    }
}
