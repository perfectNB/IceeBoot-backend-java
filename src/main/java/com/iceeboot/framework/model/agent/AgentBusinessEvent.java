package com.iceeboot.framework.model.agent;

/** 在登录请求中发布，eventId 是同一业务动作重试时保持不变的唯一标识。
 * @author CodeIcee
 */
public record AgentBusinessEvent(String eventName, String eventId, String input, String sessionId) {}
