package com.iceeboot.framework.dto.update.agent;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/** 兼容无请求体的旧客户端。新版控制台同时核对草稿和正式版本。 */
public record AgentPublishDTO(@Positive long draftRevision, @NotNull String activeReleaseId) {}
