package com.iceeboot.framework.service.agent;

import com.iceeboot.framework.model.agent.memory.MemoryData.Suggestion;
import com.iceeboot.framework.entity.agent.*;
import com.iceeboot.framework.model.agent.*;
import io.agentscope.core.session.SessionLogStore;
import java.util.List;
public interface IAgentConversationService {
    AgentSessionDO open(long agent, String user, String session, PublishedAgent release, String title);
    AgentSessionDO require(long agent, String user, String session);
    List<AgentSessionDO> sessions(long agent, String user, int offset);
    List<AgentMessageDO> messages(long agent, String user, String session, long before);
    void begin(AgentSessionDO session, String run, String input);
    boolean memoryEnabled(PublishedAgent release, String user);
    String readMemory(PublishedAgent release, String user);
    String updateMemory(PublishedAgent release, String user, String session, String run, Suggestion update);
    void finish(AgentSessionDO session, String run, String output, String status);
    void release(AgentSessionDO session, String run);
    void recordProgress(AgentProgress event);
    List<AgentProgress> progress(long agent, String user, String session, String run);
    io.agentscope.core.state.AgentStateStore stateStore(long agent, String user, String session);
    SessionLogStore logStore();
    default SessionLogStore logStore(com.iceeboot.framework.service.agent.runtime.RunRecorder recorder) { return logStore(); }
}
