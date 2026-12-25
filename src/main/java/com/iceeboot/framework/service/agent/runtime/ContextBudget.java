package com.iceeboot.framework.service.agent.runtime;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.config.agent.AgentProperties;
import com.iceeboot.framework.model.agent.*;
import io.agentscope.core.middleware.ModelCallInput;
import io.agentscope.harness.agent.context.*;

/** 主备模型取更小的可用输入窗口。配置的固定阈值只作为上限。
 * @author CodeIcee
 */
record ContextBudget(int maximum, int trigger, int keep) {
    /** 按上一轮模型用量校正触发点，只提前压缩，不扩大模型窗口。 */
    ContextBudget calibrated(double ratio) {
        if (ratio <= 1) return this;
        int adjusted = Math.max(1, (int) (trigger / ratio));
        return new ContextBudget(maximum, adjusted, Math.max(1, Math.min(keep, adjusted / 3)));
    }

    /** 按模型窗口的八成与真实剩余空间取小值。 */
    static ContextBudget calculate(PublishedAgent agent, AgentProperties.Context policy) {
        Generation generation = agent.agent().generation();
        int maximum = available(agent.model(), generation);
        int window = window(agent.model());
        if (agent.fallbackModel() != null) {
            maximum = Math.min(maximum, available(agent.fallbackModel(), generation));
            window = Math.min(window, window(agent.fallbackModel()));
        }
        int trigger = Math.min(policy.getCompactTriggerTokens(), Math.min(maximum, (int) (window * 0.8)));
        int keep = Math.max(1, Math.min(policy.getKeepRecentTokens(), trigger / 3));
        return new ContextBudget(maximum, trigger, keep);
    }

    /** 与模型工厂共用缺省窗口。 */
    private static int window(ModelConfig model) {
        if (model.contextWindow() == null) return 32768;
        return model.contextWindow();
    }

    /** 预留输出和安全余量，优先使用智能体指定的输出上限。 */
    private static int available(ModelConfig model, Generation generation) {
        int size = window(model);
        int reserve = Math.min(4096, size / 8);
        Generation defaults = model.generation();
        if (generation != null && generation.maxTokens() != null) {
            reserve = Math.max(reserve, generation.maxTokens());
        } else if (defaults != null && defaults.maxTokens() != null) {
            reserve = Math.max(reserve, defaults.maxTokens());
        }
        return Math.max(1, size - reserve - size / 50);
    }

    /** 使用 SDK 原生估算和强制校验。 */
    ContextPolicy policy() {
        var defaults = ContextPolicy.defaults();
        return new ContextPolicy(maximum, 0, 0, defaults.estimator(), defaults.observer());
    }

    /** 切换供应商前对实际消息、记忆、工具和输出参数再次校验。 */
    static void check(ModelConfig model, Generation generation, ModelCallInput input) {
        long limit = available(model, generation);
        int size = window(model);
        if (input.options() != null && input.options().getMaxTokens() != null) {
            limit = Math.min(limit, size - input.options().getMaxTokens() - size / 50);
        }
        if (input.options() != null && input.options().getMaxCompletionTokens() != null) {
            limit = Math.min(limit, size - input.options().getMaxCompletionTokens() - size / 50);
        }
        long estimated = ContextTokenEstimator.approximate().estimate(input).tokens();
        if (estimated > limit) throw new IceeBootException(400, ResponseMessage.Agent.CONTEXT_TOO_LARGE);
    }
}
