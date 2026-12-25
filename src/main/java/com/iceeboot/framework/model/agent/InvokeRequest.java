package com.iceeboot.framework.model.agent;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.*;
import java.util.List;

/** 可选字段为空时不改变历史请求幂等摘要。
 * @author CodeIcee
 */
public record InvokeRequest(
        @NotBlank @Size(max = 100000) String input, @Size(max = 100) String sessionId,
        @Size(max=5) List<String> attachmentIds,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) @Size(max=8)
        List<@NotBlank @Size(max=64) String> skillCodes,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) @Size(max=64) String continuePlanRunId) {
    /** 保留原附件调用方式。 */
    public InvokeRequest(String input, String sessionId, List<String> attachmentIds) {
        this(input, sessionId, attachmentIds, null, null);
    }

    /** 保留纯文本调用方式。 */
    public InvokeRequest(String input, String sessionId) {
        this(input, sessionId, List.of());
    }
}
