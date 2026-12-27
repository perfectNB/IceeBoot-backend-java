package com.iceeboot.framework.mapper.agent;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.iceeboot.framework.entity.agent.AgentDefinitionDO;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 智能体定义 Mapper 接口。 */
@Mapper
public interface AgentDefinitionMapper extends BaseMapper<AgentDefinitionDO> {
    /** 删除智能体时同步释放唯一事件名并清除回调密钥。 */
    @org.apache.ibatis.annotations.Delete("DELETE FROM t_agent_event_binding WHERE agent_id=#{id}")
    int deleteEventBinding(@Param("id") long id);

    java.util.List<AgentDefinitionDO> selectWithStats(@Param("ids") java.util.List<Long> ids);

    long countDirectory(@Param("keyword") String keyword, @Param("published") Boolean published);

    java.util.List<Long> selectDirectoryIds(@Param("keyword") String keyword, @Param("published") Boolean published,
            @Param("offset") long offset, @Param("size") int size);

    @org.apache.ibatis.annotations.Select("""
            SELECT a.id, a.code, a.name, COALESCE(p.version,0) active_version
            FROM t_agent_definition a
            LEFT JOIN t_agent_release p ON p.id=a.active_release_id AND p.del_flag=0
            WHERE a.del_flag=0 ORDER BY a.id DESC
            """)
    java.util.List<com.iceeboot.framework.vo.agent.AgentOptionVO> selectOptions();

    /** 执行入口无需扫描历史用量。 */
    @org.apache.ibatis.annotations.Select("""
            SELECT a.*, COALESCE(p.version,0) active_version, 0 call_count,
                   0 total_input_tokens, 0 total_output_tokens, 0 total_cached_tokens
            FROM t_agent_definition a
            LEFT JOIN t_agent_release p ON p.id=a.active_release_id AND p.del_flag=0
            WHERE a.code=#{code} AND a.del_flag=0
            """)
    java.util.Optional<AgentDefinitionDO> selectForExecution(@Param("code") String code);

    Long lockById(@Param("id") long id);
}
