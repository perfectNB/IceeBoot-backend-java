# 配置邮件渠道并验证投递

「三方管理 → 邮件管理」维护供应商和 SMTP 凭据。测试前准备一个已开通 SMTP 的发件账户和你能检查的收件箱。

![邮件服务商与密钥管理入口](../../static/img/console/email.png)

1. 选择邮件厂商，进入密钥管理。填写发件邮箱、SMTP 授权凭据、主机、端口、发件人名称和加密方式，保存并启用。端口和 SSL/TLS 组合按该服务商的要求设置。
2. 用有发送权限的账号发送一封纯文本邮件，填写收件人、主题和正文。确认业务响应里的 `success` 和投递标识。批量发送时逐个核对 `sendResults`。
3. 使用同一渠道和消息 ID 查询状态，并在目标邮箱确认收到。供应商受理、实际送达和进入垃圾箱分别检查。认证失败先核对 SMTP 授权码和 TLS，超时先从运行后端的网络验证主机与端口。

| 操作 | 后端相对路径 |
| --- | --- |
| 查询渠道配置 | `GET /v1/email-keys` |
| 发信 | `POST /v1/emails/send` |
| 查询消息状态 | `POST /v1/emails/status` |

联调用的发送请求可按 `keyId` 或 `provider` 选择连接，文本邮件包含 `toEmail`、`subject`、`textContent`。Mock 模式返回模拟结果。[邮件请求和响应字段](https://github.com/perfectNB/IceeBoot-frontend-vue/blob/master/src/api/email.ts)
