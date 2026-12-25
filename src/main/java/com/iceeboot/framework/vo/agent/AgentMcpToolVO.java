package com.iceeboot.framework.vo.agent;

import java.util.Map;

/** 工具目录只返回展示与签名校验数据，不包含连接配置。
 * @author CodeIcee
 */
public record AgentMcpToolVO(String name, String description, Map<String, Object> inputSchema, String signature) {}
