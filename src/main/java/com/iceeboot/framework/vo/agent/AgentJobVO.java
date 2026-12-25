package com.iceeboot.framework.vo.agent;

/** 任务回执，不包含调用凭据与原始输入。
 * @author CodeIcee
 */
public record AgentJobVO(String runId, String sessionId, String status, long lastSequence,
        Integer queuePosition, String output, String error) {}
