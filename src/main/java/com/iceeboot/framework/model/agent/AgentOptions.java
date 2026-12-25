package com.iceeboot.framework.model.agent;

import lombok.Builder;
import java.util.List;
import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;

/** 业务方按需填写本轮调用选项，不会改变发布配置。
 * @author CodeIcee
 */
@Builder
public record AgentOptions(String sessionId, List<String> attachmentIds, List<String> skillCodes,
                           String continuePlanRunId) {
    /** 复制集合，避免提交后被调用者更改。 */
    public AgentOptions {
        if (attachmentIds == null) attachmentIds = List.of();
        if (skillCodes == null) skillCodes = List.of();
        if (attachmentIds.stream().anyMatch(java.util.Objects::isNull) || skillCodes.stream().anyMatch(java.util.Objects::isNull)) {
            throw new IceeBootException(ResponseMessage.Agent.INVALID_INVOCATION);
        }
        attachmentIds = List.copyOf(attachmentIds);
        skillCodes = List.copyOf(skillCodes);
    }
}
