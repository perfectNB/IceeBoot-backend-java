package com.iceeboot.framework.dto.create.agent;

import jakarta.validation.constraints.*;

/** 修改凭据时传新值，留空沿用原凭据。连接地址与引擎不允许原地更换。 */
public record SandboxConnectionDTO(
        @NotBlank @Pattern(regexp = "[a-z][a-z0-9_-]{0,63}") String code,
        @NotBlank @Size(max = 120) String name,
        @NotBlank @Size(max = 32) String engine,
        @NotNull @Size(max = 512) String endpoint,
        @NotNull @Size(max = 255) String domain,
        @Size(max = 4096) String apiKey, @NotNull Boolean enabled, @PositiveOrZero long revision) {
    @Override
    public String toString() {
        return "SandboxConnectionDTO[" + code + "]";
    }
}
