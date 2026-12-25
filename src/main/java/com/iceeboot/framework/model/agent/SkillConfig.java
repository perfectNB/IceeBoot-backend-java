package com.iceeboot.framework.model.agent;

import com.iceeboot.framework.enums.agent.*;

import jakarta.validation.constraints.*;

import java.util.List;
import java.util.Map;

/** 智能体运行时SkillConfig，仅供服务内部与发布快照使用。 */
public record SkillConfig(String content, Map<String, String> resources, List<Long> toolIds, Integer revision) {
    /** 只由持久化层分配版本，旧发布快照和普通编辑请求无需提供编号。 */
    public SkillConfig(String content, Map<String, String> resources, List<Long> toolIds) {
        this(content, resources, toolIds, null);
    }

    public static final int MAX_RESOURCES = 500;
    public static final int MAX_RESOURCE_CHARACTERS = 1_000_000;
    public static final int MAX_TOTAL_RESOURCE_BYTES = 20 * 1024 * 1024;
}
