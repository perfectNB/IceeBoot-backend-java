package com.iceeboot.framework.model.agent;

import com.iceeboot.framework.enums.agent.*;

import java.math.BigDecimal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

/** 智能体运行时ModelConfig，仅供服务内部与发布快照使用。 */
public record ModelConfig(
        Long id,
        @NotBlank @Size(max = 120) String name,
        @NotNull Provider provider,
        @NotNull Protocol protocol,
        @NotBlank @Size(max = 1000) String baseUrl,
        String apiKey,
        @NotBlank @Size(max = 200) String model,
        @Min(1024) Integer contextWindow,
        boolean enabled,
        @Valid Generation generation,
        BigDecimal inputPricePerMillion,
        BigDecimal outputPricePerMillion,
        boolean visionEnabled) {
    /** 兼容旧版连接与没有视觉声明的发布快照。 */
    public ModelConfig(Long id, String name, Provider provider, Protocol protocol, String baseUrl,
                       String apiKey, String model, Integer contextWindow, boolean enabled, Generation generation,
                       BigDecimal inputPricePerMillion, BigDecimal outputPricePerMillion) {
        this(id, name, provider, protocol, baseUrl, apiKey, model, contextWindow, enabled, generation,
                inputPricePerMillion, outputPricePerMillion, false);
    }

    public ModelConfig(Long id, String name, Provider provider, Protocol protocol, String baseUrl,
                       String apiKey, String model, Integer contextWindow, boolean enabled, Generation generation) {
        this(id, name, provider, protocol, baseUrl, apiKey, model, contextWindow, enabled, generation, null, null);
    }
}
