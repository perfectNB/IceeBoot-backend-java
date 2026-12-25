package com.iceeboot.framework.entity.agent;

/** 每次变更生成独立版本，历史投递不得借用新版本密钥或目标。
 * @author CodeIcee
 */
public record AgentEventBindingDO(long agentId, String eventName, boolean enabled,
        String webhookUrl, String secretCipher, String revision, String noticeTypes) {}
