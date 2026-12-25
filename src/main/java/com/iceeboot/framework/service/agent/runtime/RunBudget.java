package com.iceeboot.framework.service.agent.runtime;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.enums.agent.ToolKind;
import com.iceeboot.framework.model.agent.AgentRunLimits;
import com.iceeboot.framework.model.agent.PublishedAgent;
import com.iceeboot.framework.service.agent.IAgentPersistenceService;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.message.*;
import io.agentscope.core.model.ChatUsage;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** 一次根任务共用一组限制，模型、工具和脚本均在实际发出前检查。
 * @author CodeIcee
 */
public final class RunBudget {
    private static final Set<String> SANDBOX_TOOLS = Set.of("execute", "read_file", "write_file", "edit_file",
            "list_files", "glob_files", "grep_files", "deliver_artifact", "view_image");
    private final AtomicInteger modelsLeft;
    private final AgentRunLimits limits;
    private final Long rootAgentId;
    private final String userId;
    private final IAgentPersistenceService store;
    private final Map<String, Integer> byTool = new HashMap<>();
    private final ToolRepetitionGuard repetitions = new ToolRepetitionGuard();
    private long inputs;
    private long outputs;
    private BigDecimal cost = BigDecimal.ZERO;
    private boolean unknownUsage;
    private int calls;
    private long sandboxNanos;
    private long sandboxStart;
    private int sandboxBatches;

    /** 仅保存累计量、脱敏调用指纹和待发送提醒，不保存调用参数和工具返回值。
     * @author CodeIcee
     */
    public record State(int modelsLeft, long inputs, long outputs, BigDecimal cost, boolean unknownUsage,
            int calls, Map<String, Integer> byTool, long sandboxNanos,
            Map<String, Repeat> repeats, Set<String> warnings) {}

    /** 最近窗口内同一操作连续产生相同结果的次数。
     * @author CodeIcee
     */
    public record Repeat(String resultHash, int count, int lastCall) {}

    /** 沿用平台硬上限，单个发布版本只能收紧。 */
    RunBudget(PublishedAgent root, String userId, IAgentPersistenceService store, AtomicInteger modelsLeft) {
        this.limits = root.agent().runLimits();
        this.rootAgentId = root.agent().id();
        this.userId = userId;
        this.store = store;
        this.modelsLeft = modelsLeft;
        if (limits != null && enabled(limits.maxModelRequests())) {
            modelsLeft.updateAndGet(left -> Math.min(left, limits.maxModelRequests()));
        }
    }

    /** 在人工等待前生成不可变快照。 */
    synchronized State state() {
        return new State(modelsLeft.get(), inputs, outputs, cost, unknownUsage, calls, Map.copyOf(byTool),
                elapsedSandboxNanos(), Map.copyOf(repetitions.history), Set.copyOf(repetitions.warnings));
    }

    /** 恢复已耗额度，平台若调低限制仍以当前更小的额度为准。 */
    synchronized void restore(State state) {
        if (state == null) return;
        modelsLeft.updateAndGet(left -> Math.min(left, state.modelsLeft()));
        inputs = state.inputs();
        outputs = state.outputs();
        cost = state.cost();
        unknownUsage = state.unknownUsage();
        calls = state.calls();
        byTool.clear();
        byTool.putAll(state.byTool());
        sandboxNanos = state.sandboxNanos();
        repetitions.history.clear();
        repetitions.history.putAll(state.repeats());
        repetitions.warnings.clear();
        repetitions.warnings.addAll(state.warnings());
    }

    /** 未配置或零值关闭该项限制。 */
    private static boolean enabled(Integer limit) {
        return limit != null && limit > 0;
    }

    /** 账本以真实请求为单位，主模型、摘要模型和首次失败后的备用请求分别计数。 */
    synchronized void beforeModel() {
        checkUsage();
        if (modelsLeft.get() <= 0) throw new IceeBootException(429, ResponseMessage.Agent.EXECUTION_MODEL_BUDGET_EXCEEDED);
        modelsLeft.decrementAndGet();
    }

    /** 只消费模型最后一次有效用量；首包前失败未产生响应，不应妨碍备用连接。 */
    synchronized void record(ChatUsage usage, BigDecimal amount, boolean received) {
        if (usage != null) {
            inputs += usage.getInputTokens();
            outputs += usage.getOutputTokens();
        }
        if (amount != null) cost = cost.add(amount);
        if (!received || limits == null) return;
        if (limits.needsUsage() && usage == null) unknownUsage = true;
        if (limits.limitsCost() && amount == null) unknownUsage = true;
    }

    /** 对已确认用量执行停止策略，上一轮回复可以交付，不能继续执行工具或请求模型。 */
    private void checkUsage() {
        if (limits == null) return;
        if (unknownUsage) throw new IceeBootException(429, ResponseMessage.Agent.LIMIT_USAGE_UNKNOWN);
        if ((enabled(limits.maxInputTokens()) && inputs >= limits.maxInputTokens())
                || (enabled(limits.maxOutputTokens()) && outputs >= limits.maxOutputTokens())
                || (enabled(limits.maxTotalTokens()) && inputs + outputs >= limits.maxTotalTokens())) {
            throw new IceeBootException(429, ResponseMessage.Agent.LIMIT_TOKENS);
        }
        if (limits.maxCost() != null && limits.maxCost().signum() > 0 && cost.compareTo(limits.maxCost()) >= 0) {
            throw new IceeBootException(429, ResponseMessage.Agent.LIMIT_COST);
        }
        if (limits.maxDailyCost() != null && limits.maxDailyCost().signum() > 0
                && store.dailyCost(rootAgentId, userId).compareTo(limits.maxDailyCost()) >= 0) {
            throw new IceeBootException(429, ResponseMessage.Agent.LIMIT_DAILY_COST);
        }
    }

    /** 先检查整批，再统一计入次数，防止并行工具或子任务分别穿透限额。 */
    synchronized void beforeTools(String agent, List<ToolUseBlock> batch, Map<String, ToolRepetitionGuard.Attempt> pending) {
        if (limits == null) return;
        checkUsage();
        if (enabled(limits.maxToolCalls()) && calls + batch.size() > limits.maxToolCalls()) {
            throw new IceeBootException(429, ResponseMessage.Agent.LIMIT_TOOLS);
        }
        Map<String, Integer> increments = new HashMap<>();
        for (ToolUseBlock tool : batch) {
            int total = byTool.getOrDefault(tool.getName(), 0) + increments.merge(tool.getName(), 1, Integer::sum);
            if (enabled(limits.maxCallsPerTool()) && total > limits.maxCallsPerTool()) {
                throw new IceeBootException(429, ResponseMessage.Agent.LIMIT_TOOLS);
            }
        }
        if (enabled(limits.repeatStop()) || enabled(limits.repeatWarn())) {
            repetitions.prepare(agent, batch, calls, limits.repeatStop(), pending);
        }
        calls += batch.size();
        increments.forEach((name, count) -> byTool.merge(name, count, Integer::sum));
    }

    /** 仅将模型确实执行过的工具结果计入无进展检测。 */
    synchronized boolean complete(String agent, ToolRepetitionGuard.Attempt attempt, String state) {
        return repetitions.complete(agent, attempt, state, limits.repeatWarn(), calls);
    }

    /** 提醒只进入当前智能体下一次推理，不写入历史、不打断工具调用配对。 */
    synchronized List<Msg> withWarning(String agent, List<Msg> messages, boolean compaction) {
        if (compaction || !repetitions.warnings.remove(agent)) return messages;
        var copy = new ArrayList<>(messages);
        copy.add(new UserMessage("相同工具和参数多次返回相同结果，没有取得进展。请改变方法或说明阻碍，避免重复执行。"));
        return copy;
    }

    /** 只限制包含沙箱操作的批次，不把普通对话和等待人工的时间算成脚本时间。 */
    Flux<AgentEvent> enforceSandbox(PublishedAgent agent, List<ToolUseBlock> batch, Flux<AgentEvent> events) {
        if (limits == null || !enabled(limits.maxSandboxSeconds()) || !agent.agent().sandboxEnabled()) return events;
        Set<String> names = new HashSet<>(SANDBOX_TOOLS);
        for (var capability : agent.capabilities()) {
            if (capability.tool() != null && capability.tool().kind() == ToolKind.SCRIPT) names.add(capability.code());
        }
        if (batch.stream().noneMatch(tool -> names.contains(tool.getName()))) return events;
        return Flux.using(this::startSandbox, remaining -> {
            long deadline = System.nanoTime() + remaining.toNanos();
            return events.timeout(Mono.delay(remaining), event ->
                    Mono.delay(Duration.ofNanos(Math.max(0, deadline - System.nanoTime()))),
                    Flux.error(new IceeBootException(429, ResponseMessage.Agent.LIMIT_SANDBOX)));
        }, ignored -> finishSandbox());
    }

    /** 同时运行的沙箱工具按墙钟时间合并，不能借由连续输出重置计时。 */
    private synchronized Duration startSandbox() {
        long remain = Duration.ofSeconds(limits.maxSandboxSeconds()).toNanos() - elapsedSandboxNanos();
        if (remain <= 0) throw new IceeBootException(429, ResponseMessage.Agent.LIMIT_SANDBOX);
        if (sandboxBatches++ == 0) sandboxStart = System.nanoTime();
        return Duration.ofNanos(remain);
    }

    /** 取消、失败和完成均保留已消耗时长。 */
    private synchronized void finishSandbox() {
        if (--sandboxBatches == 0) sandboxNanos += System.nanoTime() - sandboxStart;
    }

    /** 获取本次任务在沙箱工具上的累计时长。 */
    private long elapsedSandboxNanos() {
        if (sandboxBatches == 0) return sandboxNanos;
        return sandboxNanos + System.nanoTime() - sandboxStart;
    }
}
