# 生成 Vue 列表、表单与请求

用「巡检记录」举例。打开「代码生成 → 前端增删改查」，填写文件名 `InspectionRecord`、页面标题和描述。在字段配置中增加记录编号、名称、状态等字段，并选择哪些可查询、可编辑、在表格展示或为必填项。已有字段清单可以使用 JSON 导入并预览。

![前端生成器中的基本信息、字段与 API 选项](../../static/img/console/frontend.png)

1. 选择需要的查询、新增、更新、删除等接口。生成后逐项检查类型定义、页面、API 封装、Mock 数据和 Mock 服务。让页面导入项目内的 `src/api`。
2. 确认列表请求的分页参数与 Controller 一致。核对主键类型、响应的 `records` 与 `total`、更新与批量删除参数，并给每个操作配置实际权限码。
3. 先在 Mock 模式覆盖列表筛选、空结果和编辑表单，再在真实模式复核 API 权限及数据库结果。把菜单、路由组件、角色关联随同一功能版本交付。

「前端生成测试代码」是独立入口。生成或预览的内容仍需按项目真实契约补充断言。提交前在前端仓库运行 `sh scripts/verify.sh`。[生成逻辑](https://github.com/perfectNB/IceeBoot-frontend-vue/blob/master/src/pages/admin/codegen/generators) · [后端模板对接](backend-generator.md)
