package com.iceeboot.framework.vo.agent;

/** 选择器无需加载提示词、运行统计及环境变量。 */
public record AgentOptionVO(long id, String code, String name, int activeVersion) {}
