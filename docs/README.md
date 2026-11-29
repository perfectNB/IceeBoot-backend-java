# 后端开发文档

先按[安装与首次运行](../README.md)连接专用开发库、Redis 和模型连接，发布一个纯文本智能体。做功能开发时，按用户正在执行的操作查下表。

| 开发任务 | 契约与验证 |
| --- | --- |
| 打开会话或切换发布版本 | [会话与数据库上下文](agent-conversations.md)说明会话归属、消息分页和发布快照 |
| 推送增量、查看运行阶段、测量首字 | [流式调用](agent-streaming.md)和[运行工作台](agent-workbench.md)说明 SSE、附件、工作区与取消行为 |
| 保存用户偏好、纠正、遗忘、管理关联实体 | [长期记忆](agent-memory.md)包含范围、来源、审核、保留期、知识晋升及召回 |
| 导入技能或注册定时运行 | [技能导入](skill-import.md)和[定时任务](agent-schedules.md)包含请求边界、幂等与失败处理 |
| 接入支付渠道 | [支付渠道](payment-channels.md)说明配置、通知和发放 |
| 测量近 24 小时的运行耗时 | [MySQL 8 查询](sql/agent-latency.sql)输出样本数、P50 和 P95；在同一连接设置 `@agent_code` |

![管理员核对用户画像和关联实体](screenshots/user-entities.png)

带日期的文档保留对应升级时的实现与迁移记录。新部署从根目录 README 开始，升级已有数据库时以当前分支的迁移目录和数据库历史表为准。[迁移脚本](../src/main/resources/db/agent) · [开发约定](../AGENTS.md)

[完整项目手册](handbook/README.md)随代码提供数据库、菜单授权、沙箱、工作流和支付的操作图。此目录收录[独立手册仓库](https://gitee.com/woshinibaba438cnmlgb/iceeboot-document)的 Markdown 页面和引用的图片。更新独立手册时同步对应文件即可。
