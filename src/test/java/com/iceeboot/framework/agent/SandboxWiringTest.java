package com.iceeboot.framework.agent;

import com.iceeboot.framework.service.agent.sandbox.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.iceeboot.config.agent.AgentProperties;
import com.iceeboot.framework.mapper.agent.SandboxConnectionMapper;
import com.iceeboot.framework.model.agent.SandboxConfig;
import com.iceeboot.framework.service.agent.impl.AgentSandboxConnectionServiceImpl;
import com.iceeboot.framework.service.agent.runtime.SandboxPoolDirectory;
import com.iceeboot.framework.service.agent.security.AgentSecrets;
import com.iceeboot.framework.service.agent.support.AgentJsonCodec;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.mock;

class SandboxWiringTest {
    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(AgentProperties.class)
    @ComponentScan(basePackageClasses = AgentSandboxProvider.class)
    static class Config {}

    @Test
    void springBindsProvidersAndResolvesTheSelectedConnection() {
        new ApplicationContextRunner().withUserConfiguration(Config.class)
                .withBean(AgentSecrets.class)
                .withBean(SandboxPoolDirectory.class)
                .withBean(AgentSandboxConnectionServiceImpl.class)
                .withBean(AgentJsonCodec.class, () -> new AgentJsonCodec(new ObjectMapper()))
                .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
                .withBean(SandboxConnectionMapper.class, () -> mock(SandboxConnectionMapper.class))
                .withPropertyValues("iceeboot.agent.compatible-e2b.api-key=test-key",
                        "iceeboot.agent.compatible-e2b.api-base-url=https://platform.invalid",
                        "iceeboot.agent.compatible-e2b.domain=platform.invalid")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBeansOfType(AgentSandboxProvider.class)).hasSize(3);
                    var template = new SandboxConfig("template", 600, 0, true, 0, "e2b-compatible");
                    var connection = context.getBean(AgentSandboxRegistry.class).validate(template);
                    assertThat(connection.endpoint()).isEqualTo("https://platform.invalid");
                    assertThat(context.getBean(AgentSandboxConnectionServiceImpl.class).list())
                            .filteredOn(row -> row.enabled()).extracting(row -> row.code()).containsExactly("e2b-compatible");
                });
    }
}
