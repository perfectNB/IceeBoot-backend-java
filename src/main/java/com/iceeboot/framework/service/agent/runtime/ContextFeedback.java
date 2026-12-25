package com.iceeboot.framework.service.agent.runtime;

import com.iceeboot.framework.model.agent.ModelConfig;
import io.agentscope.core.middleware.ModelCallInput;
import io.agentscope.harness.agent.context.ContextTokenEstimator;
import java.time.Duration;

/** 按实际连接校正本节点的估算偏差，不保存请求正文或凭据。
 * @author CodeIcee
 */
final class ContextFeedback {
    private final RuntimeCache<Key, Sample> samples = new RuntimeCache<>(256, Duration.ofMinutes(30));

    /** 同一连接更换模型或协议后重新采样。
     * @author CodeIcee
     */
    private record Key(Long connection, String model, String protocol) {}

    /** 低估时加快收紧，恢复时逐步放宽，防止单次异常重写所有会话的预算。
     * @author CodeIcee
     */
    private static final class Sample {
        private volatile double ratio = 1;

        /** 将单次误差限制在两倍以内。 */
        synchronized void record(double observed) {
            double weight = 0.1;
            if (observed > ratio) weight = 0.5;
            ratio = Math.max(1, ratio + weight * (Math.min(2, observed) - ratio));
        }
    }

    /** 不对缺少用量、短输入或无效估算做校正。 */
    void record(ModelConfig model, ModelCallInput input, long tokens) {
        if (tokens <= 0) return;
        long estimate = ContextTokenEstimator.approximate().estimate(input).tokens();
        if (estimate < 512) return;
        sample(model).record((double) tokens / estimate);
    }

    /** 未接入的备用模型不影响主模型。 */
    double ratio(ModelConfig model) {
        if (model == null) return 1;
        return sample(model).ratio;
    }

    /** 仅保留标量统计值。 */
    private Sample sample(ModelConfig model) {
        return samples.get(new Key(model.id(), model.model(), String.valueOf(model.protocol())), ignored -> new Sample());
    }
}
