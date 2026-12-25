package com.iceeboot.framework.service.agent.runtime;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.message.*;
import io.agentscope.core.middleware.*;
import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.context.*;
import io.agentscope.harness.agent.memory.compaction.*;
import io.agentscope.harness.agent.middleware.CompactionMiddleware;
import reactor.core.publisher.Flux;
import java.util.*;
import java.util.function.Function;

/** 沿用蜂巢的本地预算恢复边界，仅在首事件之前允许强制压缩一次。
 * @author CodeIcee
 */
final class ContextRecovery implements MiddlewareBase {
    private final CompactionConfig recovery;
    private HarnessAgent runtime;

    /** 每次执行独立持有压缩策略，摘要仍走计量模型。 */
    ContextRecovery(CompactionConfig config, int keep) {
        recovery = config.withEffective(1, Math.max(1, keep / 2));
    }

    /** 仅绑定本轮 Harness。 */
    void bind(HarnessAgent runtime) {
        this.runtime = runtime;
    }

    /** 不重试工具或整轮执行。 */
    @Override
    public Set<ExtensionPoint> activePoints() {
        return Set.of(ExtensionPoint.ON_MODEL_CALL);
    }

    /** 已有事件或上游通信错误时原样返回，只处理 SDK 本地预算拒绝。 */
    @Override
    public Flux<AgentEvent> onModelCall(Agent agent, RuntimeContext context, ModelCallInput input,
            Function<ModelCallInput, Flux<AgentEvent>> next) {
        return next.apply(input).switchOnFirst((signal, original) -> {
            if (!(signal.getThrowable() instanceof ContextBudgetExceededException)
                    || runtime == null || context == null || context.getAgentState() == null
                    || !(runtime.getDelegate().getModelRequestPreparer() instanceof HarnessContextBuilder current)) {
                return original;
            }
            var hook = new CompactionMiddleware(runtime.getWorkspaceManager(), runtime.getModel(), recovery);
            var builder = new HarnessContextBuilder(current.policy(), hook, null, current.sources(), current.selectionPolicy());
            return builder.prepare(agent, context, input, "recovery", ModelRequestPreparer.Purpose.REASONING)
                    .flatMapMany(prepared -> {
                        var retry = rebuild(input, prepared);
                        if (retry == input) return original;
                        return next.apply(retry);
                    });
        });
    }

    /** 仅在出现新摘要时重建请求，保留原始系统提示与附件，不重复注入合成材料。 */
    static ModelCallInput rebuild(ModelCallInput original, ModelCallInput prepared) {
        List<Msg> messages = new ArrayList<>();
        Set<Msg> existing = Collections.newSetFromMap(new IdentityHashMap<>());
        existing.addAll(original.messages());
        original.messages().stream().filter(ContextRecovery::fixed).forEach(messages::add);
        boolean changed = false;
        for (Msg message : prepared.messages()) {
            if (fixed(message)) continue;
            messages.add(message);
            if (ConversationCompactor.SUMMARY_MSG_NAME.equals(message.getName()) && !existing.contains(message)) {
                changed = true;
            }
        }
        if (!changed) return original;
        return new ModelCallInput(List.copyOf(messages), original.tools(), original.options(), original.model());
    }

    /** 识别由 SDK 管理的固定材料。 */
    private static boolean fixed(Msg message) {
        return message.getRole() == MsgRole.SYSTEM || message.getMetadata() != null
                && Boolean.TRUE.equals(message.getMetadata().get(Msg.METADATA_SYNTHETIC));
    }
}
