package com.iceeboot.framework.service.agent.impl;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.dto.create.agent.AgentRecallDTO;
import com.iceeboot.framework.mapper.agent.AgentConversationMapper;
import com.iceeboot.framework.model.agent.PublishedAgent;
import com.iceeboot.framework.service.agent.IAgentConversationService;
import com.iceeboot.framework.service.agent.IAgentPersistenceService;
import com.iceeboot.framework.service.agent.IAgentRecallService;
import com.iceeboot.framework.service.agent.memory.MemoryRecallService;
import com.iceeboot.framework.service.agent.security.AgentSecrets;
import com.iceeboot.framework.service.agent.support.AgentJsonCodec;
import com.iceeboot.framework.vo.agent.AgentRecallVO;
import com.iceeboot.framework.vo.agent.AgentRecallVO.Item;

import lombok.RequiredArgsConstructor;
import org.apache.commons.codec.digest.DigestUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/** 服务端固定身份和发布版本。分页只保留位置，每一页重新检查当前授权。
 * @author CodeIcee
 */
@Service
@RequiredArgsConstructor
public class AgentRecallServiceImpl implements IAgentRecallService {
    private static final int PAGE_SIZE = 6;
    private static final int SNIPPET_LENGTH = 600;
    private static final int ORIGINAL_LENGTH = 4000;
    private final IAgentConversationService conversations;
    private final IAgentPersistenceService store;
    private final AgentConversationMapper messages;
    private final MemoryRecallService memory;
    private final AgentSecrets secrets;
    private final AgentJsonCodec json;

    /** 消息倒序分页使用 before，长原文和记忆列表使用 offset。
     * @author CodeIcee
     */
    private record Cursor(String binding, long before, int offset) {}

    /** 只有已提交的历史记录可见。 */
    @Override
    public boolean hasHistory(long agentId, String userId, String sessionId) {
        return messages.completedTurn(agentId, userId, sessionId) != null;
    }

    /** 运行时按本次登录身份检查记忆策略。 */
    @Override
    public boolean canReadMemory(PublishedAgent release, String userId) {
        return memory.available(release, userId);
    }

    /** 授权会话内的搜索、原文展开和记忆读取共享同一套查询边界。 */
    @Override
    @Transactional(readOnly = true)
    public AgentRecallVO search(long agentId, String userId, String sessionId, AgentRecallDTO request) {
        var session = conversations.require(agentId, userId, sessionId);
        String query = request.query();
        if (query == null || query.isBlank() || query.length() > 120) {
            throw new IceeBootException(ResponseMessage.Agent.REQUEST_INVALID);
        }
        List<String> terms = Arrays.stream(query.toLowerCase(Locale.ROOT).split("(?U)\\s+"))
                .filter(term -> !term.isEmpty()).distinct().toList();
        if (terms.isEmpty() || terms.size() > 8) throw new IceeBootException(ResponseMessage.Agent.REQUEST_INVALID);
        String binding = DigestUtils.sha256Hex(json.json(Arrays.asList("agent-recall", userId, agentId,
                sessionId, session.getReleaseId(), request.scope(), terms, request.messageId())));
        Cursor cursor = readCursor(request.cursor(), binding);
        if ("HISTORY".equals(request.scope())) {
            return history(agentId, userId, sessionId, terms, request.messageId(), cursor);
        }
        if (!"MEMORY".equals(request.scope()) || request.messageId() != null) {
            throw new IceeBootException(ResponseMessage.Agent.REQUEST_INVALID);
        }
        var release = store.release(session.getReleaseId());
        if (release.agent().id() != agentId) throw new IceeBootException(403, ResponseMessage.Agent.PERMISSION_DENIED);
        var results = memory.search(release, userId, terms);
        int start = Math.min(cursor.offset(), results.size());
        int end = Math.min(start + PAGE_SIZE, results.size());
        String next = null;
        if (end < results.size()) next = nextCursor(binding, cursor.before(), end);
        return new AgentRecallVO(results.subList(start, end), next);
    }

    /** 关键词命中后给出上下文，按同一关键词和消息编号可以分段读取完整原文。 */
    private AgentRecallVO history(long agentId, String userId, String sessionId, List<String> terms,
            String messageId, Cursor cursor) {
        Long selected = null;
        if (messageId != null) {
            try {
                selected = Long.parseLong(messageId);
            } catch (NumberFormatException invalid) {
                throw new IceeBootException(ResponseMessage.Agent.REQUEST_INVALID);
            }
        }
        var rows = messages.recall(agentId, userId, sessionId, cursor.before(), selected, terms, PAGE_SIZE + 1);
        var items = new ArrayList<Item>();
        String next = null;
        for (var row : rows) {
            if (items.size() == PAGE_SIZE) {
                next = nextCursor(cursor.binding(), row.getId(), 0);
                break;
            }
            String content = row.getContent();
            int start = cursor.offset();
            int end;
            if (selected == null) {
                int position = content.toLowerCase(Locale.ROOT).indexOf(terms.getFirst());
                start = Math.max(0, Math.min(content.length() - SNIPPET_LENGTH, position - 160));
                if (start > 0 && Character.isLowSurrogate(content.charAt(start))) start--;
                end = Math.min(content.length(), start + SNIPPET_LENGTH);
            } else {
                if (start >= content.length()) throw new IceeBootException(ResponseMessage.Agent.REQUEST_INVALID);
                end = Math.min(content.length(), start + ORIGINAL_LENGTH);
            }
            if (end < content.length() && Character.isLowSurrogate(content.charAt(end))) end--;
            if (selected != null && end < content.length()) next = nextCursor(cursor.binding(), row.getId(), end);
            String role = "智能体";
            if ("user".equals(row.getRole())) role = "用户";
            items.add(new Item("本会话原文", role, content.substring(start, end), row.getRunId(),
                    row.getId().toString(), start > 0 || end < content.length()));
        }
        return new AgentRecallVO(items, next);
    }

    /** 仅消费本次原始查询签发的游标，防止跨用户、跨会话或更换查询后混用。 */
    private Cursor readCursor(String token, String binding) {
        if (token == null || token.isBlank()) return new Cursor(binding, Long.MAX_VALUE, 0);
        try {
            var cursor = json.read(secrets.decrypt(token), Cursor.class);
            if (cursor != null && binding.equals(cursor.binding()) && cursor.before() > 0 && cursor.offset() >= 0) return cursor;
        } catch (IceeBootException invalid) {
            // 无论解密还是解析失败，对外只返回参数错误。
        }
        throw new IceeBootException(ResponseMessage.Agent.REQUEST_INVALID);
    }

    /** 分页标识不包含命中的正文。 */
    private String nextCursor(String binding, long before, int offset) {
        return secrets.encrypt(json.json(new Cursor(binding, before, offset)));
    }
}
