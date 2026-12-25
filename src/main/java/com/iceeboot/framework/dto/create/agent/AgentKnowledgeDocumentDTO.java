package com.iceeboot.framework.dto.create.agent;

import com.iceeboot.common.constant.ResponseMessage;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** 文本和 Markdown 共用正文导入入口，不读取本机文件路径。
 * @author CodeIcee
 */
@Data
@Schema(description = "导入知识库文档")
public class AgentKnowledgeDocumentDTO {
    @NotBlank(message = ResponseMessage.Agent.KNOWLEDGE_DOCUMENT_INVALID)
    @Size(max = 160)
    private String name;

    @NotBlank(message = ResponseMessage.Agent.KNOWLEDGE_DOCUMENT_INVALID)
    @Size(max = 200000)
    private String content;
}
