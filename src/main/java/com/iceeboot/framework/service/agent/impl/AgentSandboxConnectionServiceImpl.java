package com.iceeboot.framework.service.agent.impl;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.dto.create.agent.SandboxConnectionDTO;
import com.iceeboot.framework.entity.agent.SandboxConnectionDO;
import com.iceeboot.framework.mapper.agent.SandboxConnectionMapper;
import com.iceeboot.framework.service.agent.IAgentSandboxConnectionService;
import com.iceeboot.framework.service.agent.sandbox.*;
import com.iceeboot.framework.service.agent.security.AgentSecrets;
import com.iceeboot.framework.vo.agent.SandboxConnectionVO;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import java.util.List;

@Service
@RequiredArgsConstructor
public class AgentSandboxConnectionServiceImpl implements IAgentSandboxConnectionService {
    private final SandboxConnectionMapper mapper;
    private final SandboxConnections connections;
    private final SandboxEngines engines;
    private final AgentSecrets secrets;

    @Override
    public List<SandboxConnectionVO> list() {
        return connections.list(engines);
    }

    @Override
    public void create(SandboxConnectionDTO request) {
        if (connections.builtIn(request.code()) || request.revision() != 0) throw conflict();
        try {
            mapper.insert(prepare(request, null));
        } catch (DuplicateKeyException duplicate) {
            throw conflict();
        }
    }

    @Override
    public void update(String code, SandboxConnectionDTO request) {
        var previous = mapper.get(code);
        if (previous == null || !code.equals(previous.code()) || !code.equals(request.code())
                || !previous.engine().equals(request.engine()) || !previous.endpoint().equals(request.endpoint())
                || !previous.domain().equals(request.domain()) || previous.revision() != request.revision()) throw conflict();
        if (mapper.update(prepare(request, previous)) != 1) throw conflict();
    }

    private SandboxConnectionDO prepare(SandboxConnectionDTO request, SandboxConnectionDO previous) {
        var engine = engines.require(request.engine());
        if (!engine.supportsRegistration()) throw new IceeBootException(ResponseMessage.Agent.SANDBOX_TARGET_INVALID);
        String key = request.apiKey();
        String credential = secrets.merge(key == null || key.isBlank() ? null : key,
                previous == null ? null : previous.credential());
        if (credential == null || credential.isBlank())
            throw new IceeBootException(ResponseMessage.Agent.SANDBOX_CONNECTION_NOT_CONFIGURED);
        var row = new SandboxConnectionDO(request.code(), request.name().trim(), request.engine(),
                request.endpoint(), request.domain(), credential, request.enabled(), request.revision());
        if (previous == null || row.enabled()) engine.validate(connections.decode(row), null);
        return row;
    }

    @Override
    public void test(String code) {
        var connection = connections.resolve(code);
        var engine = engines.require(connection.engine());
        engine.validate(connection, null);
        try {
            engine.test(connection);
        } catch (Exception error) {
            if (error instanceof InterruptedException) Thread.currentThread().interrupt();
            throw new IceeBootException(ResponseMessage.Agent.SANDBOX_CONNECTION_FAILED);
        }
    }

    private IceeBootException conflict() {
        return new IceeBootException(409, ResponseMessage.Agent.SANDBOX_CONNECTION_CONFLICT);
    }
}
