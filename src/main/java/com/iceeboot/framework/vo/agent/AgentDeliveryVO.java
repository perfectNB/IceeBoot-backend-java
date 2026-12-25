package com.iceeboot.framework.vo.agent;

/** 展示当前投递结果，不包含用户输入、答复正文、密钥或第三方响应。
 * @author CodeIcee
 */
public record AgentDeliveryVO(long id, String eventName, String runId, String channel, String type,
        String referenceId, String runStatus, String status, int attempts, long nextAt, long updatedAt, String detail) {}
