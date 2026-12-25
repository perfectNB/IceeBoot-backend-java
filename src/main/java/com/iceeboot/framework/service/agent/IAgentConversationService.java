package com.iceeboot.framework.service.agent;

import com.iceeboot.framework.model.agent.memory.MemoryData.Turn;
import com.iceeboot.framework.entity.agent.*;
import com.iceeboot.framework.model.agent.*;
import io.agentscope.core.session.SessionLogStore;
import java.util.List;
public interface IAgentConversationService {
    AgentSessionDO open(long agent, String user, String session, PublishedAgent release, String title);
    AgentSessionDO require(long agent, String user, String session);
    List<AgentSessionDO> sessions(long agent, String user, int offset);
    List<AgentMessageDO> messages(long agent, String user, String session, long before);
    /** 执行中按持有人续租。 */
    boolean renew(AgentSessionDO session, String run);

    void begin(AgentSessionDO session, String run, String input);
    /** 恢复原消息并重新取得租约，不插入重复的用户输入。 */
    void resume(AgentSessionDO session, String run);
    Turn prepareMemory(PublishedAgent release, String user);
    void finishWithMemory(AgentSessionDO session, String run, String output,
                          Turn turn);
    void finish(AgentSessionDO session, String run, String output, String status);
    void release(AgentSessionDO session, String run);
    void recordProgress(AgentProgress event);
    List<AgentProgress> progress(long agent, String user, String session, String run);
    io.agentscope.core.state.AgentStateStore stateStore(long agent, String user, String session);
    SessionLogStore logStore();
    default SessionLogStore logStore(com.iceeboot.framework.service.agent.runtime.RunRecorder recorder) { return logStore(); }
}
