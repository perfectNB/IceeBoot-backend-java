package com.iceeboot.framework.vo.agent;

import com.iceeboot.framework.enums.agent.*;

import io.swagger.v3.oas.annotations.media.Schema;

import jakarta.validation.constraints.*;

import lombok.Data;

import java.util.List;
import java.util.Map;

/** MCP 服务响应视图。 */
@Data
@lombok.EqualsAndHashCode(callSuper = true)
@Schema(description = "MCP 服务响应视图")
public class AgentMcpVO extends AgentResourceVO {
    @Schema(description = "服务地址")
    private String url;

    @Schema(description = "请求头，响应中的敏感值已脱敏")
    private Map<String, String> headers;

    @Schema(description = "MCP 工具白名单")
    private List<String> allowedTools;

    @Schema(description = "已勾选工具名与参数结构指纹")
    private Map<String, String> toolSignatures;
}
