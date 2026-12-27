package com.iceeboot.framework.agent;

import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.dto.create.agent.AgentSandboxTemplateDTO;
import com.iceeboot.framework.dto.create.agent.SandboxConnectionDTO;
import com.iceeboot.framework.model.agent.SandboxConfig;
import com.iceeboot.framework.service.agent.impl.AgentSandboxConnectionServiceImpl;
import com.iceeboot.framework.service.agent.sandbox.*;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.*;

class SandboxConnectionsTest {
    private static SandboxConnectionDTO input(String key, boolean enabled, int revision) {
        return new SandboxConnectionDTO("second", "测试连接", "E2B", "https://api.example.test",
                "example.test", key, enabled, revision);
    }

    @Test
    void connectionCredentialsStayOutOfViewsAndInvalidConfigurationsNeverFallBack() throws Exception {
        var fixture = new AgentFixture();
        var properties = fixture.properties;
        var connections = new SandboxConnections(properties, fixture.connections(), fixture.secrets);
        var engines = new SandboxEngines(List.of(new E2bSandboxProvider(properties, null)));
        var service = new AgentSandboxConnectionServiceImpl(fixture.connections(), connections, engines, fixture.secrets);
        var registry = new AgentSandboxRegistry(connections, engines, fixture.secrets,
                new com.iceeboot.framework.service.agent.sandbox.storage.WorkspaceSync(properties, java.util.Optional.empty()));
        var template = new SandboxConfig("python", 600, 30, true, 0, "second");
        assertThatThrownBy(() -> service.create(input("test-secret", true, 0))).isInstanceOf(IceeBootException.class);
        properties.getSandboxEndpoints().add("https://api.example.test");
        properties.getSandboxDomains().add("example.test");
        service.create(input("test-secret", true, 0));
        var stored = fixture.connections().get("second");
        assertThat(stored.credential()).startsWith("enc:").doesNotContain("test-secret");
        assertThat(fixture.json.writeValueAsString(service.list())).contains("second").doesNotContain("test-secret", "credential", "apiKey", "enc:");
        assertThat(registry.validate(template).apiKey()).isEqualTo("test-secret");
        service.update("second", input("", true, 1));
        assertThat(registry.validate(template).apiKey()).isEqualTo("test-secret");
        assertThatThrownBy(() -> service.update("second", input("stale", true, 1))).isInstanceOf(IceeBootException.class);
        service.update("second", input("rotated", true, 2));
        assertThat(registry.validate(template).apiKey()).isEqualTo("rotated");
        service.update("second", input("", false, 3));
        properties.getDecryptionKeys().put(properties.getEncryptionKeyId(), properties.getEncryptionKey());
        properties.setEncryptionKeyId("new-key");
        properties.setEncryptionKey(java.util.Base64.getEncoder().encodeToString(new byte[32]));
        fixture.rotation().rotate();
        properties.getDecryptionKeys().clear();
        var rotated = fixture.connections().get("second");
        assertThat(rotated.credential()).startsWith("enc:v2:new-key:");
        assertThat(fixture.secrets.decrypt(rotated.credential())).isEqualTo("rotated");
        assertThatThrownBy(() -> registry.validate(template)).isInstanceOf(IceeBootException.class);
        assertThatThrownBy(() -> connections.resolve("unknown")).isInstanceOf(IceeBootException.class);
        assertThatThrownBy(() -> connections.resolve("docker")).isInstanceOf(IceeBootException.class);
    }

    @Test
    void historicalReleasesDefaultToAliyunAndNewReleasesRetainTheirConnection() throws Exception {
        var fixture = new AgentFixture();
        var old = fixture.json.readValue("{\"templateId\":\"python\",\"timeoutSeconds\":600}", SandboxConfig.class);
        assertThat(old.provider()).isEqualTo("aliyun-e2b");
        var request = new AgentSandboxTemplateDTO();
        request.setCode("isolated");
        request.setEnabled(true);
        request.setName("隔离测试");
        request.setTemplateId("test-template");
        request.setTimeoutSeconds(600);
        request.setProvider("second");
        assertThatThrownBy(() -> fixture.sandboxesService().addResource(request)).isInstanceOf(IceeBootException.class);
        request.setProvider("e2b-compatible");
        var service = fixture.sandboxesService();
        var id = service.addResource(request).getId();
        assertThat(service.getResourceById(id).getProvider()).isEqualTo("e2b-compatible");
        var agent = fixture.save("isolated", fixture.model().id(), List.of(), List.of(), List.of(), List.of(), true, id);
        var published = fixture.publish(agent);
        assertThat(published.capabilities().getFirst().sandbox().provider()).isEqualTo("e2b-compatible");
    }
}
