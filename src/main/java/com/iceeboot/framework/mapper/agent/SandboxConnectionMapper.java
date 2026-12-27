package com.iceeboot.framework.mapper.agent;

import com.iceeboot.framework.entity.agent.SandboxConnectionDO;
import org.apache.ibatis.annotations.*;

import java.util.List;

@Mapper
public interface SandboxConnectionMapper {
    @Select("SELECT code,name,engine,endpoint,domain,credential,enabled,revision FROM t_agent_sandbox_connection ORDER BY code")
    List<SandboxConnectionDO> list();

    @Select("SELECT code,name,engine,endpoint,domain,credential,enabled,revision FROM t_agent_sandbox_connection WHERE code=#{code}")
    SandboxConnectionDO get(@Param("code") String code);

    @Insert("""
            INSERT INTO t_agent_sandbox_connection(code,name,engine,endpoint,domain,credential,enabled,revision)
            VALUES(#{code},#{name},#{engine},#{endpoint},#{domain},#{credential},#{enabled},1)
            """)
    int insert(SandboxConnectionDO row);

    @Update("""
            UPDATE t_agent_sandbox_connection SET name=#{name},credential=#{credential},enabled=#{enabled},
              revision=revision+1 WHERE code=#{code} AND revision=#{revision}
            """)
    int update(SandboxConnectionDO row);
}
