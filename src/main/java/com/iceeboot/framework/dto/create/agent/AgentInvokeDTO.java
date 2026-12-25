package com.iceeboot.framework.dto.create.agent;

import com.iceeboot.framework.enums.agent.*;

import io.swagger.v3.oas.annotations.media.Schema;

import jakarta.validation.constraints.*;

import lombok.Data;

/** AgentInvokeDTO请求参数。 */
@Data
@Schema(description = "AgentInvokeDTO")
public class AgentInvokeDTO {
    @Schema(description = "调用输入")
    @NotBlank
    @Size(max = 100000)
    private String input;

    @Schema(description = "会话标识")
    @Size(max = 100)
    private String sessionId;
    @Size(max=5)
    private java.util.List<@NotBlank @Size(max=64) String> attachmentIds;
    @Schema(description = "仅本轮加载的已绑定技能编码")
    @Size(max = 8)
    private java.util.List<@NotBlank @Size(max = 64) String> skillCodes;
    @Schema(description = "继续同一会话最后一次中断计划的执行编号")
    @Size(max = 64)
    private String continuePlanRunId;
}
