package com.iceeboot.framework.vo.agent;

import com.iceeboot.framework.enums.agent.*;

import io.swagger.v3.oas.annotations.media.Schema;

import jakarta.validation.constraints.*;

import lombok.Data;

/** 沙箱模板响应视图。 */
@Data
@lombok.EqualsAndHashCode(callSuper = true)
@Schema(description = "沙箱模板响应视图")
public class AgentSandboxTemplateVO extends AgentResourceVO {
    @Schema(description = "沙箱连接编码，历史模板默认使用 aliyun-e2b")
    private String provider;

    @Schema(description = "远程模板标识或镜像名称")
    private String templateId;

    @Schema(description = "沙箱超时秒数")
    private Integer timeoutSeconds;

    @Schema(description = "空闲保留秒数，0 表示每轮释放")
    private int idleSeconds;

    @Schema(description = "按需启动沙箱")
    private boolean lazyStart;

    @Schema(description = "最大寿命秒数，0 关闭续期")
    private int maxLifetimeSeconds;
}
