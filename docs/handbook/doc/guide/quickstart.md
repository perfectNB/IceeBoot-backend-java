# 第一次运行 IceeBoot

## 先看界面

准备 Node.js 20.19 以上的 20.x 或 22.12 以上版本。在前端仓库根目录执行下面的命令。直接克隆时可使用 `git clone https://github.com/perfectNB/IceeBoot-frontend-vue.git`。

```bash
npm ci
npm run dev:mock
```

打开终端打印的本地地址，默认是 http://localhost:4396 。点击「登录」，用演示账号 `admin` 和演示密码 `111111` 进入工作台。演示数据由前端提供，刷新页面可能重置刚创建的记录。

![首页登录入口](../../static/img/console/home.png)

![账号登录表单](../../static/img/console/login.png)

## 再连接自己的后端

1. 克隆 `https://github.com/perfectNB/IceeBoot-backend-java.git`。按[环境配置](../../environment.md)创建专用开发库、导入基础数据、配置 Redis 和签名密钥。
2. 在持有这些环境变量的终端运行 `mvn spring-boot:run`。核对迁移成功后，访问 http://localhost:9000/iceeboot/api/swagger-ui/index.html 。
3. 停止前面的 Mock 服务。在前端根目录的 `.env.local` 设置以下两项，运行 `npm run dev`，用开发库中的账号登录。

```dotenv
VITE_APP_BASE_API=http://localhost:9000/iceeboot
VITE_USE_MOCK=false
```

![Vite 的基础地址与最终请求路径](../../static/img/console/frontend-api.png)

在浏览器网络面板找到 `GET /iceeboot/api/v1/menus/user`，核对它返回的菜单与当前账号一致。如果出现重复的 `/api/api/`，检查基础地址的结尾。后端数据库密码和供应商 Key 都由服务端读取。

## 部署前检查

前端执行 `npm run build`，发布 `dist/`。配置静态服务器在刷新 Vue 路由时回退到 `index.html`，同域 API 路径先交给后端代理。后端分别配置目标环境的 `APP_PROFILE`、数据源、Redis 和密钥，运行 `mvn clean verify` 后启动生成的 JAR。两个仓库各有验证脚本。[检查与排错](../help/faq.md)

## 第一次真实对话

准备好数据库、Redis、后端主密钥和模型连接后，先创建一个只输出文本的智能体，选择模型、保存并发布。用新会话发送“请回复 OK”，核对标题中的发布版本和执行记录。文件处理任务可以在这一步成功后再[接入沙箱](../ai/sandbox.md)。下面是启用记忆后同一页面的示例；要复现两条回执，按[跨会话读写步骤](../ai/memory.md)操作。

![第一次进入对话后可看到的版本、回答和执行入口](../../static/img/console/conversation-receipts.png)
