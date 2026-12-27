# 沙箱连接与工作区

## 如何切换

1. 后端启动时执行 V061 和 V062。V061 为沙箱模板补充连接编码并建立连接表，兼容 master 已添加的 provider 列。V062 为超级管理员添加沙箱连接和沙箱实例菜单及相应接口权限。刷新登录权限后进入「Agent 管理」。
2. 原有阿里云 E2B 沿用 `iceeboot.agent.e2b`，连接编码为 `aliyun-e2b`。历史模板和发布快照缺少连接编码时使用此连接。第二套兼容配置可用 `iceeboot.agent.compatible-e2b`，编码为 `e2b-compatible`。内置连接在服务端维护。
3. 在「沙箱连接」中创建其他连接。地址和域名必须预先加入后端允许列表。保存后可改名称、启停和更新密钥。修改地址或引擎请新建连接。编辑时密钥留空保留现值。不要在管理地址中填写凭据。数据库凭据使用现有 Agent 加密主密钥，轮换时一并处理。
4. 「测试连接」只检查平台管理接口或本机 Docker 服务。进入「沙箱模板」选择连接并填写模板或镜像，在智能体配置中选择该模板。用「技能与环境预检」检查实际启动和工具环境，预检可能产生云端费用。
5. 重新发布智能体，创建新会话验证新连接。已有会话仍绑定原发布快照。停用连接会阻止引用它的后续调用，已运行的实例按原生命周期结束。不会自动回退到其他账号或宿主机。回滚时选择原模板并重新发布。

## 引擎和限制

| 引擎 | 模板标识 | 按需启动 | 空闲复用、自动续期 |
| --- | --- | --- | --- |
| 阿里云 E2B 或兼容服务 | 平台已有模板 ID | 支持 | 支持 |
| OpenSandbox | 服务端允许的镜像名 | 支持 | 每轮独立，无续期 |
| Docker | 本机已有且允许的镜像名 | 支持 | 每轮独立，无续期 |

- 「沙箱实例」显示能解析的 E2B 连接中最近 500 条活动或空闲记录。仅空闲实例允许手动回收。连接、凭据、用户、智能体、会话、版本、模板和环境参与复用隔离。更换凭据前先回收旧账号的空闲实例。
- OpenSandbox 的管理地址填写服务根地址，不带末尾斜杠和 `/v1`。适配器使用 [生命周期 API](https://github.com/alibaba/OpenSandbox/blob/main/specs/sandbox-lifecycle.yml) 与 [execd API](https://github.com/opensandbox-group/OpenSandbox/blob/main/specs/execd-api.yaml)，要求同源服务端代理和 44772 端口。只支持 ingress 直连的部署需单独适配。镜像需提供 shell、tail、tar 和任务依赖。
- Docker 默认关闭。仅在可信、隔离的执行节点开启，需要后端进程能访问 Docker CLI 和守护进程。使用本机镜像，禁止自动拉取，关闭网络、移除 capabilities，限制 128 个进程。Docker 与 OpenSandbox 默认 1 核、512 MiB。Docker 进程异常退出后应检查遗留容器。
- 开启按需启动后，纯对话可跳过实例创建。命令、工作区访问和需同步的附件会触发启动。执行失败不会重放命令。

## 服务端配置示例

只配置实际需要的部分。下面为示例值，不含真实凭据。

```yaml
iceeboot:
  agent:
    sandbox-endpoints:
      - https://api.e2b.example.com
      - https://sandbox.example.com
    sandbox-domains:
      - e2b.example.com
    sandbox-images:
      - python:3.11-slim
    docker-sandbox-enabled: false
```

## 可选的持久目录

按连接启用，默认关闭。使用专用私有桶，后端凭据限制在所需前缀内。阿里云 OSS 使用 `aliyun`，MinIO 使用 `minio`。启用前确认该连接使用的模板和历史发布版本空闲保留时间为 0。推荐创建专用连接，避免影响历史会话。

```yaml
iceeboot:
  agent:
    sandbox-storage:
      provider: aliyun
      connections: [analysis-cloud]
      endpoint: ${SANDBOX_STORAGE_ENDPOINT}
      bucket: ${SANDBOX_STORAGE_BUCKET}
      access-key-id: ${SANDBOX_STORAGE_ACCESS_KEY_ID}
      access-key-secret: ${SANDBOX_STORAGE_ACCESS_KEY_SECRET}
```

- 启用后，根任务启动沙箱时恢复 `/home/user/workspace/persistent/`，最终输出通过校验后保存目录快照。采用按轮同步，无实时挂载。预检、子任务和没有启动沙箱的对话跳过同步。不要把密钥写入持久目录。
- 对象前缀为 `iceeboot/workspaces/v1/`，按连接、智能体、发布版本、用户和会话分隔。每个范围保存一份最新归档。跨会话、跨版本不会继承。桶生命周期由运维配置，清理会话时需单独考虑对象保留期限。
- 每份 tar 归档最多 8 MiB、256 项（含目录），仅支持普通文件和目录。传输错误或非法归档会使本轮同步失败。附件和主动交付的文件继续按原有会话权限保存在数据库。
- 验证时可在第一轮写入 `persistent/note.txt` 和 `temp.txt`，随后在同一会话的新实例中检查前者存在、后者不存在。

## 扩展和测试

新增引擎时实现 `AgentSandboxProvider` 并注册为 Spring Bean。连接读取、校验、引擎分派和工作区同步分别由 `SandboxConnections`、`AgentSandboxRegistry`、`SandboxEngines`、`WorkspaceSync` 负责。管理接口不返回 SDK 状态或密钥。新增可登记引擎时同步补充管理表单和协议测试。

运行 `scripts/verify-storage.sh` 使用一次性 MySQL 和 Redis。设置 `ICEEBOOT_TEST_DOCKER_IMAGE` 为本机已有的 Python 镜像可额外验证 Docker 执行、文件传输和跨实例恢复。OpenSandbox 协议使用本地模拟服务，云端连接请在自己的环境单独预检。
