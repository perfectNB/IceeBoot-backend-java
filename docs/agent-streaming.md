# 智能体流式对话

## 后台执行与断线续接

控制台将一次提交和多次订阅分开。V037 新增任务、加密事件块和沙箱模板字段，V038 给超级管理员补齐以下动态接口权限。V039 增加持久化队列，V040 增加沙箱登记表和模板续期上限，V041 补齐超级管理员的实例管理权限。V042 增加[本地知识库文档](agent-knowledge.md)，V043 增加人工协作配置和待办记录，V044 为超级管理员补齐文档、[会话召回](agent-memory.md)与人工协作接口权限。V045 至 V048 增加[执行限制和 MCP 工具发现](agent-limits.md)、[模型视觉能力](agent-workbench.md)及超级管理员的工具发现权限。V049 至 V052 增加知识库检索范围和导入原件、[技能版本](agent-skill-versions.md)、[业务事件与回调](agent-business-events.md)及对应的动态接口权限。[本轮技能、任务计划和验收](agent-plans.md)沿用原执行记录和发布快照。先启动后端完成迁移，再部署新版前端并刷新登录权限。多节点使用同一数据库、登录会话存储和加密密钥。

| 方法 | 路径 | 权限码 | 用途 |
| --- | --- | --- | --- |
| POST | `/v1/agents/{code}/runs` | `ai:run:submit:api` | 提交任务 |
| GET | `/v1/agents/{code}/runs/{runId}` | `ai:run:status:api` | 查询回执 |
| GET | `/v1/agents/{code}/runs/{runId}/events?after=0` | `ai:run:events:api` | 从指定序号之后开始读取 |
| POST | `/v1/agents/{code}/runs/{runId}/cancel` | `ai:run:stop:api` | 显式停止 |
| GET | `/v1/agent-console/sandbox-instances` | `ai:sandbox:instances:api` | 查看沙箱实例 |
| POST | `/v1/agent-console/sandbox-instances/{id}/release` | `ai:sandbox:release:api` | 释放空闲沙箱 |

提交体示例

```json
{"requestId":"req_001","sessionId":"demo","input":"整理今天的任务","attachmentIds":[]}
```

同一用户重试同一输入时复用 requestId。编码、会话、输入、附件、指定技能或续接来源变化时换新标识，否则返回冲突。回执包含 runId、sessionId、status、lastSequence、queuePosition、output、error。queuePosition 是所有等待任务中的提交顺序，实际启动还受会话占用和并发额度限制。控制台收到回执后通过带登录凭据的 GET 订阅，连接中断后使用已消费序号续接，最多重试四次。也支持 Last-Event-ID。心跳不推进游标。刷新页面重新打开运行中的会话时从头重放，完成后以历史消息为准。

只有显式停止才会因客户端操作中断任务。同一用户、智能体和会话中的任务依次执行。等待期间保存加密输入和登录令牌摘要，工作节点领取任务后重新检查原登录会话、账号状态、权限和排队时限。认领后 30 秒内未启动的任务可重新领取。进入运行态后清除等待载荷。人工挂起时重新保存加密载荷，恢复运行或终止任务时清除。服务节点失联超过 90 秒时，后台从已成功落库的助手消息恢复最终结果，缺少完整结果则标记中断，禁止自动重跑已启动的工具。会话租约有效期 60 秒，持有节点每 10 秒尝试续租。节点之间共享数据库，发布版本和会话均按用户隔离。增量事件块加密保留一天，清理后仍保留幂等回执和对话历史。轮换密钥时保留旧密钥的解密能力。

## 任务调度和事件通知

默认调度参数可在 application 配置中覆盖。

```yaml
iceeboot:
  agent:
    max-queued-jobs: 500
    queue-timeout-seconds: 900
    max-concurrent-runs: 8
    max-concurrent-runs-per-user: 8
    max-concurrent-runs-per-agent: 8
    max-concurrent-requests-per-model: 8
```

队列容量按共享数据库计算，执行和模型请求并发按单节点计算。排队超时独立于运行超时。总额度或用户、智能体额度用尽时，调度器跳过暂时不可启动的任务。模型连接额度耗尽会拒绝该次模型请求。取消处于 QUEUED 的任务会立即清除载荷并阻止工作线程启动。

事件块和游标在同一事务写入。当前节点通过内存通知读者，其他节点通过 Redis Stream 收到执行编号和来源节点标识，再按游标读取。每位订阅者仅缓存最近一个批次，缺口从数据库补齐。通知不可用时每 3 秒核对一次数据库。浏览器只保存按用户、会话区分的任务编号，排队失败且尚无历史消息时也能看到失败提示。

## 业务代码调用

在自己的业务服务中注入 `AgentClient`，使用 `agentClient.chat("assistant", message)` 或 `agentClient.stream("assistant", message)`。传入第三个参数 sessionId 可以继续同一会话。业务流只输出根智能体的正文增量。默认仅超级管理员可调用，开放给普通用户时在 `iceeboot.agent.invocation-permissions` 下按智能体编码绑定现有业务权限，例如 `assistant: "order:read:api"`。当前登录身份取自服务端，配置不会授予控制台权限。

```java
// 已发布智能体需配置与目标类型一致的 JSON 输出。
Answer answer = agentClient.chat("assistant", message, Answer.class);

// 业务重试复用同一个 requestId。
var job = agentClient.submit("assistant", message, sessionId, requestId);
var progress = agentClient.events(job.runId(), lastSequence);
var receipt = agentClient.result(job.runId());
// 用户明确要求停止时调用 agentClient.cancel(job.runId())。
```

结构化结果按目标类型解析并执行 Bean Validation。业务订阅转发根任务的正文、终态和脱敏后的待办通知。异步结果查询、订阅、取消、查询和处理待办均按当前用户反查任务，再校验对应编码的调用权限。新建会话在实际执行时选择已发布版本，已有会话沿用原版本。

## 人工提问和工具确认

在智能体设置的「人工协作」中配置，保存并发布后新建会话测试。两项默认关闭，可以单独启用。

- 开启「允许主动提问」后，异步对话会提供 `ask_human`。用户可以选择已有选项或自行填写回答。回答问题不等于授权工具。
- 「执行前需确认的工具」可以选择工具编码、知识库编码、`服务编码__工具名`、`agent_子智能体编码` 和沙箱操作名。`execute` 同时约束脚本工具。`*` 覆盖这些已挂载的能力，内置提问与历史、记忆检索不需要确认。确认子智能体委派后，子智能体仍按自己的发布配置检查工具。
- 每条授权只适用于当前一次调用。模型一轮请求多个工具时按次确认，全部通过后才调度整批。拒绝、取消或超时不会放行该批操作。已完成的其他轮次无法回滚。无法交互的同步调用和定时任务不会自动批准。

控制台使用以下两个接口，均要求当前登录的超级管理员具有相应接口权限且拥有根任务。子智能体待办也从根任务获取。

| 方法与地址 | 权限码 | 说明 |
| --- | --- | --- |
| GET `/v1/agents/{code}/runs/{runId}/interactions` | `ai:run:interactions:api` | 首次连接、收到通知及刷新后查询，展示 `PENDING` 项 |
| POST `/v1/agents/{code}/runs/{runId}/interactions/{id}/reply` | `ai:run:reply:api` | 提问传 `{"answer":"杭州"}`，确认传 `{"approved":true}` 或 `{"approved":false}` |

业务代码用 `submit` 提交。`events` 中 `status` 为 `WAITING_HUMAN` 的事件携带待办编号 `callId`。在当前用户的登录请求中查询和答复，继续订阅同一任务即可。纯文本 `stream` 无法返回待办编号，遇到待办会取消任务并提示使用异步接口。

```java
var items = agentClient.interactions(runId);
// 用户提交问题的答案时调用
agentClient.answer(runId, questionId, answer);
// 用户对具体工具作出决定时调用
agentClient.confirm(runId, confirmationId, approved);
```

后台任务按 `RUNNING → WAITING_HUMAN → QUEUED → RUNNING` 继续执行。进入等待后，服务端保存加密的恢复信息，释放执行名额，暂停扣减 `iceeboot.agent.execution-timeout-seconds`（默认 300 秒）。待办按 `iceeboot.agent.interaction-timeout-seconds` 单独过期，默认 24 小时，最长 7 天。等待中的会话不能插入新一轮对话。等待期间沙箱可能过期，需要保留的文件请先保存到持久存储。

当前用户答复后，工作节点重新校验登录状态和权限。新节点可以使用同一个 `runId`、原发布版本、父子调用关系及剩余额度从人工挂起处继续，已完成的工具不会重放。拒绝时终止当前任务，用户可以在同一会话发起新一轮。自动恢复仅适用于已经持久化的挂起点。执行过程中节点失联且没有已落库的最终结果时，任务按中断处理。

每个待办只接受一次决定，重复、过期或取消后的答复返回冲突。回答最多 2000 字符，临时加密保存，消费时清除。模型在当前轮次可见答复原文，工具结果和模型输入账本只存占位信息。模型仍可能在回复或后续工具参数中引用内容，请勿提交密码或密钥。

发布快照、模型客户端、技能目录和 MCP 工具目录均有容量与寿命限制。MCP 初次连接读取工具声明，工具目录有效时可延迟到首次调用才恢复连接。连接按发布版本、用户、登录身份、会话和服务配置隔离，空闲两分钟释放，工具目录最多保留十分钟。每轮重新绑定工具白名单、身份与执行记录。

模型报告实际输入用量后，按连接、模型和协议校正后续压缩触发点。低估时只提前整理，硬窗口保持不变。上下文在主备模型较小窗口的 80% 以内触发整理，扣除输出和安全余量，显式配置的 compact-trigger-tokens 继续作为上限。仅在 SDK 本地预算拒绝且没有任何输出时尝试一次强制压缩。

## 兼容接口

原有对话接口使用 `POST /v1/agent-console/agents/by-code/{code}/stream`，沿用登录鉴权和 `{ input, sessionId }` 请求。响应为 `text/event-stream`，每帧 `event: progress`，`data` 是 AgentProgressVO。旧 `/invoke` 同步接口保留兼容。

执行事件包含根执行 ID、当前执行 ID、父执行 ID、智能体编码、有序序号、时间和状态。类型包括请求开始、运行阶段、模型开始、正文增量、工具开始/结束、智能体完成、整轮完成、失败和心跳。父、子智能体共享根执行和序号；前端分开展示子智能体摘要与主回复。模型实际返回的独立分析通道通过 REASONING_DELTA 实时展示，结束后保存 REASONING_FINISHED；每段最多保留 100000 字符，超出后明确提示截断。未返回分析通道的模型仅展示实际阶段和工具记录，不自动开启高耗时的思考模式。模型调用按轮次编号，工具被拒绝与执行失败使用独立状态提示。工具参数和结果经过脱敏并截断为 2000 字符摘要，完整正文在完成时校准。

模型正文增量立即推送，前端按短间隔合并渲染。用户消息发送后立即显示。执行中可停止；取消、超时或断线后会保留当前模型轮次已生成的正文。断开订阅会取消执行并释放会话租约，网络异常不会自动重发 POST。后端每 10 秒发心跳；前端连续 45 秒无事件时中断连接并同步数据库状态。

正文和分析的增量不重复入库，其余执行事件写入 `t_agent_progress`。已获授权的流中收到的实时过程直接显示；历史过程查询仍单独检查接口权限。历史过程通过 `GET /v1/agent-console/agents/{id}/sessions/{sessionId}/events?runId=...` 按需读取，查询按 agentId、登录 userId、sessionId 和根执行 ID 联合校验归属。无历史过程的旧对话显示空状态。正文和 SDK 日志上下文继续使用原会话存储。SDK 运行状态写入既有 `t_agent_session_state` 的 `runtime/*` 槽位，按外层 agentId、登录 userId、sessionId 绑定，以加密信封存储，并使用版本比较更新。运行状态可能含云实例临时凭据，因此更换主密钥时也需保留旧密钥的解密能力。

V009 建立过程表，V010 注册 `ai:agent:stream:api` 和 `ai:session:events:api` 两个接口权限，仅关联有效超级管理员；不改写已有迁移。重启后端自动升级，刷新登录权限后使用。现有取消接口仍使用 `ai:run:cancel`。

自动化回归使用模拟模型、内存数据库和 MockMvc，验证第一段输出在模型结束前到达、SSE 提前刷新、子智能体和工具事件、历史隔离、取消与断线清理、中文分片、鉴权及超时；不请求真实模型或创建收费云环境。

工作目录在交给 SDK 前统一为绝对、规范化路径，避免 `./` 导致技能资源被误判为越界并跳过；沙箱工具白名单采用实际注册名 `list_files`、`glob_files`、`grep_files`。历史模板默认每轮释放自有实例。新模板可开启按需启动，纯文本和[可直读附件](agent-workbench.md)可以跳过云端启动。只要本轮包含不可直读的文件，就会预先准备工作区。设置 idleSeconds 为 1–600 秒时，多个节点可以按用户、会话、智能体、发布版本、模板与环境变量复用成功结束的工作区。默认 0 秒关闭复用。实例登记信息加密存储，复用、手动释放和回收通过状态更新互斥。

自动续期上限 maxLifetimeSeconds 从首次创建算起。默认 0 不续期，启用时需大于单次超时且最多 86400 秒。仅在执行中按需续期，空闲实例不会自动延长寿命。模板变更需重新发布并新建会话。超级管理员在沙箱模板页可以查看运行状态、最近启动耗时和复用次数，手动释放空闲实例。空闲和续期均可能产生云端费用。释放后持久化状态不再保留已销毁实例 ID 和临时访问令牌，避免下轮先连接失效实例再重建。外部管理的实例保持原有生命周期。

E2B BETA1 的目录初始化命令会误将尚未创建的工作区作为 cwd。运行适配层仅在 `doSetupWorkspace` 期间使用已存在的 `/` 作为命令启动目录，目标路径与持久化状态保持不变；初始化完成或失败后恢复原目录行为，新建与恢复实例均适用。`E2bWorkspaceBootstrapTest` 使用内存 HTTP 拦截器验证新建/恢复、目录存在/不存在及后续命令的工作目录，不请求真实模型或云环境。

## 环境准备耗时优化

E2B 工作区同步改用 envd `/files` 的 multipart 文件上传：将 SDK 投影归档 gzip 压缩后一次上传，再用一次远程命令解压到原工作目录并清理临时文件。原生快照引用仍由 SDK 处理，沿用会话隔离和模板回收策略。文件接口仅携带本实例 envd 临时令牌和执行用户身份，不转发平台 API Key，不跟随重定向，不回显上游错误正文。上传失败直接终止，不回退到逐 4000 字符启动进程的慢路径。日志记录归档大小、上传大小和上传耗时，不记录文件内容或凭据。

`deploy/e2b/Dockerfile` 在现有完整工具镜像基础上预装固定版本 `lunar-python==1.4.9`，保留原有浏览器、Node 和 CLI。构建时通过 `--build-arg BASE_IMAGE=<现有镜像>` 明确指定基础镜像，以 `deploy/e2b` 为构建上下文；注册表密码与 E2B Key 通过受控环境注入，不写入 Dockerfile 或镜像层。镜像发布后创建独立的新模板，验收 Shell、文件、浏览器和普通执行用户的依赖导入后再用于智能体。

2026-11-12 使用原模板及同一份 131 文件的技能投影实测：归档 992768 字节，压缩上传 255335 字节，上传耗时 328ms，创建沙箱并完成投影共 2771ms，远端文件数 131。测试未请求模型，短期测试实例已回收。历史生产调用环境准备 56.3s，旧实现需要 331 次串行分片上传。该实测不代表模型推理与最终回答耗时。

同日新增并验收的杭州模板：`iceeboot-full-tools-lunar-c4da8957cc374345`，模板 ID `x99wjrinj057apf9r57c`，build ID `3b83790b-b604-416a-9ece-190b3d38d699`，2 CPU / 2048MB。源镜像 `registry.cn-beijing.aliyuncs.com/zengnanbin/e2b-chromium:iceeboot-lunar-1.4.9-20261112-v1`，digest `sha256:c55bda07e96e546493c42a714babf8ae739c93911453710b9c781eaeb784a58b`。新模板环境准备（同一技能包）3155.5ms，普通执行用户直接导入 `lunar_python` 成功，检查184.7ms；Shell、文件往返、Playwright 1.61.0 / Chromium 验证通过，测试实例均已回收。旧模板 `0aa03kuqxe4vxy9cf5xu` 保留。修改模板配置后需重新发布 Agent；旧会话固定原发布快照，使用新模板请新建会话。
