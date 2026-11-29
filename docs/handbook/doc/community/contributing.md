# 贡献代码与维护文档

1. 按影响范围选择仓库。菜单或接口契约改动常常同时涉及前后端，先读对应仓库的 `AGENTS.md` 与相邻模块代码。
2. 后端沿用 Controller、Service、DO、Mapper、DTO/VO 分层。新增数据库字段或接口权限时增加可重复执行的版本迁移。前端共享请求层，真实与 Mock 模式保持路径、类型、分页及授权语义一致。
3. 分别在有改动的前后端仓库执行 `sh scripts/verify.sh`。后端运行约定检查与 Maven 验证，前端运行测试、ESLint、类型检查和生产构建。真实云沙箱、支付与消息发送单独记录测试环境和结果。
4. 文档截图在独立 Mock 会话中采集，保留足以辨认菜单、字段和状态的区域。新增文章要同步更新侧栏、相对链接和截图说明。

## 本地阅读文档站

在文档仓库根目录运行 `python3 -m http.server 8000 --bind 127.0.0.1`，访问 http://127.0.0.1:8000 。Docsify 在浏览器中读取 Markdown，默认主题及插件从 CDN 加载。部署时把本仓库的 index.html、Markdown、侧栏和 static 目录一起发布。前端部署可通过 `VITE_DOCS_URL` 指定此站点。

[前端开发约定](https://github.com/perfectNB/IceeBoot-frontend-vue/blob/master/AGENTS.md) · [后端开发约定](https://github.com/perfectNB/IceeBoot-backend-java/blob/master/AGENTS.md)
