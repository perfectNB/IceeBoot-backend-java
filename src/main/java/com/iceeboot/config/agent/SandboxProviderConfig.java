package com.iceeboot.config.agent;

import com.iceeboot.framework.model.agent.SandboxConfig;
import com.iceeboot.framework.service.agent.sandbox.AgentSandboxProvider;
import com.iceeboot.framework.service.agent.sandbox.E2bSandboxProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class SandboxProviderConfig {
    @Bean(SandboxConfig.DEFAULT_PROVIDER)
    public AgentSandboxProvider aliyunE2b(AgentProperties properties) {
        return new E2bSandboxProvider(properties.getE2b());
    }

    @Bean("e2b-compatible")
    public AgentSandboxProvider compatibleE2b(AgentProperties properties) {
        return new E2bSandboxProvider(properties.getCompatibleE2b());
    }
}
