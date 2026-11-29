# IceeBoot 后端开发指南

**简体中文** · [English](README.en.md)

[完整图文使用手册](docs/handbook/README.md) · [后端开发文档目录](docs/README.md)

IceeBoot 用 Java 21、Spring Boot 3.5.5 和 MyBatis-Plus 提供管理台 API。MySQL 保存用户、角色、权限、审批版本和运行记录；Redis 参与登录和缓存。AgentScope Java 负责装配模型、工具和沙箱，Quartz 驱动定时任务。

| 目标 | 阅读顺序 |
| --- | --- |
| 从空库启动并登录 | [初始化 MySQL](#database-setup) → [连接 Redis、启动服务](#first-login) |
| 增加业务页面和接口 | [AI 配置菜单与角色授权](#ai-menu) → [代码分层与验证](#development) |
| 运行带脚本的智能体 | [沙箱供应商与模板](#e2b-setup) → [发布和调用](#agent-release) → [运行维护](#operations) |
| 接入审批、支付或通知 | [业务模块与源码入口](#modules) |

管理台截图使用前端 Mock 演示数据。数据库初始化图来自隔离开发库。可以先启动前端演示，再决定要接入哪些外部服务。[项目使用手册](https://gitee.com/woshinibaba438cnmlgb/iceeboot-document/blob/main/README.md) · [前端指南](https://github.com/perfectNB/IceeBoot-frontend-vue/blob/master/README.md)

<a id="database-setup"></a>
## 建立专用开发库

准备 JDK 21、Maven、MySQL 8、Redis 6.2 或更高版本。示例假设应用与数据库均在本机。在后端仓库根目录操作，先用有建库权限的 MySQL 账号执行：

```sql
CREATE DATABASE iceeboot_dev CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER 'iceeboot_app'@'localhost' IDENTIFIED BY '替换为自己的本地数据库密码';
GRANT ALL PRIVILEGES ON iceeboot_dev.* TO 'iceeboot_app'@'localhost';
```

用新账号连接，先确认目标库为空，再从仓库导入基础表、菜单、角色和账号快照。**根目录的 `iceeboot.sql` 含有 `DROP TABLE` 和历史业务数据，只对新建的专用开发库执行。** 已有部署走版本迁移。生产部署请使用团队清理过历史记录并审核过的基础数据。

```bash
mysql -h 127.0.0.1 -u iceeboot_app -p iceeboot_dev -e 'SHOW TABLES'
mysql -h 127.0.0.1 -u iceeboot_app -p iceeboot_dev < iceeboot.sql
mysql -h 127.0.0.1 -u iceeboot_app -p iceeboot_dev -e \
  'SELECT DATABASE(), COUNT(*) AS tables_after_import FROM information_schema.tables WHERE table_schema=DATABASE()'
```

下图是在 MySQL 8.0.46 上导入当前快照的结果：**首次启动服务前共 49 张基础表**。应用启动迁移会继续创建表。

![在隔离 MySQL 中导入 iceeboot.sql 后，查询当前库和基础表数量](docs/screenshots/database-setup.png)

确保 Redis 可以从**运行后端的环境**连接。无密码的本地实例可执行 `redis-cli -h 127.0.0.1 -p 6379 PING`，预期返回 `PONG`。使用密码或 ACL 的实例可用 `redis-cli --user <用户名> --askpass PING`。Docker 中的 `127.0.0.1` 指向当前容器，使用 Compose 时填写实际服务名和容器端口。

<a id="first-login"></a>
## 启动服务并验证身份

[application.yml](src/main/resources/application.yml) 通过 `APP_PROFILE` 选择 [test](src/main/resources/application-test.yml)、[dev](src/main/resources/application-dev.yml) 或 [prod](src/main/resources/application-prod.yml)，默认使用 `test`。下面的变量放进启动终端，或者放进 IDEA 的运行配置 → **环境变量**。先把示例密码和密钥替换成自己的值。

```bash
export APP_PROFILE=test
export DB_URL='jdbc:mysql://127.0.0.1:3306/iceeboot_dev?allowPublicKeyRetrieval=true&useSSL=false&characterEncoding=UTF-8&serverTimezone=Asia/Shanghai'
export DB_USERNAME='iceeboot_app'
export DB_PASSWORD='<建库时设置的密码>'
export REDIS_HOST='127.0.0.1'
export REDIS_PORT='6379'
export REDIS_USERNAME='default'
export REDIS_PASSWORD=''
export REDIS_DATABASE='0'
export JWT_SECRET_KEY='<独立生成并保存的随机签名密钥>'
export AI_CONFIG_ENCRYPTION_KEY_ID='local-v1'
export AI_CONFIG_ENCRYPTION_KEY='<32 字节随机值的 Base64 编码>'
export YUN_GOU_OS_MCH_ID='local-demo'
export YUN_GOU_OS_KEY='local-demo'
```

- 生成签名密钥和加密密钥时，分别运行一次 `openssl rand -base64 32`，保存各自结果并在后续启动时复用。模型 API Key、工具请求头和智能体沙箱环境变量以加密形式保存。丢失解密密钥会影响已有配置的读取。[密钥轮换说明](docs/agent-maintenance-20261111.md)
- `REDIS_USERNAME`、`REDIS_PASSWORD` 按 Redis 实例填写。示例对应默认账号、无密码的本机开发实例。示例 JDBC 地址中的非 TLS 选项仅用于本机开发。
- `test` 和 `prod` 配置读取 `YUN_GOU_OS_MCH_ID`、`YUN_GOU_OS_KEY`，登录和支付服务启动时会注入它们。上例的占位值仅供本机启动和账号密码登录；联调相关微信或支付渠道时，改用真实的商户配置。生产凭据由部署环境注入。

![test 配置中数据源及 Redis 属性与启动环境变量的对应关系](docs/screenshots/backend-connections.png)

```bash
java -version
mvn -version
mvn spring-boot:run
```

首次启动会执行已登记的版本脚本、补齐实体表和 RBAC 权限。可在刚才的开发库执行下面的查询，检查最新完成的迁移。项目会校验已应用脚本的摘要，后续升级用新版本脚本。

```sql
SELECT version, description, installed_at
FROM t_agent_schema_history ORDER BY version DESC LIMIT 5;
```

**登录。** 在前端仓库运行 `npm ci`、`npm run dev`，打开 [本地首页](http://localhost:4396)，使用本机开发库中已启用的管理员账号登录。前端变量 `VITE_APP_BASE_API=http://localhost:9000/iceeboot`，实际接口根地址为 `http://localhost:9000/iceeboot/api`。选择账号密码登录时，后端会从 Redis 检查登录限制，从 MySQL 验证身份并返回令牌。

<details>
<summary>刚导入的本地开发库没有已知的管理员密码？</summary>

基础快照中有 `admin` 账号；账号密码由部署方持有，Mock 演示账号的密码不适用于这里的初始化流程。对刚创建的个人开发库，可以在开放服务之前为该账号设一个新密码。后端使用 BCrypt；例如在安装 Apache `htpasswd` 的机器上运行 `htpasswd -nBC 12 admin`，按提示输入自己的密码。复制输出中 `admin:` 之后的完整 BCrypt 哈希。

在刚才新建的库中执行下面的语句，用实际哈希替换占位符：

```sql
USE iceeboot_dev;
SELECT id, username, status FROM t_user WHERE username='admin' AND del_flag=0;
UPDATE t_user SET password='<刚生成的完整 BCrypt 哈希>'
WHERE username='admin' AND del_flag=0 AND status='active';
```

确认更新一行，使用 `admin` 和刚输入的明文密码登录。现有团队环境请由原管理员分配账号。沙箱、模型连接等控制台管理接口还会检查有效的 `superAdmin` 角色。

</details>

<a id="ai-menu"></a>
## 用 AI 交付一个可授权的业务页面

以在「系统管理」下新增「巡检记录」为例。把前后端两个仓库加入同一个 AI 编程工作区，复制下面这段需求。这个示例要同时交付页面、后端列表接口和数据库迁移，因此在另一套环境部署时，同一份菜单也能随版本到位。

```text
先阅读前后端 AGENTS.md 和相邻系统管理模块，再添加“系统管理 → 巡检记录”。
页面 /admin/system/inspection-records，路由名和组件名 InspectionRecords；
实现前端页面与列表请求、后端 GET /v1/inspections，返回分页数据。
页面查看权限 system:inspection:view，列表接口权限 system:inspection:list:api。
后端按既有包结构分层，Controller 用 @RequirePermission(dynamic = true)；
分页请求用请求对象，响应复用项目 R 和 VO。
用新的可重复执行版本迁移登记菜单、权限、关联和目标角色，并注册迁移。
默认只给 superAdmin；如果需要普通角色，请列出角色编码供我指定。
前端用接口返回的菜单构造路由，复用 src/api 请求封装。同步维护权限目录与相关测试。
给出修改文件、迁移 SQL 和管理员/无权限账号的验收步骤。只在开发库验证。
```

审查 AI 的结果时，对照下面三个地方。截图以框架已有的「用户管理」及其列表权限为参照，「巡检记录」是交给 AI 新增的示例。只是向既有页面开放某个角色时，也可以直接在管理台修改授权。

1. **系统管理 → 菜单管理。** 检查 `t_menu` 的父菜单、唯一名称 `InspectionRecords`、标题「巡检记录」、路径、组件、启用状态及查看权限。前端在 `src/pages/**/*.vue` 中按组件名解析页面。表中的 `component` 应能匹配新增页面文件，省略 `.vue` 后缀。

   ![菜单编辑器中核对父菜单、路径、组件及显示状态](docs/screenshots/menu-editor.png)

2. **系统管理 → 权限管理。** 菜单或按钮权限控制前端入口。API 权限在 `t_permission` 中用 `type=api`、`method=GET`、`path=/v1/inspections`、`code=system:inspection:list:api` 绑定。路径不含主机、`/iceeboot/api` 或查询参数。写接口另设权限；只给列表权限的角色不能因此修改数据。

   ![接口权限编辑器中核对类型、权限编码、HTTP 方法和路径](docs/screenshots/permission-editor.png)

3. **系统管理 → 角色管理。** 查看角色的菜单授权与权限授权，它们分别对应 `t_role_menu` 和 `t_role_permission`。普通角色需要目标菜单及父级入口，还要有页面和接口所需权限。新增迁移应按角色编码关联，无须写死部署环境中的数字 ID。

   ![角色菜单授权中勾选父菜单和页面入口](docs/screenshots/role-menus.png)

   ![角色权限配置中选择角色可使用的权限](docs/screenshots/role-permissions.png)

**验收。** 检查新脚本位于 [db/agent](src/main/resources/db/agent)，并已加入 [迁移清单](src/main/java/com/iceeboot/framework/service/database/MigrationCatalog.java) 的对应清单。新增受保护接口还要更新 [接口权限目录](src/test/resources/rbac/permission-catalog.json)。在开发库启动服务后核对版本记录，重新登录管理员账号，从菜单打开页面并加载数据。再用未授权账号直接请求同一接口，验证业务响应拒绝访问。按钮变灰或菜单隐藏只能验证前端展示。[项目权限约定](docs/framework-permissions-20261111.md)

<a id="e2b-setup"></a>

## 连接沙箱并登记模板

**版本要求**：按模板选择供应商需要后端包含 V036 迁移、前端包含供应商选择框。较早版本使用阿里云 E2B 连接。

脚本工具需要可执行命令的远端环境。先在供应商侧发布带所需依赖的模板，记下模板 ID。在后端进程配置对应的三项变量并重启，然后从「沙箱模板」登记这套配置。

| 控制台选择 | API 地址（含 https://） | 沙箱域名（只填主机名） | 访问密钥 |
| --- | --- | --- | --- |
| 阿里云 E2B | `ALIYUN_E2B_API_BASE_URL` | `ALIYUN_E2B_DOMAIN` | `ALIYUN_E2B_API_KEY` |
| E2B 兼容服务 | `E2B_COMPATIBLE_API_BASE_URL` | `E2B_COMPATIBLE_DOMAIN` | `E2B_COMPATIBLE_API_KEY` |

为模板填写本地唯一编码，例如 `report_python`，选择供应商，再填写该供应商的模板 ID 和存活时间（60–3600 秒，默认 600）。同一实例可同时使用两套独立连接。历史模板沿用阿里云 E2B，更新已有部署时由 V036 补齐供应商字段。

![选择沙箱供应商并登记模板](docs/screenshots/sandbox-template.png)

新协议通过实现 `AgentSandboxProvider` 并以供应商编码注册 Spring Bean 接入。执行和预检使用同一注册表。OpenSandbox 原生协议目前需要新增适配器。[接口与供应商实现](src/main/java/com/iceeboot/framework/service/agent) · [镜像示例](deploy/e2b) · [完整配置步骤](https://gitee.com/woshinibaba438cnmlgb/iceeboot-document/blob/main/doc/ai/sandbox.md)

<a id="agent-release"></a>

## 从模型连接到第一次运行

1. 在「模型连接」登记供应商、协议、实际模型标识和 API Key。启用并测试；真实模式会调用模型。
2. 创建智能体，设置名称、唯一编码、提示词和模型。按任务挂载 Skill、HTTP 或脚本工具、MCP 工具白名单、知识库检索连接和子智能体。脚本任务还需要在基础信息启用沙箱并选模板。
3. 保存草稿后做「技能与环境预检」。启用沙箱的真实预检会临时创建实例并可能计费。发布后开启新会话，确认执行记录指向新版本。

![模型连接表单](docs/screenshots/model-connection.png)

![绑定执行环境](docs/screenshots/agent-sandbox.png)

使用有调用权限的超级管理员令牌，替换下面的已发布编码 `assistant`。响应中的 `result.output` 是回答，`result.runId` 可定位模型轮次、工具和子运行。

```bash
curl -sS -X POST 'http://localhost:9000/iceeboot/api/v1/agent-console/agents/by-code/assistant/invoke' \
  -H "Authorization: Bearer ${ACCESS_TOKEN}" -H 'Content-Type: application/json' \
  -d '{"input":"Summarize your responsibilities."}'
```

<a id="operations"></a>

## 会话、记忆与运行维护

| 功能 | 运行语义与定位入口 |
| --- | --- |
| 会话、文件和流式输出 | 历史记录按智能体、用户、会话隔离。上传测试文件、运行技能、下载产物，验证整个交付过程。[工作台与附件](docs/agent-workbench.md) · [流式事件](docs/agent-streaming.md) |
| 长期记忆 | 专属画像归属一个用户和智能体；公共经验需审核。独立「通用画像」菜单维护跨智能体字段，每个用户独立存值，读取受共享授权限制。[策略与忘记](docs/agent-memory.md) |
| 定时运行 | 单次、每天、每周或 Quartz Cron。每次用最新发布版本创建独立会话；暂停影响后续触发。跳过和失败原因在触发历史，已开始的调用可按 runId 追踪。[调度规则](docs/agent-schedules.md) |
| 配额和费用 | 区分用户每日请求数、单轮预算和并发上限。在用量概览看 Token，按模型连接配置价格后可估算费用。[额度、取消与密钥轮换](docs/agent-maintenance-20261111.md) |
| Skill 导入 | 从归档或公开 GitHub 仓库预览技能，检查编码和资源后确认导入。[格式与限制](docs/skill-import.md) |

![定时任务入口](docs/screenshots/schedules.png)

<a id="modules"></a>

## 业务模块

- **审批。** 在「流程设计」定义字段、分支、发起范围和审批角色，发布后从「发起审批」提交。「我的申请」查轮次和轨迹，「我的审批」办理待办。服务端校验角色、流程版本与并发修订号。[工作流服务](src/main/java/com/iceeboot/framework/service/workflow)
- **支付。** 支持 YunGouOS、微信 Native 与支付宝当面付。按商户订单号分别核对收款、回调验签与权益发放结果。官方渠道在部署配置中启用。[配置与回调](docs/payment-channels.md)
- **文件与通知。** OSS 凭据、存储桶和文件操作分别管理。邮件与短信选择厂商和有效凭据发送，保留消息 ID 作状态查询。[对象存储](https://gitee.com/woshinibaba438cnmlgb/iceeboot-document/blob/main/doc/file/oss.md) · [邮件](https://gitee.com/woshinibaba438cnmlgb/iceeboot-document/blob/main/doc/notification/email.md) · [短信](https://gitee.com/woshinibaba438cnmlgb/iceeboot-document/blob/main/doc/notification/sms.md)
- **系统监控。** 任务管理调度已部署的 Java Job，Redis 管理按键和 TTL 检查缓存，日志可按请求时间和标识排查。[运维手册](https://gitee.com/woshinibaba438cnmlgb/iceeboot-document/blob/main/doc/guide/operations.md)

![按当前角色展示的已发布报销模板](docs/screenshots/launch.png)

<a id="development"></a>
## 继续开发与排错

按功能查阅服务端契约、验证方法和升级记录，请使用[后端开发文档目录](docs/README.md)。

| 要扩展的功能 | 从这里开始 |
| --- | --- |
| 管理 API、数据对象与事务 | [Controller](src/main/java/com/iceeboot/framework/controller)、[Service](src/main/java/com/iceeboot/framework/service)、[DO](src/main/java/com/iceeboot/framework/entity)、[Mapper](src/main/java/com/iceeboot/framework/mapper)。输入使用 DTO 或查询对象，输出使用 VO。[开发约定](AGENTS.md) |
| 模型、Skill、Tool、MCP、知识库与沙箱 | [智能体服务](src/main/java/com/iceeboot/framework/service/agent)、[Agent 配置](src/main/java/com/iceeboot/config/agent)、[Skill 导入](docs/skill-import.md) |
| 流程与审批 | [工作流服务](src/main/java/com/iceeboot/framework/service/workflow) 处理模板、版本、角色范围、金额条件、会签与审批轨迹。 |
| 支付、任务与代码生成 | [支付渠道说明](docs/payment-channels.md)、[代码生成模块](src/main/java/com/iceeboot/generator) |
| 运行测试或打包 | 在仓库根目录运行 `sh scripts/verify.sh`，执行代码约定检查及 Maven `clean verify`。在同一套环境变量下用 `java -jar target/iceeboot-backend-java-1.0.0.jar` 运行产物。 |

![在审批设计界面配置流程、可申请角色和节点](docs/screenshots/workflow.png)

| 现象 | 优先检查 |
| --- | --- |
| 启动时报数据库连接或迁移错误 | 在与后端相同的环境用应用账号连接目标库，核对 profile、库名、权限、迁移版本和日志。已有环境升级前备份库及加密密钥。 |
| 页面能打开，登录时提示 Redis 连接失败 | 用后端配置里的 Redis 主机、端口、账号及密码测试 `PING`；确认容器端口映射与后端的运行位置一致。 |
| 菜单出现但页面打不开，或列表、按钮返回拒绝访问 | 分别核对组件名、当前角色的菜单范围、按钮权限、接口 HTTP 方法和路径。涉及资源归属或 `superAdmin` 的接口还要满足业务角色检查。 |
| 模板已保存但预检失败 | 核对后端进程是否读到了三项 E2B 变量，云端模板是否就绪、地域是否一致、依赖是否预装，查看预检报告中的失败项。 |
| 需要查接口参数 | [本机 Swagger UI](http://localhost:9000/iceeboot/api/swagger-ui/index.html) 和 [OpenAPI JSON](http://localhost:9000/iceeboot/api/v3/api-docs)；如定义请求出现业务错误，可按响应中的 traceId 查服务日志，并与 Controller 的路径及 DTO 对照。 |

[许可证](LICENSE)

### 验证一次记忆写入，测量对话延迟

在测试智能体的专属画像策略中启用一个文本字段（例如 `city`），保存并发布。用同一账号新建会话，说「请记住，我住在杭州」。查看回答下的记忆回执。若显示「已提交后台提取」，等任务完成后再开一个会话问「我住在哪个城市？」。回执分别展示召回、写入、待确认或后台提取的结果。会话标题旁的版本号可用于核对这一轮使用的发布版本。

下图依次展示专属字段的保留策略、会话写入与召回，以及管理员展开单个用户后看到的实体关系。截图使用本地演示数据。选择用户、查看原话、设置别名以及晋升公共经验的步骤见[长期记忆开发指南](docs/agent-memory.md)。

![为单个记忆字段设置保留期限](docs/screenshots/retention-policy.png)

![本轮读写回执与已发布的会话版本](docs/screenshots/conversation-receipts.png)

![管理员查看指定智能体下的用户与实体别名](docs/screenshots/user-entities.png)

本地开发可以运行下面的集成基准。它使用 H2 和确定性模型，20 个用户各建一个独立会话，随后逐个验证后台写入的城市可以被对应用户召回。测试在本批对话结束后主动处理队列。

```bash
mvn -q -Dtest=AgentLatencyIT -Dbench.requests=20 -Dbench.concurrency=4 test
```

测量真实 HTTP 首字时，使用专用测试账号和已发布的测试智能体。将该账号的访问令牌设置在当前终端的 `ICEEBOOT_BENCH_TOKEN` 环境变量中。下面的请求会创建 12 个会话，并按智能体配置调用模型和沙箱。

```bash
python3 scripts/bench-agent.py --base-url http://localhost:9000/iceeboot --agent-code demo --requests 12 --concurrency 4
```

输出包含成功数、各类失败数以及成功请求的 P50/P95。首字从发出请求计到收到主智能体的第一段正文。沙箱冷启动仅统计新建实例。缺少样本会显示 null。要从 MySQL 8 查询指定智能体近 24 小时的服务端耗时，先运行 `SET @agent_code = 'demo'`，再在同一连接执行统计脚本。后台记忆指标从任务创建计到第一条自动生效的修改，包含排队时间。人工审核、无修改和失败任务均不进入该分位数。[耗时统计 SQL](docs/sql/agent-latency.sql)
