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

    List<UsageOverviewVO.Row> summarize(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end,
            @Param("groupBy") String groupBy);
}
