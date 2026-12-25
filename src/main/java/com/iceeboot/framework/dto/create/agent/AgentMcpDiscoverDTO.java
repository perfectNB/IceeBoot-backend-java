package com.iceeboot.framework.dto.create.agent;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;
import java.util.Map;

/** 仅测试当前表单中的 MCP 连接，无需先创建资源。
 * @author CodeIcee
 */
public record AgentMcpDiscoverDTO(
        @Schema(description = "原 MCP 资源编号") @Positive Long id,
        @Schema(description = "待测试服务地址") @NotBlank @Size(max = 1000) String url,
        @Schema(description = "旧凭据可在地址与字段相同时保留") @Size(max = 64)
        Map<@NotBlank @Size(max = 128) String, @NotNull @Size(max = 8192) String> headers) {}
