package com.iceeboot.framework.model.agent;

import java.math.BigDecimal;

public record BillingSource(Long connectionId, String provider, Long cacheWriteTokens, Rates publishedRates) {
    public BillingSource(Long connectionId, String provider, Long cacheWriteTokens) {
        this(connectionId, provider, cacheWriteTokens, null);
    }

    public static BillingSource of(ModelConfig model, Long written) {
        return new BillingSource(model.id(), model.provider().name(), written,
                new Rates(model.id(), model.inputPricePerMillion(), model.outputPricePerMillion()));
    }

    /** CNY per million tokens. Null prices preserve legacy unpriced or cache-aware tariffs. */
    public record Rates(Long connectionId, BigDecimal input, BigDecimal output) {
        public BigDecimal estimate(long inputTokens, long outputTokens) {
            if (input == null || output == null) return null;
            return input.multiply(BigDecimal.valueOf(inputTokens))
                    .add(output.multiply(BigDecimal.valueOf(outputTokens))).movePointLeft(6);
        }
    }
}
