# 定时运行、执行记录与模型用量

## 让智能体每天运行一次

在智能体列表点「定时任务」。选一个已发布智能体，填入每次运行都能独立理解的提示词，选择单次、每天、每周或 Quartz Cron，并明确时区。例如每天 09:00 执行日报，选择 `Asia/Shanghai`，再核对下一次触发时间。高级 Cron 的秒位填 0。

![定时任务表单中的提示词、每日频率、运行时间和时区](../../static/img/console/schedules.png)

每次触发会创建独立会话，使用当时最新发布的智能体版本。暂停只影响后续触发。同一任务上一轮尚未结束时可见 `SKIPPED_OVERLAP`；周期任务晚于计划超过 60 秒记为 `SKIPPED_MISFIRE`。失败、跳过和正常完成在触发历史里分别记录。先看是否被调度，再用关联的 `runId` 查看执行。[调度与恢复规则](https://github.com/perfectNB/IceeBoot-backend-java/blob/master/docs/agent-schedules.md)

定时任务归当前登录的超级管理员管理。后台触发时重新检查账号、角色和执行授权，不保存登录令牌。包含依赖用户令牌的项目 API 工具（含子智能体）的任务，当前不能作为定时任务运行。

## 一次请求慢在哪里

打开「智能体控制台 → 执行记录」。先找出请求对应的根运行，再区分环境准备、模型生成、工具调用和子智能体。环境准备可能包含创建沙箱、同步技能和上传附件；单看最终耗时无法判断是否是模型慢。运行中的根任务可以申请取消，并在详情确认最终状态。

![执行记录与模型请求额度](../../static/img/console/runs.png)

智能体列表的用量概览可按时段看输入、输出、缓存和费用估算。每日额度按用户和 UTC 日期统计实际模型请求次数；一次对话可以包含多轮请求。可用 `AGENT_DAILY_MODEL_REQUEST_LIMIT`、`AGENT_MAX_MODEL_REQUESTS_PER_RUN` 和 `AGENT_MAX_CONCURRENT_RUNS` 分别控制日额度、单次执行预算与并发。价格需按模型连接配置，核账时以供应商账单为准。

## 对话、附件和重试

交互会话支持流式回答、工具执行过程和文件交付。网络断开后先回到历史记录确认最终状态，避免重复执行业务工具。对失败运行准备重试、重新生成回答时，会建立独立会话并保留原版本和附件。重新发送前检查输入，尤其是写入外部系统的工具。[会话与文件](https://github.com/perfectNB/IceeBoot-backend-java/blob/master/docs/agent-workbench.md) · [配额和密钥轮换](https://github.com/perfectNB/IceeBoot-backend-java/blob/master/docs/agent-maintenance-20261111.md)

## 对照服务端与浏览器耗时

执行过程可以显示在对话中或右侧面板。按轮次核对运行状态、模型和工具调用数。遇到长时间等待时，先区分首次回复正文、沙箱冷启动和工作区准备。后台记忆提取另有队列，在回复完成后仍可能运行。

在后端仓库用测试账号设置 `ICEEBOOT_BENCH_TOKEN`，运行 `python3 scripts/bench-agent.py --base-url http://localhost:9000/iceeboot --agent-code demo --requests 4 --concurrency 2`。请把 `demo` 换成测试智能体编码。每次请求新建会话，可能消耗模型与沙箱额度。查看成功数、失败数、首段正文及完成耗时的 P50/P95。要查某个智能体近 24 小时的记录，在 MySQL 8 的同一连接设置 `@agent_code` 并执行[统计 SQL](https://github.com/perfectNB/IceeBoot-backend-java/blob/master/docs/sql/agent-latency.sql)。样本数为零时，耗时为空。
