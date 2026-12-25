package com.iceeboot.framework.model.agent;

/** 通知只带引用。等待时 referenceId 为待办编号，产物为文件编号，终态为运行编号。
 * @author CodeIcee
 */
public record AgentRunNotice(String deliveryId, String eventName, String runId, String type,
        String referenceId, String status) {}
