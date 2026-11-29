# 配置菜单、路由和接口授权

以在「系统管理」下新增「巡检记录」为例。把前后端两个仓库加入同一个 AI 编程工作区，复制下面这段需求。这个示例要同时交付页面、后端列表接口和数据库迁移，因此在另一套环境部署时，同一份菜单也能随版本到位。

```text
先阅读前后端 AGENTS.md 和相邻系统管理模块，再添加“系统管理 → 巡检记录”。
页面 /admin/system/inspection-records，路由名和组件名 InspectionRecords；
实现前端页面与列表请求、后端 GET /v1/inspections，返回分页数据。
页面查看权限 system:inspection:view，列表接口权限 system:inspection:list:api。
后端按既有包结构分层，Controller 用 @RequirePermission(dynamic = true)；
分页请求用请求对象，响应复用项目 R 和 VO。
用新的可重复执行版本迁移登记菜单、权限、关联和目标角色，并注册迁移。
默认只给 superAdmin；如果需要普通角色，请列出角色编码供我指定。
前端用接口返回的菜单构造路由，复用 src/api 请求封装。同步维护权限目录与相关测试。
给出修改文件、迁移 SQL 和管理员/无权限账号的验收步骤。只在开发库验证。
```

审查 AI 的结果时，对照下面三个地方。截图以框架已有的「用户管理」及其列表权限为参照，「巡检记录」是交给 AI 新增的示例。只是向既有页面开放某个角色时，也可以直接在管理台修改授权。

1. **系统管理 → 菜单管理。** 检查 `t_menu` 的父菜单、唯一名称 `InspectionRecords`、标题「巡检记录」、路径、组件、启用状态及查看权限。前端在 `src/pages/**/*.vue` 中按组件名解析页面。表中的 `component` 应能匹配新增页面文件，省略 `.vue` 后缀。

   ![菜单编辑器中核对父菜单、路径、组件及显示状态](../../static/img/console/menu-editor.png)

2. **系统管理 → 权限管理。** 菜单或按钮权限控制前端入口。API 权限在 `t_permission` 中用 `type=api`、`method=GET`、`path=/v1/inspections`、`code=system:inspection:list:api` 绑定。路径不含主机、`/iceeboot/api` 或查询参数。写接口另设权限；只给列表权限的角色不能因此修改数据。

   ![接口权限编辑器中核对类型、权限编码、HTTP 方法和路径](../../static/img/console/permission-editor.png)

3. **系统管理 → 角色管理。** 查看角色的菜单授权与权限授权，它们分别对应 `t_role_menu` 和 `t_role_permission`。普通角色需要目标菜单及父级入口，还要有页面和接口所需权限。新增迁移应按角色编码关联，无须写死部署环境中的数字 ID。

   ![角色菜单授权中勾选父菜单和页面入口](../../static/img/console/role-menus.png)

   ![角色权限配置中选择角色可使用的权限](../../static/img/console/role-permissions.png)

**验收。** 检查新脚本位于 [db/agent](https://github.com/perfectNB/IceeBoot-backend-java/blob/master/src/main/resources/db/agent)，并已加入 [迁移清单](https://github.com/perfectNB/IceeBoot-backend-java/blob/master/src/main/java/com/iceeboot/framework/service/database/MigrationCatalog.java) 的对应清单。新增受保护接口还要更新 [接口权限目录](https://github.com/perfectNB/IceeBoot-backend-java/blob/master/src/test/resources/rbac/permission-catalog.json)。在开发库启动服务后核对版本记录，重新登录管理员账号，从菜单打开页面并加载数据。再用未授权账号直接请求同一接口，验证业务响应拒绝访问。按钮变灰或菜单隐藏只能验证前端展示。[项目权限约定](https://github.com/perfectNB/IceeBoot-backend-java/blob/master/docs/framework-permissions-20261111.md)

## 修改后如何验证

记录两个测试账号的角色，在同一个开发环境做三项检查。管理员能从菜单进入并查到列表；只读账号能读取、不能修改；移除接口权限后，直接请求原接口也应遭到服务端拒绝。权限调整后重新获取登录状态，再检查菜单树。排查时将请求的 HTTP 方法、相对路径、角色编码和业务响应码放在同一份记录里。
