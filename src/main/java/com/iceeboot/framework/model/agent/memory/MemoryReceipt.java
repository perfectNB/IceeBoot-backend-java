package com.iceeboot.framework.model.agent.memory;

import com.iceeboot.framework.model.agent.AgentProgress;
import java.util.regex.Pattern;
import com.iceeboot.framework.enums.agent.AgentProgressType;

/** 只投影服务端读写回执，不将画像字段值或工具参数带入消息列表。 */
public final class MemoryReceipt {
    private static final Pattern RECALL = Pattern.compile("本次召回 (\\d+) 项长期记忆");

    private MemoryReceipt() {}

    public static String from(AgentProgress event) {
        if (event.type() != AgentProgressType.MEMORY || event.title() == null) return null;
        var read = RECALL.matcher(event.title());
        if (read.matches()) return "0".equals(read.group(1)) ? "RECALL_EMPTY" : "RECALLED";
        String action = event.title().split(" · ", 2)[0];
        return switch (action) {
            case "没有此实体的记忆", "没有可操作的画像字段", "该修改已处理" -> "NO_CHANGE";
            case "已排队补提取本轮记忆" -> "QUEUED";
            case "已保存", "已保存实体记忆", "已保存实体别名" -> "SAVED";
            case "已提交审核，尚未生效" -> "SUBMITTED";
            case "已纠正" -> "CORRECTED";
            case "已忘记", "已忘记关联实体" -> "FORGOTTEN";
            case "按用户要求，本轮不保存记忆" -> "OPTED_OUT";
            case "记忆操作失败", "记忆补提取入队失败" -> "WRITE_FAILED";
            default -> null;
        };
    }
}
