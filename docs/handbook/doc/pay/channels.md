# 支付、回调与权益发放

接入前先区分三种状态：订单是否创建、支付平台是否确认收款、系统是否已经发放权益。排查「付款后没有到账」时按这三个时间点核对。

| 渠道 | 部署配置与回调 |
| --- | --- |
| YunGouOS | 配置商户号与签名密钥，按环境设置 `YUNGOU_NOTIFY_URL`。 |
| 微信 Native | 启用 `iceeboot.pay.wechat`，配置商户信息、平台公钥、商户私钥及 APIv3 密钥。通知路径为 `/v1/pay/notify/wechat`。 |
| 支付宝当面付 | 启用 `iceeboot.pay.alipay`，配置应用、商户 PID、应用私钥和支付宝公钥。通知路径为 `/v1/pay/notify/alipay`。 |

1. 用平台能访问的 HTTPS 回调地址，并包含反向代理和 `/iceeboot/api` 等实际前缀。在「支付配置」检查可用渠道。
2. 用测试商品创建订单，记下商户订单号。支付后到「支付记录」按订单号查收款状态、渠道和权益处理结果。支付平台的异步通知由后端验签并核对商户、订单和金额。
3. 已确认收款但权益处理失败时，进入明细核对失败原因，并使用具备权限的重试入口。回调失败先核对平台日志、回调可达性和验签配置。

![支付记录按订单、用户、支付状态和时间检索](../../static/img/console/pay.png)

官方渠道默认关闭。Mock 截图用于说明界面，支付联调要在部署方批准的商户测试环境完成。[渠道参数与权益处理](https://github.com/perfectNB/IceeBoot-backend-java/blob/master/docs/payment-channels.md)
