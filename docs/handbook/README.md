# IceeBoot 使用手册

**简体中文** · [English](README.en.md)

IceeBoot 把 Vue 管理台和 Java 服务放在两个仓库里。用户从同一个工作台办理审批、收取消息或使用业务页面；开发者在后端管理账号、接口授权、模型连接、智能体执行环境和支付渠道。第一次接触项目，可以先用演示账号体验界面，再连接自己的开发库。

![管理台工作台和导航](static/img/console/dashboard.png)

| 你想完成的事 | 从哪里开始 | 做完后检查什么 |
| --- | --- | --- |
| 运行演示或连接真实服务 | [快速启动](doc/guide/quickstart.md) · [数据库与环境](environment.md) | 演示账号能进工作台；真实账号能读到自己的菜单 |
| 给普通角色开一个新页面 | [菜单与权限，含 AI 任务示例](doc/auth/permission.md) | 角色看得到页面，能查列表，越权请求会被拒绝 |
| 发布第一个可调用的智能体 | [模型与能力](doc/ai/overview.md) · [沙箱与模板](doc/ai/sandbox.md) | 新会话产生回答，执行记录中能查到运行 ID |
| 让智能体记住偏好或按时工作 | [长期记忆](doc/ai/memory.md) · [调度、用量与执行记录](doc/ai/operations.md) | 新会话按授权读取字段，触发记录关联到实际运行 |
| 从草稿到办结一笔申请 | [审批工作流](doc/workflow/approvals.md) | 申请人和审批人分别在自己的工作列表看到进度 |
| 接入外部业务服务 | [对象存储](doc/file/oss.md) · [邮件](doc/notification/email.md) · [短信](doc/notification/sms.md) · [支付](doc/pay/channels.md) | 小范围测试后核对记录和厂商返回的标识 |
| 开发业务模块、定位线上问题 | [项目结构](doc/guide/structure.md) · [生成前端代码](doc/generator/frontend-generator.md) · [生成 Java 代码](doc/generator/backend-generator.md) · [运行维护](doc/guide/operations.md) | 页面、API、迁移、角色授权和回归测试一起交付 |

管理台操作图使用本地 Mock 演示数据，数据库图展示隔离开发库的初始化示例。真实模型、云沙箱、消息发送与支付需要部署方的服务账号。中英文仓库指南分别提供前后端的启动命令和开发入口。[前端中文](https://github.com/perfectNB/IceeBoot-frontend-vue/blob/master/README.md) · [Frontend in English](https://github.com/perfectNB/IceeBoot-frontend-vue/blob/master/README.en.md) · [后端中文](https://github.com/perfectNB/IceeBoot-backend-java/blob/master/README.md) · [Backend in English](https://github.com/perfectNB/IceeBoot-backend-java/blob/master/README.en.md)

### 试一次跨会话记忆

发布第一个文本智能体后，让测试账号报告自己的城市，等回复下方出现写入回执，再用同一账号新建会话提问。管理员可从智能体列表查看这个用户的字段、实体和别名。配置与验收见[长期记忆图解](doc/ai/memory.md)，性能测量见[执行记录](doc/ai/operations.md)。

![演示会话中的真实状态标签与版本入口](static/img/console/conversation-receipts.png)
