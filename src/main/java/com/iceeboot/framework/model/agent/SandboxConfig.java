package com.iceeboot.framework.model.agent;

import com.iceeboot.framework.enums.agent.*;

import jakarta.validation.constraints.*;

/** 智能体运行时SandboxConfig，仅供服务内部与发布快照使用。 */
public record SandboxConfig(String templateId, @Min(60) @Max(3600) Integer timeoutSeconds,
        @Min(0) @Max(600) int idleSeconds, boolean lazyStart) {
    /** 历史发布版沿用立即启动、按轮释放。 */
    public SandboxConfig(String templateId, Integer timeoutSeconds) {
        this(templateId, timeoutSeconds, 0, false);
    }
}
