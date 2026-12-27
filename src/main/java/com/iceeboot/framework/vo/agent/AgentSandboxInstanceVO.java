package com.iceeboot.framework.vo.agent;

/** 实例编号为内部登记编号，时间字段为毫秒时间戳。
 * @author CodeIcee
 */
public record AgentSandboxInstanceVO(String id, Long agentId, String userId, String sessionId,
        String templateId, long createdAt, long expiresAt, long idleUntil, int reuseCount, String status,
        long lastStartMillis, String provider) {}
