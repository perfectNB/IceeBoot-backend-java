package com.iceeboot.framework.model.agent;

import com.iceeboot.framework.enums.agent.*;

import jakarta.validation.constraints.*;

/** 智能体运行时SandboxConfig，仅供服务内部与发布快照使用。 */
public record SandboxConfig(String templateId, @Min(60) @Max(3600) Integer timeoutSeconds,
        @Min(0) @Max(600) int idleSeconds, boolean lazyStart,
        @Min(0) @Max(86400) int maxLifetimeSeconds, String provider) {
    public static final String DEFAULT_PROVIDER = "aliyun-e2b";

    public SandboxConfig {
        if (provider == null) provider = DEFAULT_PROVIDER;
    }

    public SandboxConfig(String templateId, Integer timeoutSeconds, int idleSeconds, boolean lazyStart, int maxLifetimeSeconds) {
        this(templateId, timeoutSeconds, idleSeconds, lazyStart, maxLifetimeSeconds, DEFAULT_PROVIDER);
    }

    /** 历史模板没有最大寿命配置，保持不续期。 */
    public SandboxConfig(String templateId, Integer timeoutSeconds, int idleSeconds, boolean lazyStart) {
        this(templateId, timeoutSeconds, idleSeconds, lazyStart, 0);
    }

    /** 历史发布版沿用立即启动、按轮释放。 */
    public SandboxConfig(String templateId, Integer timeoutSeconds) {
        this(templateId, timeoutSeconds, 0, false);
    }
}
