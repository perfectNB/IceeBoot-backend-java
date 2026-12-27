package com.iceeboot.framework.dto.create.agent;

import com.iceeboot.framework.enums.agent.*;

import io.swagger.v3.oas.annotations.media.Schema;

import jakarta.validation.constraints.*;

import lombok.Data;

/** 沙箱模板请求参数。 */
@Data
@Schema(description = "沙箱模板请求参数")
public class AgentSandboxTemplateDTO {
    @Schema(description = "编码")
    @NotBlank
    @Pattern(regexp = "[a-zA-Z][a-zA-Z0-9_-]{0,63}")
    private String code;

    @Schema(description = "名称")
    @NotBlank
    @Size(max = 120)
    private String name;

    @Schema(description = "说明")
    @Size(max = 2000)
    private String description;

    @Schema(description = "是否启用")
    private boolean enabled;

    @Schema(description = "沙箱连接编码，历史模板默认使用 aliyun-e2b")
    @Pattern(regexp = "[a-z][a-z0-9_-]{0,63}")
    private String provider;

    @Schema(description = "远程模板标识或镜像名称")
    @NotBlank
    private String templateId;

    @Schema(description = "沙箱超时秒数")
    @Min(60)
    @Max(3600)
    private Integer timeoutSeconds;

    @Schema(description = "空闲保留秒数，0 表示每轮释放")
    @Min(0)
    @Max(600)
    private int idleSeconds;

    @Schema(description = "按需启动沙箱")
    private boolean lazyStart;

    @Schema(description = "最大寿命秒数，0 关闭续期")
    @Min(0)
    @Max(86400)
    private int maxLifetimeSeconds;

    /** 启用续期时，最大寿命应高于初始存活时间。 */
    @AssertTrue(message = "沙箱最大寿命须大于初始存活时间，或设为 0 关闭续期")
    @com.fasterxml.jackson.annotation.JsonIgnore
    public boolean isLifetimeValid() {
        if (maxLifetimeSeconds == 0) return true;
        int initialSeconds = 600;
        if (timeoutSeconds != null) initialSeconds = timeoutSeconds;
        return maxLifetimeSeconds > initialSeconds;
    }
}
