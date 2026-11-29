# 在开发库配置 MySQL、Redis 和启动变量

后端默认监听 9000，前端开发服务默认监听 4396。真实登录需要 Java 21、Maven、MySQL 和 Redis。只体验界面时直接按[快速启动](doc/guide/quickstart.md)运行前端 Mock。

## 1. 准备 MySQL 和 Redis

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

![在隔离 MySQL 中导入 iceeboot.sql 后，查询当前库和基础表数量](static/img/console/database-setup.png)

确保 Redis 可以从**运行后端的环境**连接。无密码的本地实例可执行 `redis-cli -h 127.0.0.1 -p 6379 PING`，预期返回 `PONG`。使用密码或 ACL 的实例可用 `redis-cli --user <用户名> --askpass PING`。Docker 中的 `127.0.0.1` 指向当前容器，使用 Compose 时填写实际服务名和容器端口。

## 2. 配好环境，启动并第一次登录

[application.yml](https://github.com/perfectNB/IceeBoot-backend-java/blob/master/src/main/resources/application.yml) 通过 `APP_PROFILE` 选择 [test](https://github.com/perfectNB/IceeBoot-backend-java/blob/master/src/main/resources/application-test.yml)、[dev](https://github.com/perfectNB/IceeBoot-backend-java/blob/master/src/main/resources/application-dev.yml) 或 [prod](https://github.com/perfectNB/IceeBoot-backend-java/blob/master/src/main/resources/application-prod.yml)，默认使用 `test`。下面的变量放进启动终端，或者放进 IDEA 的运行配置 → **环境变量**。先把示例密码和密钥替换成自己的值。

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

- 生成签名密钥和加密密钥时，分别运行一次 `openssl rand -base64 32`，保存各自结果并在后续启动时复用。模型 API Key、工具请求头和智能体沙箱环境变量以加密形式保存。丢失解密密钥会影响已有配置的读取。[密钥轮换说明](https://github.com/perfectNB/IceeBoot-backend-java/blob/master/docs/agent-maintenance-20261111.md)
- `REDIS_USERNAME`、`REDIS_PASSWORD` 按 Redis 实例填写。示例对应默认账号、无密码的本机开发实例。示例 JDBC 地址中的非 TLS 选项仅用于本机开发。
- `test` 和 `prod` 配置读取 `YUN_GOU_OS_MCH_ID`、`YUN_GOU_OS_KEY`，登录和支付服务启动时会注入它们。上例的占位值仅供本机启动和账号密码登录；联调相关微信或支付渠道时，改用真实的商户配置。生产凭据由部署环境注入。

![test 配置中数据源及 Redis 属性与启动环境变量的对应关系](static/img/console/backend-connections.png)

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

## 已有环境升级

**版本要求**：按模板选择供应商需要后端包含 V036 迁移、前端包含供应商选择框。较早版本使用阿里云 E2B 连接。

先在开发库副本演练迁移并核对账号、角色和菜单，再升级已有环境。逐个确认版本脚本、加密主密钥和备份能一起恢复。迁移历史里的版本与校验和一一对应；已经发布的脚本有更正时，新增版本。当前沙箱供应商字段由 V036 添加，旧模板的默认编码为 `aliyun-e2b`。[迁移目录](https://github.com/perfectNB/IceeBoot-backend-java/blob/master/src/main/resources/db/agent)
