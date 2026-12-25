package com.iceeboot.framework.mapper.agent;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.iceeboot.framework.entity.agent.AgentSkillDO;

import org.apache.ibatis.annotations.*;
import com.iceeboot.framework.vo.agent.AgentSkillHistoryVO;
import java.util.List;

/** 技能 Mapper 接口。 */
@Mapper
public interface AgentSkillMapper extends BaseMapper<AgentSkillDO> {
    /** 正文和版本号使用同一读取快照，批量查询不额外传输历史脚本。 */
    @Select("""
            <script>
            SELECT s.*, COALESCE((SELECT MAX(v.version) FROM t_agent_skill_version v WHERE v.skill_id=s.id),1) revision
            FROM t_agent_skill s WHERE s.del_flag=0 AND s.id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    List<AgentSkillDO> withVersions(@Param("ids") List<Long> ids);

    /** 串行分配版本号，旧技能第一次修改前读取被锁定的原始行。 */
    @Select("SELECT * FROM t_agent_skill WHERE id=#{id} AND del_flag=0 FOR UPDATE")
    AgentSkillDO lockSkill(@Param("id") long id);

    /** 使用当前读，避免事务开始后的并发修改分到相同编号。 */
    @Select("SELECT version FROM t_agent_skill_version WHERE skill_id=#{id} ORDER BY version DESC LIMIT 1 FOR UPDATE")
    Integer latestVersion(@Param("id") long id);

    /** 脚本、资料、正文和工具绑定共同版本化。 */
    @Insert("INSERT INTO t_agent_skill_version(skill_id,version,snapshot_json) VALUES(#{id},#{version},#{snapshot})")
    int appendVersion(@Param("id") long id, @Param("version") int version, @Param("snapshot") String snapshot);

    /** 导入事务只在首版补记一次公开仓库来源。 */
    @Update("UPDATE t_agent_skill_version SET github_json=#{source} WHERE skill_id=#{id} AND version=1 AND github_json IS NULL")
    int attachSource(@Param("id") long id, @Param("source") String source);

    /** 从初次导入记录查找来源，不接受本轮传入的远程地址。 */
    @Select("SELECT github_json FROM t_agent_skill_version WHERE skill_id=#{id} AND version=1")
    String source(@Param("id") long id);

    /** 版本下拉列表不传输正文和脚本。 */
    @Select("SELECT version,created_at FROM t_agent_skill_version WHERE skill_id=#{id} ORDER BY version DESC")
    List<AgentSkillHistoryVO.Version> versions(@Param("id") long id);

    /** 使用技能和版本联合定位，禁止跨技能读取历史。 */
    @Select("SELECT snapshot_json FROM t_agent_skill_version WHERE skill_id=#{id} AND version=#{version}")
    String snapshot(@Param("id") long id, @Param("version") int version);
}
