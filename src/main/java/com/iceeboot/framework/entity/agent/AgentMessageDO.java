package com.iceeboot.framework.entity.agent;

import java.util.LinkedHashSet;
import java.util.Set;
import lombok.Data;

/** 数据库会话持久化记录。 */
@Data
public class AgentMessageDO {
    private Long id;
    private Long agentId;
    private String userId;
    private String sessionId;
    private String runId;
    private String role;
    private Set<String> memoryReceipts = new LinkedHashSet<>();
    private String extractionStatus;
    private boolean extractionApplied;
    private boolean extractionPending;
    private String content;
    private String status;
    private java.time.LocalDateTime createTime;
}
