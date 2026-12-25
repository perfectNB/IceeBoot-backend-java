package com.iceeboot.framework.vo.agent;

import java.util.List;

/** 带有查询边界的召回结果。
 * @author CodeIcee
 */
public record AgentRecallVO(List<Item> items, String nextCursor) {
    /** 只有当前会话原文可按消息编号展开，记忆不返回来源会话的隐私数据。
     * @author CodeIcee
     */
    public record Item(String source, String title, String text, String runId, String messageId, boolean truncated) {}
}
