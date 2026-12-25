package com.iceeboot.framework.vo.agent;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.LocalDateTime;

/** 文档列表省略正文，详情接口按库和文档编号返回原文。
 * @author CodeIcee
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AgentKnowledgeDocumentVO(long id, String name, int characterCount, int chunkCount,
        LocalDateTime updatedAt, String content, boolean hasSource) {}
