package com.iceeboot.framework.dto.update.agent;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.framework.dto.create.agent.AgentKnowledgeDocumentDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 仅能在原库中更新文档。
 * @author CodeIcee
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "更新知识库文档")
public class AgentKnowledgeDocumentUpdateDTO extends AgentKnowledgeDocumentDTO {
    @NotNull(message = ResponseMessage.Agent.ID_REQUIRED)
    @Positive(message = ResponseMessage.Agent.ID_INVALID)
    private Long id;
}
