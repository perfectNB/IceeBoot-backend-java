package com.iceeboot.framework.service.agent.runtime;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.framework.dto.create.agent.AgentRecallDTO;
import com.iceeboot.framework.model.agent.*;
import com.iceeboot.framework.service.agent.IAgentRecallService;
import com.iceeboot.framework.service.agent.support.AgentJsonCodec;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.tool.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.util.*;

/** 身份、会话和检索范围都在装配时固定，模型只能提供查询条件。
 * @author CodeIcee
 */
@Component
@RequiredArgsConstructor
public class AgentRecallTools {
    private final IAgentRecallService recallService;
    private final AgentJsonCodec json;

    /** 不给定时任务和委派的子智能体开放根用户的原文与画像。 */
    public void register(Toolkit toolkit, PublishedAgent release, Caller caller, String sessionId, RunRecorder recorder) {
        if (!recorder.id.equals(recorder.rootId) || caller.accessToken() == null || caller.accessToken().isBlank()) return;
        long agentId = release.agent().id();
        if (!toolkit.getToolNames().contains("recall_history") && recallService.hasHistory(agentId, caller.userId(), sessionId)) {
            toolkit.registerAgentTool(new RecallTool(agentId, caller.userId(), sessionId, recorder.recallResults,
                    "HISTORY", "recall_history", "仅当近期消息和摘要不足时，按关键词核对当前会话历史原文。"
                    + "展开命中的完整原文时保留 query 并传 messageId。"));
        }
        if (!toolkit.getToolNames().contains("agent_memory_search") && recallService.canReadMemory(release, caller.userId())) {
            toolkit.registerAgentTool(new RecallTool(agentId, caller.userId(), sessionId, recorder.recallResults,
                    "MEMORY", "agent_memory_search", "按字段名、偏好或事实关键词查询已授权的长期记忆。"
                    + "历史值不能覆盖当前值，优先遵循用户本轮表达。"));
        }
    }

    /** 两类工具共用输入校验与无副作用的查询流程。
     * @author CodeIcee
     */
    private final class RecallTool extends ToolBase {
        private final long agentId;
        private final String userId;
        private final String sessionId;
        private final RecallResults results;
        private final String scope;

        /** 只读工具不能改变查询的用户、会话和智能体。 */
        private RecallTool(long agentId, String userId, String sessionId, RecallResults results,
                String scope, String name, String description) {
            super(ToolBase.builder().name(name).readOnly(true).concurrencySafe(false)
                    .description(description + "可用空格分隔至多八个关键词，均需匹配。"
                            + "翻页保留查询条件并将 nextCursor 作为 cursor 传入。")
                    .inputSchema(schema(scope)));
            this.agentId = agentId;
            this.userId = userId;
            this.sessionId = sessionId;
            this.results = results;
            this.scope = scope;
        }

        /** 在弹性工作线程执行数据库读取，失败时不泄漏查询上下文和第三方异常。 */
        @Override
        public Mono<ToolResultBlock> callAsync(ToolCallParam param) {
            return Mono.fromCallable(() -> {
                var args = param.getInput();
                SchemaSupport.validate(getParameters(), args);
                var request = new AgentRecallDTO(scope, (String) args.get("query"),
                        (String) args.get("cursor"), (String) args.get("messageId"));
                var page = recallService.search(agentId, userId, sessionId, request);
                return results.remember(param.getToolUseBlock(), page.items().size(), json.json(page));
            }).subscribeOn(Schedulers.boundedElastic()).onErrorResume(error -> Mono.just(
                    ToolResultBlock.error(ResponseMessage.Agent.TOOL_EXECUTION_FAILED)
                            .withIdAndName(param.getToolUseBlock().getId(), getName())));
        }
    }

    /** 历史原文可按消息编号展开，记忆仅支持关键词和分页。 */
    private static Map<String, Object> schema(String scope) {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("query", Map.of("type", "string", "minLength", 1, "maxLength", 120));
        properties.put("cursor", Map.of("type", "string", "maxLength", 512));
        if ("HISTORY".equals(scope)) {
            properties.put("messageId", Map.of("type", "string", "pattern", "^[1-9][0-9]{0,18}$"));
        }
        return Map.of("type", "object", "properties", properties, "required", List.of("query"),
                "additionalProperties", false);
    }
}
