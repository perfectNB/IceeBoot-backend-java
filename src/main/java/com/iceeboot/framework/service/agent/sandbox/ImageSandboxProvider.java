package com.iceeboot.framework.service.agent.sandbox;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.config.agent.AgentProperties;
import com.iceeboot.framework.model.agent.SandboxConfig;
import lombok.RequiredArgsConstructor;

/** 镜像只允许来自运维明确登记的列表，模板不能附加启动参数。 */
@RequiredArgsConstructor
abstract class ImageSandboxProvider implements AgentSandboxProvider {
    protected final AgentProperties properties;

    @Override
    public void validate(SandboxConnection connection, SandboxConfig template) {
        if (template == null) return;
        String image = template.templateId();
        if (image == null || !image.matches("[a-zA-Z0-9][a-zA-Z0-9_./:@-]*")
                || !properties.getSandboxImages().contains(image))
            throw new IceeBootException(ResponseMessage.Agent.SANDBOX_TARGET_INVALID);
    }
}
