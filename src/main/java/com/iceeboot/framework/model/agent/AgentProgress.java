package com.iceeboot.framework.model.agent;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.iceeboot.framework.enums.agent.AgentProgressType;
import com.iceeboot.framework.model.agent.memory.MemoryReceipt;

/** 一轮执行内所有子智能体共享有序序号，正文增量不重复存入过程表。 */
public record AgentProgress(long sequence, AgentProgressType type, String rootRunId, String runId,
        String parentRunId, String agentCode, String title, String text, String callId,
        String toolName, String status, long timestamp, Long durationMs,
        Long inputTokens, Long outputTokens, Long cachedTokens, Boolean usageKnown) {
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public String getMemoryReceipt() {
        return MemoryReceipt.from(this);
    }

    public AgentProgress(long sequence, AgentProgressType type, String rootRunId, String runId,
            String parentRunId, String agentCode, String title, String text, String callId,
            String toolName, String status, long timestamp) {
        this(sequence,type,rootRunId,runId,parentRunId,agentCode,title,text,callId,toolName,status,timestamp,null,null,null,null,null);
    }
}
