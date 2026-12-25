package com.iceeboot.framework.vo.agent;

import java.util.List;

/** 当前任务的人工交互，不回传已提交的回答或完整工具参数。
 * @author CodeIcee
 */
public record AgentInteractionVO(
        String id, String runId, String agentCode, String kind, String status,
        String question, List<String> options, String toolName, String preview, long expiresAt) {}
