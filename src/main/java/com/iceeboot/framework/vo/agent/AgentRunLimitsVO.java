package com.iceeboot.framework.vo.agent;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;

/** 由根智能体发布版本指定，空值和零保持原有行为。
 * @author CodeIcee
 */
public record AgentRunLimitsVO(
        @Schema(description = "模型请求次数")
        Integer maxModelRequests,
        @Schema(description = "工具调用总次数")
        Integer maxToolCalls,
        @Schema(description = "同名工具调用次数")
        Integer maxCallsPerTool,
        @Schema(description = "工具参数和返回重复提醒阈值")
        Integer repeatWarn,
        @Schema(description = "工具参数和返回重复停止阈值")
        Integer repeatStop,
        @Schema(description = "累计输入 Token")
        Integer maxInputTokens,
        @Schema(description = "累计输出 Token")
        Integer maxOutputTokens,
        @Schema(description = "累计 Token")
        Integer maxTotalTokens,
        @Schema(description = "本次费用上限（元）")
        BigDecimal maxCost,
        @Schema(description = "单用户本智能体每日费用上限（元，UTC）")
        BigDecimal maxDailyCost,
        @Schema(description = "沙箱工具累计执行上限（秒）")
        Integer maxSandboxSeconds,
        @Schema(description = "必须交付的文件扩展名")
        java.util.List<String> requiredFiles,
        @Schema(description = "必须完成计划") Boolean requirePlan,
        @Schema(description = "必须有可核实的本地知识库引用") Boolean requireCitation,
        @Schema(description = "自检要求，填写后对最终文本进行一次无工具复核")
        String reviewCriteria) {}
