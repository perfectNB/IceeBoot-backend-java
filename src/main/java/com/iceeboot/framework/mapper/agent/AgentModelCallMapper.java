package com.iceeboot.framework.mapper.agent;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.iceeboot.framework.entity.agent.AgentModelCallDO;
import com.iceeboot.framework.model.agent.BillingSource;
import com.iceeboot.framework.vo.agent.UsageOverviewVO;

import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface AgentModelCallMapper extends BaseMapper<AgentModelCallDO> {
    @Select("""
            SELECT id, input_price_per_million, output_price_per_million FROM t_agent_model
            WHERE id=#{id} AND provider=#{provider} AND model=#{model}
            """)
    BillingSource.Rates currentRates(long id, String provider, String model);

    /** 按根任务归属汇总同一用户的实际费用，子智能体用量随根任务记账。 */
    @Select("""
            SELECT COALESCE(SUM(c.estimated_cost_cny),0)
            FROM t_agent_model_call c JOIN t_agent_run r ON r.id = c.root_run_id
            WHERE r.agent_id=#{agentId} AND r.user_id=#{userId}
              AND c.create_time >= #{start} AND c.create_time < #{end}
              AND c.del_flag=0 AND r.del_flag=0
            """)
    java.math.BigDecimal dailyCost(@Param("agentId") long agentId, @Param("userId") String userId,
            @Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    List<UsageOverviewVO.Row> summarize(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end,
            @Param("groupBy") String groupBy);
}
