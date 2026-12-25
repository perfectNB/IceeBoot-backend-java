package com.iceeboot.framework.model.agent;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 仅显式开启后替换逐库工具。一个库没有范围记录表示整库，空选择不得放宽到整库。
 * @author CodeIcee
 */
public record AgentKnowledgeSearch(int topK, int minScore, Map<Long, List<Long>> documentIds) {
    /** 连同文档白名单一起冻结发布范围，旧记录由 AgentSpec 的空配置保留原行为。 */
    public AgentKnowledgeSearch {
        if (topK < 1 || topK > 10 || minScore < 1 || minScore > 41) {
            throw new IceeBootException(ResponseMessage.Agent.KNOWLEDGE_SCOPE_INVALID);
        }
        if (documentIds == null) documentIds = Map.of();
        var scopes = new LinkedHashMap<Long, List<Long>>();
        int totalIds = 0;
        for (var entry : documentIds.entrySet()) {
            var ids = entry.getValue();
            if (entry.getKey() == null || entry.getKey() < 1 || ids == null || ids.isEmpty() || ids.size() > 100) {
                throw new IceeBootException(ResponseMessage.Agent.KNOWLEDGE_SCOPE_INVALID);
            }
            // 草稿列为 TEXT，按最长的 19 位 ID 保留序列化空间。
            totalIds += ids.size();
            if (totalIds > 2000) throw new IceeBootException(ResponseMessage.Agent.KNOWLEDGE_SCOPE_INVALID);
            for (Long id : ids) {
                if (id == null || id <= 0) throw new IceeBootException(ResponseMessage.Agent.KNOWLEDGE_SCOPE_INVALID);
            }
            scopes.put(entry.getKey(), List.copyOf(ids));
        }
        documentIds = Map.copyOf(scopes);
    }
}
