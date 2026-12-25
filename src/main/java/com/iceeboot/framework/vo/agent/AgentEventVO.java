package com.iceeboot.framework.vo.agent;

/** 签名密钥只返回占位符。
 * @author CodeIcee
 */
public record AgentEventVO(String eventName, boolean enabled, String webhookUrl, String secret, String revision, java.util.List<String> noticeTypes) {}
