package com.iceeboot.framework.service.agent.sandbox;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.config.agent.AgentProperties;
import com.iceeboot.framework.model.agent.SandboxConfig;
import com.iceeboot.framework.service.agent.runtime.*;
import io.agentscope.extensions.sandbox.e2b.E2bCodec;
import io.agentscope.harness.agent.filesystem.spec.SandboxFilesystemSpec;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.TreeMap;

@Component
@RequiredArgsConstructor
public class E2bSandboxProvider implements AgentSandboxProvider {
    private final AgentProperties properties;
    private final SandboxPoolDirectory pools;

    @Override public String engine() { return "E2B"; }
    @Override public boolean reusable() { return true; }

    @Override
    public void validate(SandboxConnection connection, SandboxConfig template) {
        if (!StringUtils.hasText(connection.apiKey()) || !StringUtils.hasText(connection.endpoint())
                || !StringUtils.hasText(connection.domain()))
            throw new IceeBootException(ResponseMessage.Agent.E2B_NOT_CONFIGURED);
    }

    @Override
    public void test(SandboxConnection connection) throws Exception {
        SandboxHttp.test(connection.endpoint() + "/sandboxes", "X-API-Key", connection.apiKey());
    }

    @Override
    public SandboxFilesystemSpec filesystem(Request request) {
        var spec = new ReleasedE2bFilesystemSpec();
        var connection = request.connection();
        if (request.recorder() != null) {
            spec.observe(request.recorder(), request::stage);
            var environment = new TreeMap<String, String>();
            if (request.encryptedEnvironment() != null) environment.putAll(request.encryptedEnvironment());
            var key = new SessionSandboxPool.Key(request.user(), request.session(), request.agent(), request.release(),
                    request.template().templateId(), environment);
            spec.configure(pools == null ? null : pools.acquire(connection, request.resources()), key, request.template(),
                    properties.getExecutionTimeoutSeconds());
            request.resources().add(spec::release);
        }
        return spec.apiKey(connection.apiKey()).apiBaseUrl(connection.endpoint()).domain(connection.domain())
                .templateId(request.template().templateId()).workspaceRoot(request.workspace().getRoot())
                .workspaceSpec(request.workspace()).codec(E2bCodec.JSON).sandboxTimeoutSeconds(request.timeout());
    }
}
