package com.iceeboot.framework.mapper.agent;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.iceeboot.framework.entity.agent.AgentKnowledgeDO;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 知识库连接 Mapper 接口。 */
@Mapper
public interface AgentKnowledgeMapper extends BaseMapper<AgentKnowledgeDO> {
    /** 删除本地库时同步删除正文，分片由外键级联清理。 */
    @Delete("DELETE FROM t_agent_knowledge_document WHERE knowledge_id=#{knowledgeId}")
    int deleteDocuments(@Param("knowledgeId") long knowledgeId);
}
