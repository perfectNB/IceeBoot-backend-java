package com.iceeboot.framework.mapper.agent;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.iceeboot.framework.entity.agent.AgentSkillDO;

import com.iceeboot.framework.vo.agent.AgentResourceVO;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/** 技能 Mapper 接口。 */
@Mapper
public interface AgentSkillMapper extends BaseMapper<AgentSkillDO> {
    @Select("""
            SELECT s.id, s.code, s.name, s.description, s.enabled, s.create_time, s.update_time
            FROM t_agent_skill s
            JOIN t_agent_capability c ON c.id = s.id
            WHERE c.kind = 'SKILL' AND c.del_flag = 0 AND s.del_flag = 0
            ORDER BY s.id DESC LIMIT 1000
            """)
    List<AgentResourceVO> selectSummaries();
}
