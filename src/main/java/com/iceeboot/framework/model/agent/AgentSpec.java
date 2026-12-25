package com.iceeboot.framework.model.agent;

import com.iceeboot.framework.enums.agent.*;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.util.List;
import java.util.Map;

/** 智能体运行时AgentSpec，仅供服务内部与发布快照使用。 */
public record AgentSpec(
        Long id,
        @NotBlank @Pattern(regexp = "[a-zA-Z][a-zA-Z0-9_-]{0,63}") String code,
        @NotBlank @Size(max = 120) String name,
        String description,
        String avatar,
        @NotBlank @Size(max = 100000) String prompt,
        @lombok.With @NotNull Long modelConfigId,
        Long fallbackModelConfigId,
        @Min(1) @Max(100) int maxRounds,
        boolean enabled,
        boolean sandboxEnabled,
        Long sandboxTemplateId,
        boolean planMode,
        @NotNull OutputFormat outputFormat,
        Map<String, Object> outputSchema,
        @Valid Generation generation,
        List<Long> skillIds,
        List<Long> toolIds,
        List<Long> mcpIds,
        List<Long> knowledgeIds,
        List<Long> childAgentIds,
        Map<String, String> environment,
        boolean askHumanEnabled,
        List<String> confirmTools,
        @Valid AgentRunLimits runLimits,
        @Valid AgentKnowledgeSearch knowledgeSearch) {
    /** 历史发布快照没有人工协作字段，保持原来的执行行为。 */
    public AgentSpec {
        if (confirmTools == null) confirmTools = List.of();
        else confirmTools = List.copyOf(confirmTools);
    }

    /** 兼容只指定执行预算、尚未启用统一检索的调用方。 */
    public AgentSpec(Long id, String code, String name, String description, String avatar, String prompt,
            Long modelConfigId, Long fallbackModelConfigId, int maxRounds, boolean enabled, boolean sandboxEnabled,
            Long sandboxTemplateId, boolean planMode, OutputFormat outputFormat, Map<String, Object> outputSchema,
            Generation generation, List<Long> skillIds, List<Long> toolIds, List<Long> mcpIds,
            List<Long> knowledgeIds, List<Long> childAgentIds, Map<String, String> environment,
            boolean askHumanEnabled, List<String> confirmTools, AgentRunLimits runLimits) {
        this(id, code, name, description, avatar, prompt, modelConfigId, fallbackModelConfigId, maxRounds,
                enabled, sandboxEnabled, sandboxTemplateId, planMode, outputFormat, outputSchema, generation,
                skillIds, toolIds, mcpIds, knowledgeIds, childAgentIds, environment, askHumanEnabled, confirmTools,
                runLimits, null);
    }

    /** 兼容只传入人工协作策略的旧调用方。 */
    public AgentSpec(Long id, String code, String name, String description, String avatar, String prompt,
            Long modelConfigId, Long fallbackModelConfigId, int maxRounds, boolean enabled, boolean sandboxEnabled,
            Long sandboxTemplateId, boolean planMode, OutputFormat outputFormat, Map<String, Object> outputSchema,
            Generation generation, List<Long> skillIds, List<Long> toolIds, List<Long> mcpIds,
            List<Long> knowledgeIds, List<Long> childAgentIds, Map<String, String> environment,
            boolean askHumanEnabled, List<String> confirmTools) {
        this(id, code, name, description, avatar, prompt, modelConfigId, fallbackModelConfigId, maxRounds,
                enabled, sandboxEnabled, sandboxTemplateId, planMode, outputFormat, outputSchema, generation,
                skillIds, toolIds, mcpIds, knowledgeIds, childAgentIds, environment, askHumanEnabled, confirmTools, null);
    }

    /** 保留原有直接模型调用及内部构造入口。 */
    public AgentSpec(Long id, String code, String name, String description, String avatar, String prompt,
            Long modelConfigId, Long fallbackModelConfigId, int maxRounds, boolean enabled, boolean sandboxEnabled,
            Long sandboxTemplateId, boolean planMode, OutputFormat outputFormat, Map<String, Object> outputSchema,
            Generation generation, List<Long> skillIds, List<Long> toolIds, List<Long> mcpIds,
            List<Long> knowledgeIds, List<Long> childAgentIds, Map<String, String> environment) {
        this(id, code, name, description, avatar, prompt, modelConfigId, fallbackModelConfigId, maxRounds,
                enabled, sandboxEnabled, sandboxTemplateId, planMode, outputFormat, outputSchema, generation,
                skillIds, toolIds, mcpIds, knowledgeIds, childAgentIds, environment, false, List.of());
    }
}
