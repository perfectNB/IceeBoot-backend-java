package com.iceeboot.framework.dto.create.agent;

import com.iceeboot.common.constant.ResponseMessage;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;
import lombok.Data;

/** 管理员可在发布前试查已导入的文档。
 * @author CodeIcee
 */
@Data
@Schema(description = "知识库文档检索")
public class AgentKnowledgeSearchDTO {
    @NotBlank(message = ResponseMessage.Agent.KNOWLEDGE_SEARCH_INVALID)
    @Size(max = 500)
    private String query;

    @Min(1)
    @Max(10)
    private int limit = 5;
}
