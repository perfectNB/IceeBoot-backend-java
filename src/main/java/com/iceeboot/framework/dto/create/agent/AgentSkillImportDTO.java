package com.iceeboot.framework.dto.create.agent;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.Data;
import java.util.List;
@Data
@Schema(description = "确认导入选中的技能，不覆盖已有编码")
public class AgentSkillImportDTO {
    @NotEmpty @Size(max = 50)
    @Valid
    private List<@NotNull AgentSkillDTO> skills;

    @Valid
    @Schema(description = "GitHub 导入时使用的公开仓库地址")
    private AgentSkillGithubDTO github;

    @Size(max = 50)
    @Schema(description = "每个导入编码对应的预览目录，保留改名后的来源")
    private java.util.Map<String, @NotBlank @Size(max = 1000) String> sourcePaths;
}
