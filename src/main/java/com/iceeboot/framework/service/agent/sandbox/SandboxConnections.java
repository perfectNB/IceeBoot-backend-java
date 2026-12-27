package com.iceeboot.framework.service.agent.sandbox;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.config.agent.AgentProperties;
import com.iceeboot.framework.entity.agent.SandboxConnectionDO;
import com.iceeboot.framework.mapper.agent.SandboxConnectionMapper;
import com.iceeboot.framework.model.agent.SandboxConfig;
import com.iceeboot.framework.service.agent.security.AgentSecrets;
import com.iceeboot.framework.service.agent.support.AgentConfigValidator;
import com.iceeboot.framework.vo.agent.SandboxConnectionVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.util.List;
import java.util.stream.Stream;

/** 连接解析与目标信任边界。数据库仅保存管理员登记的连接，存量环境配置按原编码映射。 */
@Component
@RequiredArgsConstructor
public class SandboxConnections {
    private final AgentProperties properties;
    private final SandboxConnectionMapper mapper;
    private final AgentSecrets secrets;

    public boolean builtIn(String code) {
        return SandboxConfig.DEFAULT_PROVIDER.equals(code) || "e2b-compatible".equals(code) || "docker".equals(code);
    }

    private SandboxConnection e2b(String code, AgentProperties.E2b settings) {
        return new SandboxConnection(code, "E2B", settings.getApiBaseUrl(), settings.getDomain(), settings.getApiKey());
    }

    public SandboxConnection resolve(String code) {
        if (SandboxConfig.DEFAULT_PROVIDER.equals(code)) return e2b(code, properties.getE2b());
        if ("e2b-compatible".equals(code)) return e2b(code, properties.getCompatibleE2b());
        if ("docker".equals(code)) {
            if (!properties.isDockerSandboxEnabled()) throw new IceeBootException(ResponseMessage.Agent.SANDBOX_CONNECTION_NOT_CONFIGURED);
            return new SandboxConnection(code, "DOCKER", "", "", "");
        }
        var row = mapper == null ? null : mapper.get(code);
        if (row == null || !row.code().equals(code)) throw new IceeBootException(ResponseMessage.Agent.SANDBOX_PROVIDER_UNKNOWN);
        if (!row.enabled()) throw new IceeBootException(ResponseMessage.Agent.SANDBOX_CONNECTION_NOT_CONFIGURED);
        return decode(row);
    }

    public SandboxConnection decode(SandboxConnectionDO row) {
        AgentConfigValidator.validateEndpoint(row.endpoint());
        URI uri = URI.create(row.endpoint());
        if (!properties.getSandboxEndpoints().contains(row.endpoint()) || uri.getQuery() != null
                || !uri.normalize().equals(uri) || row.endpoint().endsWith("/")
                || (!row.domain().isEmpty() && !properties.getSandboxDomains().contains(row.domain()))) {
            throw new IceeBootException(ResponseMessage.Agent.SANDBOX_TARGET_INVALID);
        }
        return new SandboxConnection(row.code(), row.engine(), row.endpoint(), row.domain(), secrets.decrypt(row.credential()));
    }

    /** 禁用连接仍允许清理原有空闲实例。 */
    public List<SandboxConnectionDO> stored() {
        return mapper.list();
    }

    private boolean persistent(String code) {
        return properties.getSandboxStorage().getConnections().contains(code);
    }

    public List<SandboxConnectionVO> list(SandboxEngines engines) {
        var builtin = Stream.of(defaultView("阿里云 E2B", e2b(SandboxConfig.DEFAULT_PROVIDER, properties.getE2b())),
                defaultView("E2B 兼容服务", e2b("e2b-compatible", properties.getCompatibleE2b())),
                new SandboxConnectionVO("docker", "本地 Docker", "DOCKER", "", "",
                        properties.isDockerSandboxEnabled() && !properties.getSandboxImages().isEmpty(), true, 0, false, persistent("docker")));
        return Stream.concat(builtin, stored().stream().map(row ->
                new SandboxConnectionVO(row.code(), row.name(), row.engine(), row.endpoint(), row.domain(),
                        row.enabled(), false, row.revision(), engines.require(row.engine()).reusable(), persistent(row.code())))).toList();
    }

    private SandboxConnectionVO defaultView(String name, SandboxConnection item) {
        boolean ready = StringUtils.hasText(item.apiKey()) && StringUtils.hasText(item.endpoint()) && StringUtils.hasText(item.domain());
        return new SandboxConnectionVO(item.code(), name, item.engine(), item.endpoint(), item.domain(), ready, true, 0, true, persistent(item.code()));
    }
}
