# 智能体目录与草稿升级指南

## 跨分支升级

主分支和智能体运行时分支分别发布过 V036–V041。主分支的沙箱与记忆迁移保留 36–41，运行时分支的同号脚本在新安装时依次登记为 55–60，仍按原依赖顺序执行。后续新脚本从 V061 开始。已按 36–41 登记的运行时脚本会按原文件名和校验值识别，无需重跑或修改历史表。

升级前核对 `t_agent_schema_history` 的 `version`、`description` 和 `checksum`。启动时会在执行新脚本前校验两阶段的历史。遇到未知同号脚本、重复登记或校验失败时，请对照原发布包和备份排查，保留原始记录。

## 部署顺序

1. 备份数据库。V053 给智能体草稿增加版本号，现有记录从 1 开始。V054 首次按智能体和运行开始日汇总历史账本，大表应先在备份副本上评估耗时和空间。
2. 暂停接收新的智能体调用，等待在途任务结束，停止所有旧后端节点及定时任务。旧代码不会维护每日汇总，升级时避免新旧节点混写。
3. 启动一个新后端节点，等待启动迁移完成。核对 `t_agent_schema_history` 中的 53 和 54，再启动其他新节点、更新前端并恢复流量。迁移异常时保持停写，修复后重新启动。V054 只补缺失的分组，不能修正旧节点继续写入导致的已有分组偏差。
4. 若需要回滚到旧后端，先停写并回退前端。恢复旧版本写入后，再次升级前须按原账本重新核对并修复受影响日期的统计。

在停写的数据库副本上可用以下 SQL 核对两组累计值。大表执行时会扫描历史记录。

```sql
SELECT COUNT(*) AS runs, SUM(input_tokens), SUM(output_tokens), SUM(cached_tokens)
FROM t_agent_run WHERE del_flag = 0
UNION ALL
SELECT COALESCE(SUM(run_count), 0), SUM(input_tokens), SUM(output_tokens), SUM(cached_tokens)
FROM t_agent_run_daily;
```

## 客户端兼容

- `GET /api/v1/agent-console/agents` 不带参数时保留列表响应。传 `pageNum` 获取分页结果，可加 `pageSize`（默认 20，最大 100）、`keyword`、`published`。下拉选择器使用 `view=options`，仅返回 ID、编码、名称和生效版本号。
- 更新草稿时回传 `draftRevision`。有记忆策略写权限的管理员可随同提交 `privatePolicy` 和 `sharedPolicy`，任何一项失败时整笔回滚。发布时传保存后的 `draftRevision` 和编辑时看到的 `activeReleaseId`，未发布时使用空字符串。收到冲突码 409 后先保留本地修改，刷新并核对版本，避免自动重试覆盖他人修改。旧客户端省略版本信息时无法检测整个编辑期间的冲突。
- Redis 管理分页使用 SCAN，保留总数需要遍历整个键空间。并发修改时跨页结果可能变动。字符串预览限制为 16 KiB，集合最多预览 100 项，单个集合元素仍可能很大。

## 运行参数

以下为默认值，按可用数据库连接和模型限额调整。记忆提取按用户顺序执行，重试期间该用户的后续任务等待。知识库并发上限作用于单次统一检索。

```yaml
iceeboot:
  agent:
    memory-worker:
      concurrency: 2
      batch-size: 2
      interval-seconds: 3
      timeout-seconds: 120
      max-attempts: 3
    knowledge-concurrency: 2
    knowledge-timeout-seconds: 10
    transient-retention-days: 1
```

临时记录至少保留一天。每轮最多清理 500 条已消费且过期的交互和 1000 条终态任务事件块，对话、执行和计费账本保留。

## 集成验证

准备 JDK 21、Maven、Docker 和 OpenSSL，在后端仓库运行 `sh scripts/verify-storage.sh`。脚本使用临时 MySQL 与 Redis，端口仅绑定本机，测试结束后删除实例。默认镜像为 `mysql:8.4` 和 `redis:7-alpine`，可用 `MYSQL_IMAGE` 与 `REDIS_IMAGE` 覆盖。Redis 镜像需默认在容器内监听 6379 端口。不要将测试指向已有数据库。
