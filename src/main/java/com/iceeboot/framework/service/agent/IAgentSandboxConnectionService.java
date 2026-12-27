package com.iceeboot.framework.service.agent;

import com.iceeboot.framework.dto.create.agent.SandboxConnectionDTO;
import com.iceeboot.framework.vo.agent.SandboxConnectionVO;
import java.util.List;

public interface IAgentSandboxConnectionService {
    List<SandboxConnectionVO> list();
    void create(SandboxConnectionDTO request);
    void update(String code, SandboxConnectionDTO request);
    void test(String code);
}
