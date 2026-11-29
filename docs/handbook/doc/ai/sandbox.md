# 给智能体配置沙箱

**示例目标：** 让一个智能体用 Python 读取上传的 CSV 并生成报表。先在供应商侧准备带 Python 和项目依赖的镜像或模板，记下云端模板标识。IceeBoot 登记的名称和唯一编码只用于选择该配置。

## 后端选择连接

**版本要求**：按模板选择供应商需要后端包含 V036 迁移、前端包含供应商选择框。较早版本使用阿里云 E2B 连接。

| 模板供应商 | 后端进程读取的变量 |
| --- | --- |
| 阿里云 E2B（`aliyun-e2b`） | `ALIYUN_E2B_API_KEY`、`ALIYUN_E2B_API_BASE_URL`、`ALIYUN_E2B_DOMAIN` |
| E2B 兼容服务（`e2b-compatible`） | `E2B_COMPATIBLE_API_KEY`、`E2B_COMPATIBLE_API_BASE_URL`、`E2B_COMPATIBLE_DOMAIN` |

API 地址带 `https://`，沙箱域名只填主机名。地址、域名、Key 和云端模板应属于同一服务与地域。在后端部署环境保存后重启。使用历史模板的部署升级后默认沿用阿里云 E2B。

## 登记、绑定、验证

1. 进入「智能体控制台 → 沙箱模板」，新建模板。填写本地唯一编码（如 `python_reports`），选择供应商，填该供应商的模板 ID。启用模板，设置存活时间，范围 60–3600 秒，默认 600 秒。

![沙箱模板表单，分别选择供应商、供应商模板与存活时间](../../static/img/console/provider-form.png)

2. 编辑目标智能体，在基础信息打开沙箱并选择模板。技能脚本需要环境变量时，在该智能体的环境变量分区配置。保存草稿后运行「技能与环境预检」。真实预检会创建临时实例，检查工作目录及可识别的 Python 或 Node 依赖，然后释放实例。

![沙箱模板列表中的供应商与启用状态](../../static/img/console/templates.png)

![当前智能体的沙箱开关与模板绑定](../../static/img/console/agent-binding.png)

![演示模式下的预检结果，真实环境还需检查远端依赖](../../static/img/console/agent-preflight.png)

3. 发布并建立新会话。上传一份只含测试数据的 CSV，让智能体处理并交付报表，下载后对照原数据。预检能验证准备环境；这一步才验证实际文件传输、脚本执行和产物交付。若预检通过但脚本缺包，在供应商侧更新镜像，核对模板绑定后重新发布。

## 新供应商怎样扩展

实现 `AgentSandboxProvider` 并用唯一编码注册 Spring Bean。注册表根据发布模板的供应商创建工作区，环境预检和运行共用这个选择。实现负责命令、工作区同步、附件、会话隔离和资源释放。模板界面也接受已注册的自定义编码。**当前工作区内置两套 E2B 连接，OpenSandbox 原生协议需要单独适配。** [供应商接口](https://github.com/perfectNB/IceeBoot-backend-java/blob/master/src/main/java/com/iceeboot/framework/service/agent) · [示例镜像目录](https://github.com/perfectNB/IceeBoot-backend-java/blob/master/deploy/e2b)
