package com.iceeboot.framework.service.agent.runtime;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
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
import reactor.core.publisher.Mono;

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
    private final long timeoutMillis;
    private final boolean asking;

    /** 只保护发布快照实际绑定的工具。脚本通过底层 execute 执行，也受命令确认约束。 */
    HumanInteractionGate(IAgentInteractionService interactions, PublishedAgent agent, Caller caller,
            RunRecorder recorder, long timeoutMillis, Set<String> available) {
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
        this.timeoutMillis = timeoutMillis;
        this.asking = agent.agent().askHumanEnabled();
        this.agentCode = agent.agent().code();
        protectedNames.addAll(agent.agent().confirmTools());
        protectedNames.addAll(recorder.plan.confirmAgain);
        if (protectedNames.contains("*")) {
            protectedNames.addAll(available);
            if (agent.agent().sandboxEnabled()) {
                protectedNames.addAll(List.of("execute", "read_file", "write_file", "edit_file",
                        "list_files", "glob_files", "grep_files", "deliver_artifact", "view_image"));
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

    private final Map<String, String> answers = new java.util.concurrent.ConcurrentHashMap<>();

    /** 由服务端绑定运行、工具及原始参数，模型不能自行选择授权记录。 */
    private String key(ToolUseBlock call) {
        var digest = org.apache.commons.codec.digest.DigestUtils.sha256Hex(
                io.agentscope.core.util.JsonUtils.getJsonCodec().toJson(call.getInput()));
        return recorder.id + "/" + call.getId() + "/" + call.getName() + "/" + digest;
    }

    /** 先登记未获授权的调用，全部具备答复后才允许整批进入 SDK 调度。 */
    boolean pause(List<ToolUseBlock> calls) {
        RunContinuation continuation = recorder.continuation();
        List<ToolUseBlock> gated = new ArrayList<>();
        for (var call : calls) {
            boolean question = "ask_human".equals(call.getName()) && asking;
            if (!question && !protectedNames.contains(call.getName())) continue;
            if (recorder.resumingChild(call)) continue;
            if (interactions == null || continuation == null || timeoutMillis == 0) {
                throw new IceeBootException(409, ResponseMessage.Agent.HUMAN_REQUIRED);
            }
            gated.add(call);
            String key = key(call);
            if (continuation.tickets.containsKey(key)) continue;
            String id = UUID.randomUUID().toString();
            AgentInteractionVO item;
            if (question) item = question(call, id);
            else item = new AgentInteractionVO(id, recorder.rootId, agentCode, "CONFIRM", "PENDING",
                    "是否允许本次调用 " + call.getName() + "？", List.of(), call.getName(),
                    AgentProgressPreview.input(call.getInput()), System.currentTimeMillis() + timeoutMillis);
            continuation.tickets.put(key, id);
            continuation.pending.add(new RunContinuation.Wait(recorder.id, item));
            return true;
        }
        for (var call : gated) {
            String id = continuation.tickets.remove(key(call));
            String decision = interactions.consume(id, recorder.id, caller);
            if (decision == null) throw new IceeBootException(ResponseMessage.Agent.HUMAN_CLOSED);
            if ("ask_human".equals(call.getName()) && asking) answers.put(call.getId(), decision);
        }
        return false;
    }

    /** 校验模型给出的问题和候选项，仅展示脱敏文本。 */
    private AgentInteractionVO question(ToolUseBlock call, String id) {
        SchemaSupport.validate(getParameters(), call.getInput());
        String question = ((String) call.getInput().get("question")).strip();
        if (question.isEmpty()) throw new IceeBootException(ResponseMessage.Agent.HUMAN_INVALID);
        List<String> options = new ArrayList<>();
        if (call.getInput().get("options") instanceof List<?> values) {
            for (Object value : values) {
                if (value.toString().isBlank()) throw new IceeBootException(ResponseMessage.Agent.HUMAN_INVALID);
                options.add(AgentProgressPreview.text(value.toString().strip()));
            }
        }
        return new AgentInteractionVO(id, recorder.rootId, agentCode, "QUESTION", "PENDING",
                AgentProgressPreview.text(question), options, "ask_human", "", System.currentTimeMillis() + timeoutMillis);
    }

    /** SDK 继续原工具时返回关联答复，不再发起网络或数据库轮询。 */
    @Override
    public Mono<ToolResultBlock> callAsync(ToolCallParam param) {
        return Mono.fromCallable(() -> {
            var call = param.getToolUseBlock();
            String answer = answers.remove(call.getId());
            if (answer == null) throw new IceeBootException(ResponseMessage.Agent.HUMAN_CLOSED);
            return recorder.recallResults.rememberAnswer(call, answer);
        });
    }
}
