package com.iceeboot.framework.dto.create.agent;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;

/** 单独发布已绑定技能，通过正式版本号检测并发更改。
 * @author CodeIcee
 */
@Schema(description = "单独发布已绑定技能")
public record AgentPublishSkillDTO(@NotBlank @Size(max = 36) String expectedReleaseId, @Positive long skillId, @Positive int version) {}
