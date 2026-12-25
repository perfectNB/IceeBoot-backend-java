package com.iceeboot.framework.dto.create.agent;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;

/** 单独切换主模型，通过正式版本号检测并发更改。
 * @author CodeIcee
 */
@Schema(description = "单独切换主模型")
public record AgentPublishModelDTO(@NotBlank @Size(max = 36) String expectedReleaseId, @Positive long modelId) {}
