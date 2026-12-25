package com.iceeboot.framework.dto.update.agent;

import jakarta.validation.constraints.*;

/** 一个智能体绑定一个业务事件。留空回调地址时仅发布本地 Spring 通知。
 * @author CodeIcee
 */
public record AgentEventUpdateDTO(
        @NotBlank @Pattern(regexp = "[a-z][a-z0-9_.-]{0,79}") String eventName,
        @NotNull Boolean enabled,
        @NotNull @Size(max = 512) String webhookUrl,
        @Size(max = 256) String secret,
        @NotNull @Size(max = 36) String revision,
        @NotNull @Size(max = 3) java.util.List<@NotBlank @Pattern(regexp = "WAITING_HUMAN|ARTIFACT|FINISHED") String> noticeTypes) {}
