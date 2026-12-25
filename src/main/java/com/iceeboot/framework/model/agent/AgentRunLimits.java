package com.iceeboot.framework.model.agent;

import java.math.BigDecimal;

/** 由根智能体发布版本指定，空值和零保持原有行为。
 * @author CodeIcee
 */
public record AgentRunLimits(
        Integer maxModelRequests,
        Integer maxToolCalls,
        Integer maxCallsPerTool,
        Integer repeatWarn,
        Integer repeatStop,
        Integer maxInputTokens,
        Integer maxOutputTokens,
        Integer maxTotalTokens,
        BigDecimal maxCost,
        BigDecimal maxDailyCost,
        Integer maxSandboxSeconds,
        java.util.List<String> requiredFiles,
        Boolean requirePlan,
        Boolean requireCitation,
        String reviewCriteria) {
    /** 只有配置费用预算时才强制校验所有会参与计费的连接单价。 */
    public boolean limitsCost() {
        if (maxCost != null && maxCost.signum() > 0) return true;
        return maxDailyCost != null && maxDailyCost.signum() > 0;
    }

    /** 费用或 Token 上限依赖模型实际返回的用量。 */
    public boolean needsUsage() {
        if (maxInputTokens != null && maxInputTokens > 0) return true;
        if (maxOutputTokens != null && maxOutputTokens > 0) return true;
        if (maxTotalTokens != null && maxTotalTokens > 0) return true;
        return limitsCost();
    }
}
