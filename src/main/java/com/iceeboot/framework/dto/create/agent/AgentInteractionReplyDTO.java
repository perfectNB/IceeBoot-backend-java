package com.iceeboot.framework.dto.create.agent;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

/** 只接收用户决定，不允许客户端更改工具与参数。
 * @author CodeIcee
 */
public record AgentInteractionReplyDTO(
        @Schema(description = "用户的补充回答") @Size(max = 2000) String answer,
        @Schema(description = "是否允许本次工具调用") Boolean approved) {}
