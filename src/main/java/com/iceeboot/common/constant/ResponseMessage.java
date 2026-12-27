package com.iceeboot.common.constant;

/**
 * 响应消息常量类
 * 统一管理所有API返回的消息内容
 * 
 * @author CodeIcee
 * @data 2025-08-11
 */
public class ResponseMessage {

    public static class Common {
        public static final String SUCCESS = "操作成功";
        public static final String FAIL = "操作失败";
        public static final String ADD_SUCCESS = "新增成功";
        public static final String ADD_FAIL = "新增失败";
        public static final String UPDATE_SUCCESS = "更新成功";
        public static final String UPDATE_FAIL = "更新失败";
        public static final String DELETE_SUCCESS = "删除成功";
        public static final String DELETE_FAIL = "删除失败";
        public static final String STATUS_UPDATE_SUCCESS = "状态更新成功";
        public static final String STATUS_UPDATE_FAIL = "状态更新失败";
        public static final String SYSTEM_ERROR = "系统异常，请联系管理员";
        public static final String BAD_REQUEST = "请求参数错误";
        public static final String UNAUTHORIZED = "认证失败，无法访问系统资源";
        public static final String FORBIDDEN = "没有访问权限，请联系管理员授权";
        public static final String NOT_FOUND = "请求资源不存在";
        public static final String METHOD_NOT_ALLOWED = "请求方法不允许";
        public static final String RATE_LIMIT = "您请求的太快了，请等一下哦！";
    }

    public static class Auth {
        public static final String USER_NOT_EXIST = "用户不存在";
        public static final String USERNAME_OR_PASSWORD_EMPTY = "用户名或密码不能为空";
    }

    public static class User {
        public static final String USER_CREATE_SUCCESS = "用户创建成功";
        public static final String USER_CREATE_FAIL = "用户创建失败";
        public static final String USER_UPDATE_SUCCESS = "用户更新成功";
        public static final String USER_UPDATE_FAIL = "用户更新失败";
        public static final String USER_DELETE_SUCCESS = "用户删除成功";
        public static final String USER_DELETE_FAIL = "用户删除失败";
        public static final String PASSWORD_RESET_SUCCESS = "密码重置成功";
        public static final String PASSWORD_RESET_FAIL = "密码重置失败";
        public static final String STATUS_UPDATE_SUCCESS = "状态修改成功";
        public static final String STATUS_UPDATE_FAIL = "状态修改失败";
    }

    public static class Role {
        public static final String ROLE_NAME_EXISTS = "角色名称已存在";
        public static final String ROLE_CODE_EXISTS = "角色编码已存在";
        public static final String ROLE_CREATE_SUCCESS = "角色创建成功";
        public static final String ROLE_CREATE_FAIL = "角色创建失败";
        public static final String ROLE_UPDATE_SUCCESS = "角色更新成功";
        public static final String ROLE_UPDATE_FAIL = "角色更新失败";
        public static final String ROLE_DELETE_SUCCESS = "角色删除成功";
        public static final String ROLE_DELETE_FAIL = "角色删除失败";
    }

    public static class Menu {
        public static final String MENU_NAME_EXISTS = "菜单名称已存在";
        public static final String MENU_CREATE_SUCCESS = "菜单创建成功";
        public static final String MENU_CREATE_FAIL = "菜单创建失败";
        public static final String MENU_UPDATE_SUCCESS = "菜单更新成功";
        public static final String MENU_UPDATE_FAIL = "菜单更新失败";
        public static final String MENU_DELETE_SUCCESS = "菜单删除成功";
        public static final String MENU_DELETE_FAIL = "菜单删除失败";
    }

    public static class Permission {
        public static final String PERMISSION_CONFIG_MISSING = "接口权限未配置，拒绝访问";
        public static final String PERMISSION_CODE_EXISTS = "权限编码已存在";
        public static final String PERMISSION_CREATE_SUCCESS = "权限创建成功";
        public static final String PERMISSION_CREATE_FAIL = "权限创建失败";
        public static final String PERMISSION_UPDATE_SUCCESS = "权限更新成功";
        public static final String PERMISSION_UPDATE_FAIL = "权限更新失败";
        public static final String PERMISSION_DELETE_SUCCESS = "权限删除成功";
        public static final String PERMISSION_DELETE_FAIL = "权限删除失败";
    }

    public static class Ai {
        public static final String CREATE_SUCCESS = "创建成功";
        public static final String CREATE_FAIL = "创建失败";
    }

    public static class Task {
        public static final String TASK_CREATE_SUCCESS = "任务创建成功";
        public static final String TASK_CREATE_FAIL = "任务创建失败";
        public static final String TASK_UPDATE_SUCCESS = "任务更新成功";
        public static final String TASK_UPDATE_FAIL = "任务更新失败";
        public static final String TASK_DELETE_SUCCESS = "任务删除成功";
        public static final String TASK_DELETE_FAIL = "任务删除失败";
        public static final String TASK_EXECUTE_SUCCESS = "任务执行成功";
        public static final String TASK_EXECUTE_FAIL = "任务执行失败";
        public static final String TASK_STOP_SUCCESS = "任务停止成功";
        public static final String TASK_STOP_FAIL = "任务停止失败";
    }

    public static class File {
        public static final String FILE_UPLOAD_SUCCESS = "文件上传成功";
        public static final String FILE_UPLOAD_FAIL = "文件上传失败";
        public static final String FILE_DOWNLOAD_SUCCESS = "文件下载成功";
        public static final String FILE_DOWNLOAD_FAIL = "文件下载失败";
        public static final String FILE_DELETE_SUCCESS = "文件删除成功";
        public static final String FILE_DELETE_FAIL = "文件删除失败";
    }

    public static class Data {
        public static final String DATA_IMPORT_SUCCESS = "数据导入成功";
        public static final String DATA_IMPORT_FAIL = "数据导入失败";
        public static final String DATA_EXPORT_SUCCESS = "数据导出成功";
        public static final String DATA_EXPORT_FAIL = "数据导出失败";
    }

    public static class Config {
        public static final String CONFIG_SAVE_SUCCESS = "配置保存成功";
        public static final String CONFIG_SAVE_FAIL = "配置保存失败";
        public static final String CONFIG_RESET_SUCCESS = "配置重置成功";
        public static final String CONFIG_RESET_FAIL = "配置重置失败";
    }

    public static class Cache {
        public static final String CACHE_CLEAR_SUCCESS = "缓存清理成功";
        public static final String CACHE_CLEAR_FAIL = "缓存清理失败";
        public static final String CACHE_REFRESH_SUCCESS = "缓存刷新成功";
        public static final String CACHE_REFRESH_FAIL = "缓存刷新失败";
    }

    public static class Message {
        public static final String MESSAGE_CREATE_SUCCESS = "消息创建成功";
        public static final String MESSAGE_CREATE_FAIL = "消息创建失败";
        public static final String MESSAGE_UPDATE_SUCCESS = "消息更新成功";
        public static final String MESSAGE_UPDATE_FAIL = "消息更新失败";
        public static final String MESSAGE_DELETE_SUCCESS = "消息删除成功";
        public static final String MESSAGE_DELETE_FAIL = "消息删除失败";
    }

    public static class Factory {
        public static final String LLM_PROVIDER_EMPTY = "厂商名称不能为空";
        public static final String LLM_PROVIDER_NOT_SUPPORTED = "不支持的厂商: ";
        public static final String SMS_PROVIDER_EMPTY = "SMS厂商名称不能为空";
        public static final String SMS_PROVIDER_NOT_SUPPORTED = "不支持的SMS厂商: ";
        public static final String OSS_PROVIDER_EMPTY = "OSS厂商名称不能为空";
        public static final String OSS_PROVIDER_NOT_SUPPORTED = "不支持的OSS厂商: ";
        public static final String EMAIL_PROVIDER_EMPTY = "Email厂商名称不能为空";
        public static final String EMAIL_PROVIDER_NOT_SUPPORTED = "不支持的Email厂商: ";
        public static final String UNKNOWN_PROVIDER = "未知";
    }

    public static class AiChat {
        public static final String AI_CHAT_CONTENT_EMPTY = "对话内容不能为空";
    }


    public static class RolePermission {
        public static final String ROLE_PERMISSION_CREATE_SUCCESS = "新增角色权限关联成功";
        public static final String ROLE_PERMISSION_CREATE_FAIL = "新增角色权限关联失败";
        public static final String ROLE_PERMISSION_UPDATE_SUCCESS = "更新角色权限关联成功";
        public static final String ROLE_PERMISSION_UPDATE_FAIL = "更新角色权限关联失败";
        public static final String ROLE_PERMISSION_DELETE_SUCCESS = "删除角色权限关联成功";
        public static final String ROLE_PERMISSION_DELETE_FAIL = "删除角色权限关联失败";
        public static final String ROLE_PERMISSION_ASSIGN_SUCCESS = "分配权限成功";
        public static final String ROLE_PERMISSION_ASSIGN_FAIL = "分配权限失败";
        public static final String ROLE_PERMISSION_REMOVE_SUCCESS = "移除角色权限成功";
        public static final String ROLE_PERMISSION_REMOVE_FAIL = "移除角色权限失败";
        public static final String ROLE_PERMISSION_RELATION_CREATE_FAIL = "新增角色权限关联失败";
        public static final String ROLE_PERMISSION_RELATION_UPDATE_FAIL = "更新角色权限关联失败";
        public static final String ROLE_PERMISSION_RELATION_DELETE_FAIL = "删除角色权限关联失败";
        public static final String ROLE_PERMISSION_ASSIGN_SUCCESS_MSG = "角色权限分配成功";
        public static final String ROLE_PERMISSION_ASSIGN_FAIL_MSG = "角色权限分配失败";
    }

    public static class RoleMenu {
        public static final String ROLE_MENU_RELATION_CREATE_FAIL = "新增角色菜单关联失败";
        public static final String ROLE_MENU_RELATION_UPDATE_FAIL = "更新角色菜单关联失败";
        public static final String ROLE_MENU_RELATION_DELETE_FAIL = "删除角色菜单关联失败";
        public static final String ROLE_MENU_CREATE_SUCCESS = "新增角色菜单关联成功";
        public static final String ROLE_MENU_CREATE_FAIL = "新增角色菜单关联失败";
        public static final String ROLE_MENU_UPDATE_SUCCESS = "更新角色菜单关联成功";
        public static final String ROLE_MENU_UPDATE_FAIL = "更新角色菜单关联失败";
        public static final String ROLE_MENU_DELETE_SUCCESS = "删除角色菜单关联成功";
        public static final String ROLE_MENU_DELETE_FAIL = "删除角色菜单关联失败";
        public static final String ROLE_MENU_ASSIGN_SUCCESS = "分配菜单成功";
        public static final String ROLE_MENU_ASSIGN_FAIL = "分配菜单失败";
        public static final String ROLE_MENU_REMOVE_SUCCESS = "移除角色菜单成功";
        public static final String ROLE_MENU_REMOVE_FAIL = "移除角色菜单失败";
        public static final String ROLE_MENU_ASSIGN_SUCCESS_MSG = "角色菜单分配成功";
        public static final String ROLE_MENU_ASSIGN_FAIL_MSG = "角色菜单分配失败";
    }

    public static class UserRole {
        public static final String USER_ROLE_CREATE_SUCCESS = "新增用户角色关联成功";
        public static final String USER_ROLE_CREATE_FAIL = "新增用户角色关联失败";
        public static final String USER_ROLE_UPDATE_SUCCESS = "更新用户角色关联成功";
        public static final String USER_ROLE_UPDATE_FAIL = "更新用户角色关联失败";
        public static final String USER_ROLE_DELETE_SUCCESS = "删除用户角色关联成功";
        public static final String USER_ROLE_DELETE_FAIL = "删除用户角色关联失败";
        public static final String USER_ROLE_ASSIGN_SUCCESS = "分配角色成功";
        public static final String USER_ROLE_ASSIGN_FAIL = "分配角色失败";
        public static final String USER_ROLE_REMOVE_SUCCESS = "移除用户角色成功";
        public static final String USER_ROLE_REMOVE_FAIL = "移除用户角色失败";
        public static final String USER_ROLE_RELATION_CREATE_FAIL = "新增用户角色关联失败";
        public static final String USER_ROLE_RELATION_UPDATE_FAIL = "更新用户角色关联失败";
        public static final String USER_ROLE_RELATION_DELETE_FAIL = "删除用户角色关联失败";
    }


    public static class WorkflowMessage {
        public static final String PROCESS_DEFINITION_KEY_EMPTY = "流程定义Key不能为空";
        public static final String PROCESS_DEFINITION_ID_EMPTY = "流程定义ID不能为空";
        public static final String START_PROCESS_FAILED = "启动流程实例失败";
        public static final String TASK_NOT_EXIST_PREFIX = "任务不存在，任务ID: ";
        public static final String COMPLETE_TASK_FAILED = "完成任务失败";
        public static final String TASK_ID_EMPTY = "任务ID不能为空";
        public static final String TASK_CLAIM_USER_EMPTY = "认领用户不能为空";
        public static final String QUERY_USER_TASKS_FAILED = "查询用户任务失败";
        public static final String QUERY_CANDIDATE_TASKS_FAILED = "查询候选任务失败";
        public static final String PROCESS_FILE_EMPTY = "流程文件不能为空";
        public static final String DEPLOY_PROCESS_FAILED = "部署流程失败";
        public static final String UPDATE_PROCESS_DEFINITION_FAILED = "更新流程定义失败";
        public static final String DELETE_PROCESS_DEFINITION_FAILED = "删除流程定义失败";
        public static final String PROCESS_DEFINITION_NOT_EXIST = "流程定义不存在";
        public static final String PROCESS_DEFINITION_RESOURCE_NOT_EXIST = "流程定义资源不存在";
        public static final String GET_DEFINITION_XML_FAILED = "获取流程定义XML失败";
        public static final String PROCESS_DEFINITION_DIAGRAM_NOT_EXIST = "流程定义图片不存在";
        public static final String GET_DEFINITION_DIAGRAM_FAILED = "获取流程定义图失败";
        public static final String PROCESS_INSTANCE_NOT_EXIST = "流程实例不存在";
        public static final String QUERY_PROCESS_INSTANCE_FAILED = "查询流程实例失败";
        public static final String QUERY_PROCESS_INSTANCES_FAILED = "查询流程实例列表失败";
        public static final String DELETE_PROCESS_INSTANCE_FAILED = "删除流程实例失败";
        public static final String PROCESS_INSTANCE_ID_EMPTY = "流程实例ID不能为空";
        public static final String PROCESS_ENDED_CHECK_FAILED = "判断流程是否结束失败";
        public static final String TARGET_ACTIVITY_ID_EMPTY = "目标节点ID不能为空";
        public static final String JUMP_TASK_FAILED = "跳转任务失败";
        public static final String JUMP_TASK_NEED_IMPLEMENT = "跳转功能需要根据具体业务需求实现，任务ID: {}, 目标节点: {}";
        public static final String TASK_CLAIM_FAILED = "认领任务失败";
        public static final String TASK_UNCLAIM_FAILED = "取消认领任务失败";
        public static final String END_PROCESS_FAILED = "结束流程失败";
    }

    private ResponseMessage() {
        // 工具类，禁止实例化
    }

    /** AgentScope 配置、资源管理和执行相关消息。 */
    public static final class Agent {
        public static final String MEMORY_USER_NOT_FOUND = "画像用户不存在或已删除";
        public static final String MEMORY_SCHEMA_CHANGE = "已有画像字段不可移除或更改类型";
        public static final String MEMORY_CHANGED = "记忆、策略或授权已更新，请刷新后重试";
        public static final String MEMORY_VALUE_INVALID = "画像字段或字段值不符合策略";
        public static final String SCHEDULE_NOT_FOUND = "定时任务不存在或无权访问";
        public static final String SCHEDULE_TIME_INVALID = "请选择未来的执行时间或有效的下一次触发时间";
        public static final String SCHEDULE_CRON_INVALID = "时区或 Cron 无效，秒位必须为 0，最小触发间隔为一分钟";
        public static final String SCHEDULE_BUSY = "任务正在执行，请结束后再编辑或删除";
        public static final String SCHEDULE_PERMISSION_DENIED = "任务所有者已失去定时执行或智能体调用权限";
        public static final String SCHEDULE_PROJECT_TOOL_UNSUPPORTED = "定时任务暂不支持依赖用户登录令牌的项目 API 工具";
        public static final String SCHEDULE_OVERLAP = "上一轮尚未结束，本轮已跳过";
        public static final String SCHEDULE_MISFIRE = "已错过周期执行时间，本轮已跳过";
        public static final String SCHEDULE_START_FAILED = "智能体定时调度启动失败";
        public static final String RELEASE_AGENT_MISMATCH = "发布版本不属于当前智能体";
        public static final String FILE_SESSION_LIMIT = "当前会话文件总量达到 100MiB，请移除未使用的附件或新建会话";
        public static final String FILE_INVALID = "文件无效，单个文件及本轮附件总量不能超过 20MiB";
        public static final String FILE_NOT_FOUND = "文件不存在或不属于当前会话";
        public static final String FILE_STORAGE_FAILED = "文件保存失败";
        public static final String FILE_REQUIRES_SANDBOX = "当前会话未开启沙箱，仅可直接读取 UTF-8 短文本、文本型 PDF、DOCX 和视觉模型支持的图片";
        public static final String FILE_DOCUMENT_INVALID = "请上传有可提取正文的普通 PDF 或 DOCX，不支持加密文档、宏或纯扫描件";
        public static final String FILE_DOCUMENT_TOO_LARGE = "直读文档限 2 MiB，正文限 64 KiB，PDF 最多 30 页，DOCX 解压限 8 MiB 和 256 项";
        public static final String FILE_VISION_REQUIRED = "当前模型未开启视觉能力，无法直接查看图片";
        public static final String FILE_TEXT_INVALID = "直接阅读的文本需要 UTF-8 编码，单份最多 64 KiB";
        public static final String FILE_IMAGE_INVALID = "请选择有效的 PNG 或 JPEG 图片，单张最多 5 MiB、1600 万像素";
        public static final String SANDBOX_IMAGE_INVALID = "无法读取图片，请检查工作区相对路径、权限、格式和大小";
        public static final String FILE_IN_USE = "文件已用于对话，无法删除";
        public static final String RECOVERY_NOT_ALLOWED = "本轮仍在运行或已成功，无法创建重试会话";
        private Agent() {
        }

        public static final String SECRET_KEY_ID_INVALID = "加密密钥标识不合法";
        public static final String SECRET_KEY_VERSION_MISSING = "缺少历史解密密钥，请检查密钥版本配置";
        public static final String SECRET_ROTATION_FAILED = "凭据轮换失败，数据已回滚";
        public static final String QUOTA_EXCEEDED = "今日模型调用额度已用完";
        public static final String QUOTA_UPDATE_FAILED = "更新模型调用额度失败";
        public static final String CANCEL_NOT_RUNNING = "任务已结束或不存在";
        public static final String RUN_INTERRUPTED = "执行节点失去心跳，任务已中断";
        public static final String SCHEMA_LEGACY_DATA_PENDING = "检测到尚未迁移的旧 AgentScope 数据，请先执行历史数据迁移";
        public static final String EXECUTION_TIMED_OUT = "执行超时，任务已停止";
        public static final String SCHEMA_MIGRATION_FAILED = "智能体数据库升级失败，请检查迁移日志";
        public static final String SCHEMA_CHECKSUM_MISMATCH = "已执行的数据库迁移内容发生变化";
        public static final String SCHEMA_LOCK_FAILED = "获取数据库升级锁失败";
        public static final String MODEL_PROVIDER_PROTOCOL_MISMATCH = "供应商与协议不匹配";
        public static final String MODEL_OPENAI_PROTOCOL_REQUIRED = "该供应商应使用 OpenAI 兼容协议";
        public static final String MODEL_RESPONSES_PROVIDER_UNSUPPORTED = "当前仅为 GPT 开放 Responses 协议";
        public static final String MODEL_API_KEY_REQUIRED = "请填写 API Key";
        public static final String MODEL_FALLBACK_DUPLICATE = "兜底模型必须与主模型不同";
        public static final String MODEL_PRICE_PAIR_REQUIRED = "请同时填写输入和输出单价";
        public static final String MODEL_DISABLED = "模型配置已禁用";
        public static final String MODEL_NOT_FOUND = "模型配置不存在";
        public static final String MODEL_CREATE_FAILED = "创建模型配置失败";
        public static final String MODEL_CREATE_CLIENT_FAILED = "模型客户端创建失败，请检查模型配置";
        public static final String MODEL_INVOKE_FAILED = "模型调用失败，请检查模型连接配置";
        public static final String CAPABILITY_NOT_FOUND = "能力不存在";
        public static final String CAPABILITY_IDENTITY_IMMUTABLE = "能力类型和编码创建后不能修改";
        public static final String CAPABILITY_CREATE_FAILED = "创建资源失败";
        public static final String CAPABILITY_BINDING_INVALID = "绑定能力类型错误或已禁用：%s";
        public static final String RESOURCE_TYPE_MISMATCH = "资源类型不匹配";
        public static final String RESOURCE_DETAIL_NOT_FOUND = "资源明细不存在";
        public static final String RESOURCE_DETAIL_MISSING = "资源明细不存在：%s";
        public static final String RESOURCE_DETAIL_SAVE_FAILED = "资源明细不存在或保存失败";
        public static final String SKILL_VERSION_MISSING = "技能或指定版本不存在";
        public static final String SKILL_VERSION_STALE = "技能已经更新，请刷新后重试";
        public static final String SKILL_SOURCE_MISSING = "没有可核对的 GitHub 来源，或原技能目录已移动";
        public static final String DRAFT_STALE = "智能体草稿已更新，请刷新后重新编辑";
        public static final String RELEASE_STALE = "正式版本已变化，请刷新后重新确认";
        public static final String RELEASE_SKILL_NOT_BOUND = "正式版本未直接挂载该技能，请先完整发布智能体";
        public static final String RELEASE_SKILL_EXTRA_TOOL = "此技能需要正式版本未授权的工具，请核对后完整发布智能体";
        public static final String RELEASE_UNCHANGED = "与正式版本完全相同，无需重复发布";
        public static final String SKILL_CONTENT_REQUIRED = "请填写 Skill 内容";
        public static final String SKILL_CONTENT_TOO_LONG = "Skill 内容过长";
        public static final String SKILL_RESOURCES_TOO_MANY = "每个 Skill 最多 500 个资源";
        public static final String SKILL_RESOURCES_TOO_LARGE = "单个 Skill 的资源内容总量不能超过 20MB";
        public static final String SKILL_RESOURCE_CONTENT_TOO_LONG = "资源内容过长";
        public static final String SKILL_TOOL_BINDING_INVALID = "Skill 只能关联 Tool";
        public static final String SKILL_RESOURCE_PATH_INVALID = "资源路径必须是安全的相对文件路径";
        public static final String TOOL_CODE_RESERVED = "工具编码与内置能力名称冲突";
        public static final String TOOL_EXECUTION_CONFIG_REQUIRED = "请配置工具执行方式";
        public static final String TOOL_INPUT_SCHEMA_OBJECT_REQUIRED = "工具参数必须是 object JSON Schema";
        public static final String TOOL_SCRIPT_REQUIRED = "请填写脚本命令";
        public static final String TOOL_HTTP_METHOD_UNSUPPORTED = "不支持的 HTTP 方法";
        public static final String TOOL_SCRIPT_REQUIRES_SANDBOX = "脚本工具需要启用沙箱并选择模板";
        public static final String TOOL_SANDBOX_UNAVAILABLE = "该 Agent 未配置沙箱执行能力";
        public static final String TOOL_PROJECT_PERMISSION_DENIED = "调用者没有项目接口所需权限";
        public static final String TOOL_PROJECT_PATH_INVALID = "项目接口必须是以 / 开头的相对路径";
        public static final String TOOL_PROJECT_PERMISSION_REQUIRED = "项目接口必须指定权限码";
        public static final String TOOL_EXECUTION_FAILED = "工具执行失败，请检查工具配置";
        public static final String KNOWLEDGE_LOCAL_REQUIRED = "请选择本地文档知识库";
        public static final String KNOWLEDGE_KIND_IMMUTABLE = "知识库类型创建后不可修改";
        public static final String KNOWLEDGE_DOCUMENT_INVALID = "请填写有效的文档名称和正文";
        public static final String KNOWLEDGE_DOCUMENT_LIMIT = "每个知识库最多保存100篇文档";
        public static final String KNOWLEDGE_DUPLICATE_DOCUMENT = "知识库中已存在同名文档";
        public static final String KNOWLEDGE_SOURCE_MISSING = "原件不存在，手工编辑后不再保留导入原件";
        public static final String KNOWLEDGE_DOCUMENT_NOT_FOUND = "文档不存在";
        public static final String KNOWLEDGE_FILE_INVALID = "请选择不超过 2 MiB 的 PDF、DOCX、Excel 或 UTF-8 的 CSV、TXT、Markdown 文件";
        public static final String KNOWLEDGE_SHEET_INVALID = "请使用无加密和宏的普通 Excel，最多 32 张表、50000 个单元格，正文限 20 万字";
        public static final String KNOWLEDGE_SCOPE_INVALID = "请检查所选本地库、文档范围、返回条数和最低得分";
        public static final String KNOWLEDGE_UNAVAILABLE = "所挂载的本地知识库均不可用";
        public static final String KNOWLEDGE_SEARCH_INVALID = "请输入有效的检索问题";
        public static final String CONFIRM_TOOLS_INVALID = "请选择已挂载的工具或使用 * 确认全部工具";
        public static final String HUMAN_REQUIRED = "此操作需要人工确认，请使用可交互的后台任务";
        public static final String HUMAN_INVALID = "请按待办类型提供有效答复";
        public static final String HUMAN_CLOSED = "待办已处理、已过期或任务已结束";
        public static final String HUMAN_REJECTED = "用户已拒绝，本轮工具调用已停止";
        public static final String HUMAN_TIMEOUT = "等待用户答复超时，本轮工具调用已停止";
        public static final String KNOWLEDGE_HTTP_REQUIRED = "知识库仅支持本地文档或 HTTP 检索接口";
        public static final String MCP_CONFIG_REQUIRED = "请配置 MCP";
        public static final String MCP_ALLOWED_TOOLS_REQUIRED = "请明确填写允许调用的 MCP 工具名";
        public static final String SKILL_NOT_BOUND = "所选技能未绑定当前会话版本、重复或已不可用";
        public static final String PLAN_INCOMPLETE = "计划尚未完成，请检查任务清单后继续";
        public static final String PLAN_UNAVAILABLE = "只能继续本会话最后一次中断且有未完成步骤的计划";
        public static final String MISSING_ARTIFACT = "未交付要求的文件类型";
        public static final String MISSING_CITATION = "回复缺少本轮检索到的有效知识库引用";
        public static final String REVIEW_FAILED = "回复未通过自检，请查看执行记录";
        public static final String CHECK_PLAN_CONFIG = "计划验收需开启计划模式，文件验收需开启沙箱，引用验收需启用本地多库检索，自检仅支持文本输出";
        public static final String MCP_CONNECT_FAILED = "MCP 连接失败";
        public static final String MCP_HEADER_REENTER = "MCP 服务地址已变更或原请求头不存在，请重新填写凭据";
        public static final String MCP_SIGNATURE_REQUIRED = "请重新测试 MCP 连接并勾选工具，签名必须覆盖全部已选工具";
        public static final String MCP_SIGNATURE_CHANGED = "MCP 工具参数已变更，请重新确认后发布：%s";
        public static final String MCP_DIRECTORY_INVALID = "MCP 工具目录格式无效或超出大小限制";
        public static final String MCP_TOOL_NOT_FOUND = "MCP 配置包含不存在的工具：%s";
        public static final String SANDBOX_WORKSPACE_UPLOAD_FAILED = "沙箱工作区文件上传失败";
        public static final String SANDBOX_TEMPLATE_REQUIRED = "请填写沙箱模板 ID 或镜像名称";
        public static final String SANDBOX_TEMPLATE_NOT_SELECTED = "请选择沙箱模板";
        public static final String SANDBOX_ARCHIVE_INVALID = "持久目录只允许普通文件和目录，最多 256 项、归档不超过 8 MiB";
        public static final String SANDBOX_STORAGE_FAILED = "持久目录同步失败，请检查存储配置、文件类型和容量";
        public static final String SANDBOX_STORAGE_IDLE = "已配置持久目录的连接请将会话空闲保留时间设为 0";
        public static final String E2B_NOT_CONFIGURED = "请检查 E2B 连接的密钥、服务地址和域名";
        public static final String SANDBOX_CONNECTION_NOT_CONFIGURED = "请检查沙箱连接是否已配置并启用";
        public static final String SANDBOX_RELEASE_TEMPLATE_MISSING = "发布版本没有沙箱模板";
        public static final String AGENT_NOT_FOUND = "智能体不存在";
        public static final String AGENT_CREATE_FAILED = "创建智能体失败";
        public static final String AGENT_CODE_IMMUTABLE = "Agent code 创建后不可修改";
        public static final String AGENT_NOT_PUBLISHED = "智能体尚未发布";
        public static final String AGENT_RELEASE_DISABLED = "智能体发布版本已禁用";
        public static final String AGENT_OUTPUT_SCHEMA_REQUIRED = "请填写 object 类型的输出 JSON Schema";
        public static final String AGENT_ENVIRONMENT_KEY_INVALID = "环境变量名只能包含字母、数字和下划线，且不能以数字开头";
        public static final String AGENT_CHILD_SELF_REFERENCE = "不能关联自身";
        public static final String AGENT_CHILD_DISABLED = "子智能体已禁用";
        public static final String AGENT_CHILD_RELEASE_DISABLED = "子智能体发布版本已禁用";
        public static final String AGENT_CHILD_DEPTH_EXCEEDED = "父子智能体层级最多 5 层";
        public static final String AGENT_CHILD_CYCLE = "父子智能体存在循环关联";
        public static final String AGENT_CHILD_EXECUTION_FAILED = "子智能体执行失败，请检查执行记录";
        public static final String RELEASE_CREATE_FAILED = "创建发布版本失败";
        public static final String RELEASE_RESOURCE_READ_ONLY = "发布资源只读";
        public static final String GENERATION_RESERVED_PARAMETER = "扩展参数不能覆盖模型、消息、工具或输出协议";
        public static final String ENDPOINT_INVALID = "请输入有效 HTTP(S) 地址，不允许内嵌认证信息";
        public static final String HEADER_OR_ENVIRONMENT_KEY_INVALID = "环境变量或请求头名称不合法";
        public static final String EXECUTION_CAPACITY_EXCEEDED = "当前执行任务较多，请稍后重试";
        public static final String EXECUTION_SESSION_ID_INVALID = "会话编码仅允许字母、数字、下划线和连字符";
        public static final String EXECUTION_SESSION_BUSY = "当前会话正在执行，请等待完成后再次调用";
        public static final String EXECUTION_FAILED = "本次执行未能完成，请稍后重试";
        public static final String EXECUTION_CANCELLED = "执行已取消";
        public static final String EXECUTION_MAX_ROUNDS_EXCEEDED = "智能体达到最大执行轮次";
        public static final String REPEAT_THRESHOLDS_INVALID = "重复停止次数应大于提醒次数";
        public static final String LIMIT_PRICE_REQUIRED = "开启费用预算时，请先为父子智能体的主模型和备用模型配置输入与输出单价";
        public static final String LIMIT_TOKENS = "本次父子智能体调用已达到 Token 预算";
        public static final String LIMIT_COST = "本次父子智能体调用已达到费用预算";
        public static final String LIMIT_DAILY_COST = "该用户今日调用此智能体已达到费用预算";
        public static final String LIMIT_USAGE_UNKNOWN = "模型未返回完整的计费用量，无法继续核对执行预算";
        public static final String LIMIT_TOOLS = "本次调用已达到工具总次数或单工具次数上限";
        public static final String LIMIT_REPEAT = "工具重复执行且未取得进展，已停止本次任务";
        public static final String LIMIT_SANDBOX = "本次任务已达到沙箱工具执行时间上限";
        public static final String EXECUTION_MODEL_BUDGET_EXCEEDED = "本次父子智能体调用已超过模型请求总预算";
        public static final String EXECUTION_WORKSPACE_CREATE_FAILED = "无法创建运行工作区";
        public static final String SKILL_IMPORT_LIMIT = "压缩包最大20MiB，解压后最大50MiB，最多2000个文件、50个技能；请拆分后导入";
        public static final String SKILL_IMPORT_PATH = "压缩包或子目录含非法、重复的资源路径";
        public static final String SKILL_IMPORT_ARCHIVE = "技能压缩包损坏、元数据无效或包含链接及不支持的文件类型";
        public static final String SKILL_IMPORT_FORMAT = "仅支持ZIP、tar.gz和tgz压缩包";
        public static final String SKILL_IMPORT_NOT_FOUND = "指定目录中未找到SKILL.md，请检查压缩包或GitHub子目录";
        public static final String SKILL_IMPORT_METADATA = "SKILL.md元数据无效，请检查name、description及YAML格式";
        public static final String SKILL_IMPORT_BINARY = "当前技能资源仅支持UTF-8文本，请移除二进制附件或转换后导入";
        public static final String SKILL_IMPORT_GITHUB_URL = "请填写公开GitHub仓库或tree目录的HTTPS地址；子目录不能含相对跳转";
        public static final String SKILL_IMPORT_DOWNLOAD = "GitHub归档下载失败，请检查仓库可访问性、分支、限流和网络连接后重试";
        public static final String SKILL_IMPORT_DUPLICATE = "导入列表存在重复编码，请修改编码后重试";
        public static final String SESSION_NOT_FOUND = "会话不存在或无权访问";
        public static final String CONTEXT_TOO_LARGE = "输入超出模型可用上下文，请缩短输入或调整模型输出上限";
        public static final String SANDBOX_RENEW_FAILED = "沙箱续期失败";
        public static final String SANDBOX_PROVIDER_UNKNOWN = "沙箱连接不存在或引擎未注册";
        public static final String SANDBOX_TARGET_INVALID = "沙箱地址、域名或镜像未获服务端授权";
        public static final String SANDBOX_OPTIONS_INVALID = "当前引擎不支持空闲复用或自动续期";
        public static final String SANDBOX_CONNECTION_CONFLICT = "连接编码已占用或配置已变更，请刷新后重试";
        public static final String SANDBOX_CONNECTION_FAILED = "沙箱连接失败，请检查服务地址、凭据及运行环境";
        public static final String SANDBOX_NOT_IDLE = "沙箱已释放或仍在执行，无法手动回收";
        public static final String SANDBOX_RELEASE_FAILED = "沙箱释放失败，请稍后重试";
        public static final String JOB_SESSION_EXPIRED = "排队期间登录或调用授权已失效，请重新登录后发起任务";
        public static final String JOB_QUEUE_FULL = "等待执行的任务过多，请稍后重试";
        public static final String EVENT_UNBOUND = "未启用该业务事件或智能体尚未发布";
        public static final String EVENT_CONFLICT = "该事件名已被占用或配置发生变化，请刷新后重试";
        public static final String EVENT_WEBHOOK_INVALID = "请填写公网 HTTPS 地址，不含凭据、查询参数或片段，并提供至少 32 字符的新签名密钥";
        public static final String EVENT_RETRY_REJECTED = "只能重投当前有效配置下的失败通知";
        public static final String JOB_EXPIRED = "排队超时，请重新发起任务";
        public static final String JOB_OUTPUT_INVALID = "智能体输出与目标类型不匹配";
        public static final String REQUEST_CONFLICT = "请求标识已用于其他输入";
        public static final String INVALID_INVOCATION = "智能体调用参数无效";
        public static final String CALL_FORBIDDEN = "未授权调用该智能体";
        public static final String RUN_NOT_FOUND = "执行记录不存在";
        public static final String RUN_STATE_READ_FAILED = "暂时无法读取任务状态，请稍后重试";
        public static final String RUN_CREATE_FAILED = "创建执行记录失败";
        public static final String MODEL_CALL_RECORD_FAILED = "写入模型调用记录失败";
        public static final String SCHEMA_CONTENT_MISMATCH = "内容不符合配置的 JSON Schema";
        public static final String SCHEMA_LOCAL_REFERENCES_ONLY = "JSON Schema 只允许内部引用";
        public static final String SCHEMA_INVALID = "JSON Schema 配置不合法";
        public static final String SCHEMA_OUTPUT_MISMATCH = "智能体输出不符合 JSON Schema";
        public static final String SCHEMA_OUTPUT_SERIALIZATION_FAILED = "结构化结果无法序列化";
        public static final String CONFIG_SERIALIZATION_FAILED = "配置无法序列化";
        public static final String CONFIG_CORRUPTED = "配置格式损坏";
        public static final String CONFIG_RESOURCE_LIST_CORRUPTED = "资源列表格式损坏";
        public static final String CONFIG_RESOURCE_PARAMETERS_CORRUPTED = "资源参数格式损坏";
        public static final String API_CONVERSION_FAILED = "智能体接口数据转换失败";
        public static final String SECRET_CIPHERTEXT_SUBMISSION_FORBIDDEN = "不能直接提交密文";
        public static final String SECRET_CIPHERTEXT_INVALID = "敏感配置不是有效密文";
        public static final String SECRET_ENCRYPTION_FAILED = "敏感配置加密失败";
        public static final String SECRET_DECRYPTION_FAILED = "敏感配置解密失败，请检查加密主密钥";
        public static final String SECRET_MASTER_KEY_INVALID = "请配置 AI_CONFIG_ENCRYPTION_KEY：Base64 编码的 32 字节主密钥";
        public static final String SUPER_ADMIN_REQUIRED = "仅超级管理员可以使用智能体控制台";
        public static final String PERMISSION_DENIED = "没有使用该功能的权限";
        public static final String LOGIN_REQUIRED = "请先登录";
        public static final String IDENTITY_OR_VERSION_EXISTS = "编码或发布版本已存在，请刷新后重试";
        public static final String REQUEST_INVALID = "请检查必填项、编码格式及参数范围";
        public static final String OPERATION_FAILED = "操作失败，请检查模型、能力及运行环境配置";
        public static final String INVOKE_SUCCESS = "调用成功";
        public static final String ID_REQUIRED = "ID不能为空";
        public static final String ID_INVALID = "ID必须为正数";
    }
}
