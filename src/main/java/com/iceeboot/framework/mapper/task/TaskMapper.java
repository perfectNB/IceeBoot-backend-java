package com.iceeboot.framework.mapper.task;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.iceeboot.framework.entity.task.TaskDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.io.Serializable;

/**
 * 定时任务Mapper
 *
 * @author CodeIcee
 * @date 2025-08-12
 */
@Mapper
public interface TaskMapper extends BaseMapper<TaskDO> {
    /** 同一任务的调度变更在数据库事务内串行执行。 */
    @Select("SELECT * FROM t_task WHERE id = #{id} AND del_flag = 0 FOR UPDATE")
    TaskDO lockById(@Param("id") Serializable id);
}