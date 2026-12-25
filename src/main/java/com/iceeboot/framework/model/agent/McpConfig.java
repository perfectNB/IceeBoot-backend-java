package com.iceeboot.framework.model.agent;

import com.iceeboot.framework.enums.agent.*;

import jakarta.validation.constraints.*;

import java.util.List;
import java.util.Map;

/** 智能体运行时McpConfig，仅供服务内部与发布快照使用。 */
public record McpConfig(String url, Map<String, String> headers, List<String> allowedTools,
        Map<String, String> toolSignatures) {
    /** 旧快照仅有白名单，继续在运行期按名称发现。 */
    public McpConfig {
        if (toolSignatures == null) toolSignatures = Map.of();
    }

    /** 保留原有的白名单构造入口。 */
    public McpConfig(String url, Map<String, String> headers, List<String> allowedTools) {
        this(url, headers, allowedTools, Map.of());
    }
}
