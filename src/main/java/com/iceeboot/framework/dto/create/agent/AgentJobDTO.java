package com.iceeboot.framework.dto.create.agent;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.Getter;
import lombok.Setter;

/** 同一次业务提交重试必须沿用请求标识。
 * @author CodeIcee
 */
@Getter
@Setter
public class AgentJobDTO extends AgentInvokeDTO {
    @NotBlank
    @Pattern(regexp = "[a-zA-Z0-9_-]{1,64}")
    private String requestId;
}
