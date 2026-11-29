package com.iceeboot.framework.query.agent;

import com.iceeboot.common.core.domain.BaseQuery;

import lombok.Getter;
import lombok.Setter;

/** 支持按账号、昵称搜索，或按用户主键精确定位。 */
@Getter
@Setter
public class MemoryUserQuery extends BaseQuery {
    private Long userId;
}
