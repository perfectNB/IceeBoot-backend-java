package com.iceeboot.framework.dto.create.agent;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;
import java.util.List;
import java.util.Map;

/** 智能体对本地库的检索参数和文档授权范围。
 * @author CodeIcee
 */
public record AgentKnowledgeSearchOptionsDTO(
        @Schema(description = "跨库合并后最多返回几条")
        @Min(1) @Max(10) int topK,
        @Schema(description = "本地关键词最低得分")
        @Min(1) @Max(41) int minScore,
        @Schema(description = "按本地库 ID 限定文档，未列出的库按整库授权")
        @Size(max = 100) Map<@Positive Long, @NotEmpty @Size(max = 100) List<@NotNull @Positive Long>> documentIds) {}
