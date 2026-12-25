# 智能体业务事件与文件交付

在智能体卡片点击「业务事件」，输入全局唯一的小写事件名，如 `order.paid`，启用后保存。执行前需发布智能体。按需勾选「等待答复」「文件交付」「执行结束」，留空时仅处理业务触发。配置与投递记录仅开放给持有相应接口权限的超级管理员。

## 在业务代码中触发

在当前用户登录请求中调用 `IAgentBusinessEventService`，传入事件名、稳定的业务事件编号、任务内容及可选会话编号。也可以用 Spring 的 `ApplicationEventPublisher` 同步发布同一事件。两种方式选一种即可。

```java
var event = new AgentBusinessEvent("order.paid", orderId, "生成本次订单摘要", null);
AgentJobVO job = businessEvents.trigger(event);
String runId = job.runId();
```

```java
publisher.publishEvent(new AgentBusinessEvent("order.paid", orderId, "生成本次订单摘要", null));
```

- 请求人需具备该智能体编码的调用权限。使用现有 `iceeboot.agent.invocation-permissions` 和登录会话，未单独授权时仅超级管理员可调用。业务接口需自行完成所属业务数据的访问校验。不要暴露任意事件名或任意任务内容的匿名入口。
- Spring 输入事件必须使用同步分发。在请求事务中提交可随业务回滚，工作线程在提交后才能读到任务。队列领取时重新核验原会话与调用权限。
- 相同用户、事件名和业务编号复用已有任务。重复提交的输入、会话或目标编码不一致时会返回冲突。业务编号最多 160 个字符，不应含凭据。
- 通知订阅对保存后新入队的任务生效，包括业务事件、`AgentClient.submit`、后台流式订阅及控制台异步提交。同步 `chat` 及独立定时执行不经该队列。配置变更会跳过旧版本尚未发出的通知，已经在途的请求可能仍会送达。

## 接收投递

默认发布 `AgentRunNotice` 本地 Spring 事件。填入 Webhook 地址和签名密钥后额外向该地址发送 HTTPS POST。两个渠道独立重试。负载仅含投递编号、事件名、任务编号、类型、引用编号、状态，不含用户身份、输入输出正文、工具参数、登录令牌或文件内容。

```java
/** 业务接收方按投递号幂等记录通知，在具备授权的业务请求中再读取内容。 */
@EventListener
public void onNotice(AgentRunNotice notice) {
    inbox.acceptOnce(notice.deliveryId(), notice.runId(), notice.type(), notice.referenceId());
}
```

| type | referenceId | status |
| --- | --- | --- |
| `WAITING_HUMAN` | 待办编号 | `WAITING_HUMAN` |
| `ARTIFACT` | 产物文件编号 | `AVAILABLE` |
| `FINISHED` | 任务编号 | `SUCCEEDED`、`FAILED`、`TIMED_OUT`、`INTERRUPTED` 或 `CANCELLED` |

投递采用至少一次语义，可能延迟、重复或乱序。处理前按 `deliveryId` 去重，同一业务同时订阅两个渠道时可按 `runId + type + referenceId` 去重。读取待办或文件前重新查询当前状态。Spring 通知由后台线程在领取任务的节点发布，所有节点应注册相同监听器，使用共享持久化存储。监听器应同步快速落库，失败抛出异常触发重试。

## Webhook 验签与重投

使用公网 HTTPS 域名、默认 443 端口，禁止 URL 内嵌凭据、查询串、片段、跳转及私有地址。密钥建议使用 32 字节强随机值的 Base64 文本。使用填写的文本本身作为 UTF-8 密钥，不要再做 Base64 解码。新地址必须重新输入密钥。持久化密钥沿用平台加密和轮换功能。

| 请求头 | 内容 |
| --- | --- |
| `X-IceeBoot-Delivery` | 与正文 `deliveryId` 一致的稳定编号 |
| `X-IceeBoot-Timestamp` | 本次投递的 Unix 秒 |
| `X-IceeBoot-Signature` | `sha256=` 后接小写十六进制 HMAC-SHA256 |

接收端把时间戳、英文句点、投递编号、英文句点及原始请求体依次拼成字节串进行验签。保持请求体原始 UTF-8 字节，不能重新序列化。建议验证时间戳在当前时间前后 5 分钟以内，使用恒定时间比较签名，核对正文投递号，再幂等落库并返回 2xx。

单次 HTTP 超时为 6 秒。投递失败后分别等待 5 秒、30 秒、5 分钟重试。自动重试耗尽后可以在「投递记录」中重投失败通知。手动重投保留编号和累计尝试次数，不会重跑智能体。接收方响应正文不会记录到投递日志。

## 领取文件

业务代码在原用户已登录、仍有对应智能体调用权限的请求中获取产物。先核对当前业务记录与 `runId` 的关系，重用已存储的授权记录。只允许下载该任务输出的产物，不能读取其他会话、其他轮次或本轮输入附件。

```java
List<AgentFileVO> artifacts = agentClient.artifacts(runId);
AgentFileContent file = agentClient.downloadArtifact(runId, fileId);
```
