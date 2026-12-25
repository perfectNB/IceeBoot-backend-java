package com.iceeboot.framework.vo.agent;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Map;

/** 智能体对本地库的检索参数和文档授权范围。
 * @author CodeIcee
 */
public record AgentKnowledgeSearchOptionsVO(
        @Schema(description = "跨库合并后最多返回几条")
        int topK,
        @Schema(description = "本地关键词最低得分")
        int minScore,
        @Schema(description = "按本地库 ID 限定文档，未列出的库按整库授权")
        Map<Long, List<Long>> documentIds) {}
