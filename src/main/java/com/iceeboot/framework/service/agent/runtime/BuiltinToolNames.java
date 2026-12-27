package com.iceeboot.framework.service.agent.runtime;

import java.util.Set;

/** 注册冲突检查与运行授权共用名称。保留名称本身不授予工具权限。 */
public final class BuiltinToolNames {
    private BuiltinToolNames() {}

    static final Set<String> CORE = Set.of("load_skill_through_path", "reset_tools",
            "reset_equipped_tools", "generate_response");
    public static final Set<String> SANDBOX = Set.of("execute", "read_file", "write_file", "edit_file",
            "list_files", "glob_files", "grep_files");
    static final Set<String> PLAN = Set.of("plan_enter", "plan_write", "plan_exit", "todo_write");
    private static final Set<String> RESERVED = Set.of("glob", "grep", "wait_async_results", "deliver_artifact",
            "ask_human", "recall_history", "agent_memory_search", "view_image");

    public static boolean reserved(String code) {
        return code.startsWith("agent_") || RESERVED.contains(code) || CORE.contains(code)
                || SANDBOX.contains(code) || PLAN.contains(code);
    }
}
