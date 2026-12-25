package com.iceeboot.framework.service.agent;
import com.iceeboot.framework.entity.agent.AgentSessionDO;
import com.iceeboot.framework.model.agent.*;
import com.iceeboot.framework.vo.agent.AgentFileVO;
import java.util.List;
public interface IAgentFileService {
    long MAX_BYTES=20L*1024*1024;
    /** 按当前登录用户初始化业务会话并上传附件。 */
    AgentFileVO uploadForCode(String code, Caller caller, String session, String name, byte[] bytes);
    AgentFileVO upload(long agent,String user,String session,String name,byte[] content);
    /** 根据已校验归属的运行记录查询本轮产物。 */
    List<AgentFileVO> artifacts(String code, String user, String session, String run);

    /** 不允许用产物下载入口获取用户输入或其他轮次的文件。 */
    AgentFileContent downloadArtifact(String code, String user, String session, String run, String file);

    AgentFileContent download(long agent,String user,String session,String id);
    List<AgentFileVO> list(long agent,String user,String session,String run);
    void delete(long agent,String user,String session,String id);
    List<AgentFileContent> bind(long agent,String user,String session,String run,List<String> ids);
    AgentFileVO artifact(long agent,String user,String session,String run,String name,byte[] content);
    List<AgentFileVO> copyAttachments(long agent,String user,String session,String run,AgentSessionDO target);
}
