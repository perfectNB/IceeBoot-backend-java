package com.iceeboot.framework.service.agent;

import com.iceeboot.framework.vo.agent.AgentSandboxInstanceVO;
import java.util.List;

/** 沙箱实例管理，管理端不接触云端凭据。
 * @author CodeIcee
 */
public interface IAgentSandboxPoolService {
    /** 列出当前云平台下仍存活的实例。 */
    List<AgentSandboxInstanceVO> instances();

    /** 仅允许回收未被执行任务占用的实例。 */
    void releaseIdle(String id);
}
