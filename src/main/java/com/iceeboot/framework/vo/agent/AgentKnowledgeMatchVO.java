package com.iceeboot.framework.vo.agent;

/** 检索结果带文档与从一开始的分片编号，便于核对原文。
 * @author CodeIcee
 */
public record AgentKnowledgeMatchVO(long documentId, String name, int chunkIndex, String excerpt, int score) {}
