package com.iceeboot.framework.dto.create.agent;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;

/** 按会话查询原文或已授权记忆，用户身份由服务端填写。
 * @author CodeIcee
 */
public record AgentRecallDTO(
        @Schema(description = "HISTORY 历史原文，MEMORY 长期记忆")
        @NotNull @Pattern(regexp = "HISTORY|MEMORY") String scope,
        @NotBlank @Size(max = 120) String query,
        @Size(max = 512) String cursor,
        @Schema(description = "展开原文时传入搜索结果中的消息编号")
        @Pattern(regexp = "[1-9][0-9]{0,18}") String messageId) {}
