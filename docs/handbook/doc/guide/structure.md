# 从一次请求读懂前后端

以打开「智能体 → 配置」为例。浏览器根据当前账号的菜单找到页面，页面通过业务 API 请求草稿和已绑定能力。Controller 验证身份、动态权限及 DTO，Service 读取资源并组装结果。保存草稿会更新定义；发布操作另外生成版本，正在使用旧版的会话保留其版本。

| 位置（相对各自仓库） | 职责 | 修改示例 |
| --- | --- | --- |
| 前端 `src/pages/admin`、`src/components` | 页面和共享控件 | 配置表单、列表筛选、权限按钮 |
| `src/router`、`src/stores` | 菜单组件解析、导航、账号与权限 | 新增页面后检查菜单组件名 |
| `src/api`、`src/types`、`src/mock` | 联调请求、数据契约与演示实现 | 一个筛选条件在真实和 Mock 列表都生效 |
| 后端 `framework/controller`、`dto`、`query`、`vo` | HTTP 入口、写请求、查询和响应 | 接口用请求对象接收参数，用 VO 输出数据 |
| `framework/service`、`entity`、`mapper` | 事务与业务规则、DO 和数据访问 | 资源归属和有效状态在服务端检查 |
| `framework/service/agent`、`config/agent` | 定义与发布、运行时、记忆、调度、沙箱供应商与运行配置 | 新沙箱注册为有唯一名称的 Spring Bean |
| `common`、`config` | 公共响应、异常、鉴权与技术配置 | 复用异常消息常量及现有权限注解 |
| `src/main/resources/db/agent` | 已版本化的结构和权限脚本 | 添加迁移，登记到 MigrationCatalog，再在开发库验证 |

**新增业务功能的顺序。** 先列出角色和用户操作，确定 HTTP 方法、路径、输入、响应、归属和权限码。然后实现数据库迁移、后端服务与页面，最后补菜单、角色关联和 Mock。新页面的后端接口可从 Swagger 查到，前端路由还需要后端菜单记录。

源码入口分列于[前端页面](https://github.com/perfectNB/IceeBoot-frontend-vue/blob/master/src/pages)、[后端业务分层](https://github.com/perfectNB/IceeBoot-backend-java/blob/master/src/main/java/com/iceeboot/framework)和[迁移清单](https://github.com/perfectNB/IceeBoot-backend-java/blob/master/src/main/java/com/iceeboot/framework/service/database/MigrationCatalog.java)。

## 联调会话数据

实时消息通过 SSE 返回，重新打开会话通过消息列表恢复。前端在 `AgentConversation.vue` 按运行 ID 合并显示；后端会话接口按登录用户、智能体和会话限定数据范围。编写回归用例时分别覆盖实时、重载、切换用户以及后台任务状态改变。[前端开发与联调](https://github.com/perfectNB/IceeBoot-frontend-vue/blob/master/docs/development.md) · [后端会话契约](https://github.com/perfectNB/IceeBoot-backend-java/blob/master/docs/agent-conversations.md)
