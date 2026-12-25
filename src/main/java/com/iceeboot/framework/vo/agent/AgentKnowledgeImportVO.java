package com.iceeboot.framework.vo.agent;

/** 逐个文件返回导入结果，不传文档正文。
 * @author CodeIcee
 */
public record AgentKnowledgeImportVO(long documentId, String name, boolean duplicate) {}
