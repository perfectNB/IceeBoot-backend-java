package com.iceeboot.framework.service.agent.sandbox;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import org.springframework.stereotype.Component;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 同一引擎编码只能有一个实现，未知引擎禁止回退到默认账号。 */
@Component
public class SandboxEngines {
    private final Map<String, AgentSandboxProvider> engines;

    public SandboxEngines(List<AgentSandboxProvider> providers) {
        engines = providers.stream().collect(Collectors.toUnmodifiableMap(AgentSandboxProvider::engine, Function.identity()));
    }

    public AgentSandboxProvider require(String engine) {
        var provider = engines.get(engine);
        if (provider == null) throw new IceeBootException(ResponseMessage.Agent.SANDBOX_PROVIDER_UNKNOWN);
        return provider;
    }
}
