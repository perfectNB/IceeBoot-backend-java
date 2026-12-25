# 本轮技能、任务计划与交付验收

## 选择一次技能

在对话输入框为空时按 `/` 或使用技能选择框。目录取自本会话绑定的发布版本。新会话使用当前正式版，一次至多选择八个技能。提交成功或切换会话后清空选择。选中技能的正文会加入本轮系统提示，资源、脚本与工具仍受已发布权限、沙箱和人工确认限制。选择技能不会保证模型一定执行某个脚本。

`GET /v1/agent-console/agents/{id}/available-skills` 接受可选查询参数 `sessionId`，返回编码与名称。接口要求超级管理员身份及 `ai:agent:skills:api`。旧客户端不传 `skillCodes`，继续由模型按需选择。控制台提交、直接调用、流式调用均支持该可选字段。

```java
var options = AgentOptions.builder()
        .sessionId("report-2026-12")
        .skillCodes(List.of("monthly_report"))
        .build();
var result = agentClient.chat("assistant", "整理本月数据", options);
```

异步场景用 `agentClient.submitWithOptions("assistant", "整理本月数据", requestId, options)`。同一次网络重试保持请求号、技能和附件顺序一致。需要人工提问或确认时，请使用后台提交与待办接口。纯文本流 `streamWithOptions` 无法答复待办。

## 继续未完成的计划

1. 在智能体基础设置中开启计划模式。计划由模型使用 AgentScope 的 `todo_write` 更新。对话展示每个智能体最后提交的步骤清单和活动用时。步骤完成比例由清单计算，不估算剩余运行时间。
2. 已落库的 `PLAN` 事件保留步骤、执行者、耗时、文件和续接信息。人工挂起会暂停步骤计时，答复后仍属于原来的任务，沿用剩余额度。
3. 最近一轮任务失败、取消、超时或中断，且有未完成的清单时，可以在原会话点击「继续未完成的步骤」。该操作会创建新的任务和预算，沿用原会话正式版本、已选技能、原附件顺序和步骤。已发起的业务工具再次调用前需要确认。拒绝会停止本次任务。第三方执行结果不确定时先核实，业务写操作还应提供自己的幂等标识。
4. 需要完全重新生成时使用原有重试功能。该功能创建独立会话，只带入可见文本和附件。沙箱实例超时后临时文件不保证保留。

```java
var options = AgentOptions.builder()
        .sessionId(previous.sessionId())
        .continuePlanRunId(previous.runId())
        .build();
var job = agentClient.submitWithOptions("assistant", "继续未完成的步骤", newRequestId, options);
```

续接请求不能同时指定新技能和附件。服务端只从当前调用者拥有的目标会话读取进度。失效、跨用户或已有更新轮次的来源会被拒绝。

## 按需启用验收条件

在「智能体设置 → 执行限制 → 交付验收」中配置，保存并发布后新建会话验证。默认均关闭。下面是 `runLimits` 的可选字段。

```json
{
  "requirePlan": true,
  "requiredFiles": ["pdf", "xlsx"],
  "requireCitation": true,
  "reviewCriteria": "正文先列结论，再分条说明依据。"
}
```

- 计划验收要求本次有非空清单且每个步骤均完成。步骤状态由模型申报，重要交付物建议同时设置文件验收。
- 文件验收要求开启沙箱。按实际已交付文件名的扩展名核对，每种至少一份。该规则不验证文件正文或图片质量。
- 引用验收要求开启本地多库检索。本轮必须真正执行检索，所有形如 `【K1-D2-C3】` 的来源编号都要能在本轮结果中找到。
- 文本自检只支持文本输出。填写后先缓冲候选正文，再通过同一计量模型做一次无工具复核，允许直接通过、补正正文或判定失败。复核请求同样计入预算，正文通过后才显示。结构化输出沿用 JSON Schema 校验。
- 未达成条件的任务记录为失败。不会为了凑齐交付物自动重放命令或工具。
