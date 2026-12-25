package com.iceeboot.framework.service.agent.runtime;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.enums.agent.AgentProgressType;
import com.iceeboot.framework.enums.agent.ToolKind;
import com.iceeboot.framework.model.agent.Caller;
import com.iceeboot.framework.model.agent.PublishedAgent;
import com.iceeboot.framework.service.agent.IAgentInteractionService;
import com.iceeboot.framework.service.agent.support.AgentProgressPreview;
import com.iceeboot.framework.vo.agent.AgentInteractionVO;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.tool.ToolBase;
import io.agentscope.core.tool.ToolCallParam;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.time.Duration;
import java.util.*;

/** 每个 Harness 独立装配提问工具与执行前的确认规则，答复不能增加任何可用工具。
 * @author CodeIcee
 */
final class HumanInteractionGate extends ToolBase {
    private final IAgentInteractionService interactions;
    private final Caller caller;
    private final RunRecorder recorder;
    private final String agentCode;
    private final Set<String> protectedNames = new HashSet<>();
    private final long deadline;

    /** 只保护发布快照实际绑定的工具。脚本通过底层 execute 执行，也受命令确认约束。 */
    HumanInteractionGate(IAgentInteractionService interactions, PublishedAgent agent, Caller caller,
            RunRecorder recorder, long deadline, Set<String> available) {
        super(ToolBase.builder().name("ask_human")
                .description("需要用户本人作出选择或提供缺失信息时提问，等待真实答复。不可索取密码和密钥，不能替代工具执行授权。")
                .inputSchema(Map.of("type", "object", "properties", Map.of(
                        "question", Map.of("type", "string", "minLength", 1, "maxLength", 1000),
                        "options", Map.of("type", "array", "maxItems", 8, "items",
                                Map.of("type", "string", "minLength", 1, "maxLength", 120))),
                        "required", List.of("question"), "additionalProperties", false))
                .concurrencySafe(false));
        this.interactions = interactions;
        this.caller = caller;
        this.recorder = recorder;
        this.deadline = deadline;
        this.agentCode = agent.agent().code();
        protectedNames.addAll(agent.agent().confirmTools());
        if (protectedNames.contains("*")) {
            protectedNames.addAll(available);
            if (agent.agent().sandboxEnabled()) {
                protectedNames.addAll(List.of("execute", "read_file", "write_file", "edit_file",
                        "list_files", "glob_files", "grep_files", "deliver_artifact"));
            }
        }
        if (protectedNames.contains("execute")) {
            for (var capability : agent.capabilities()) {
                if (capability.tool() != null && capability.tool().kind() == ToolKind.SCRIPT) {
                    protectedNames.add(capability.code());
                }
            }
        }
    }

    /** 整批工具全部通过后才交回 SDK 调度，任意拒绝或等待失败都不会执行这一批。 */
    Mono<Void> confirm(List<ToolUseBlock> calls) {
        return Flux.fromIterable(calls)
                .filter(call -> protectedNames.contains(call.getName()))
                .concatMap(call -> await("CONFIRM", "是否允许本次调用 " + call.getName() + "？",
                        List.of(), call.getName(), AgentProgressPreview.input(call.getInput())))
                .then();
    }

    /** 由 SDK 把回答作为原工具调用的结果返回给同一轮模型。 */
    @Override
    public Mono<ToolResultBlock> callAsync(ToolCallParam param) {
        return Mono.defer(() -> {
            SchemaSupport.validate(getParameters(), param.getInput());
            String question = ((String) param.getInput().get("question")).strip();
            if (question.isEmpty()) throw new IceeBootException(ResponseMessage.Agent.HUMAN_INVALID);
            List<String> options = new ArrayList<>();
            if (param.getInput().get("options") instanceof List<?> values) {
                for (Object value : values) {
                    if (value.toString().isBlank()) throw new IceeBootException(ResponseMessage.Agent.HUMAN_INVALID);
                    options.add(AgentProgressPreview.text(value.toString().strip()));
                }
            }
            return await("QUESTION", AgentProgressPreview.text(question), options, "ask_human", "")
                    .map(answer -> recorder.recallResults.rememberAnswer(param.getToolUseBlock(), answer));
        });
    }

    /** 仅持有本轮的响应式订阅，等待期间不持有事务，跨节点答复从数据库领取。 */
    private Mono<String> await(String kind, String question, List<String> options, String toolName, String preview) {
        if (interactions == null || deadline == 0) {
            return Mono.error(new IceeBootException(409, ResponseMessage.Agent.HUMAN_REQUIRED));
        }
        String id = UUID.randomUUID().toString();
        var item = new AgentInteractionVO(id, recorder.rootId, agentCode, kind, "PENDING",
                question, options, toolName, preview, deadline);
        return Mono.usingWhen(
                Mono.fromCallable(() -> {
                    interactions.open(item, recorder.id, caller);
                    return id;
                }).subscribeOn(Schedulers.boundedElastic()),
                key -> {
                    recorder.progress(AgentProgressType.PHASE, "等待用户答复", question, key, toolName, "WAITING_HUMAN");
                    return Mono.fromCallable(() -> interactions.consume(key, recorder.id, caller))
                            .subscribeOn(Schedulers.boundedElastic())
                            .repeatWhenEmpty(repeats -> repeats.delayElements(Duration.ofMillis(500)))
                            .doOnNext(answer -> recorder.progress(AgentProgressType.PHASE, "已收到用户答复",
                                    "", key, toolName, "SUCCEEDED"));
                },
                key -> Mono.fromRunnable(() -> interactions.close(key)).subscribeOn(Schedulers.boundedElastic()));
    }
}
