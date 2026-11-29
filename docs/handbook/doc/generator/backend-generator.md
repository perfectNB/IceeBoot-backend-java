# 生成 Java CRUD 代码

## 项目内生成器

要为 IceeBoot 增加业务模块，可以在 IDE 运行后端 `com.iceeboot.generator.CodeGenerator` 的 `main`。工作目录选后端仓库根目录，程序参数示例为 `inspection InspectionRecord`，两个参数分别是模块名和实体名，均使用合法 Java 标识符。

生成器读取 `src/main/resources/templates`，在 `framework` 下生成 Controller、Service 接口和实现、Mapper、DO、创建/更新 DTO、查询对象、VO，以及资源目录里的 Mapper XML。生成前检查目标文件是否已存在。先在独立分支查看改动，再补业务字段、校验、查询、事务、版本迁移与授权。[生成器源码](https://github.com/perfectNB/IceeBoot-backend-java/blob/master/src/main/java/com/iceeboot/generator/CodeGenerator.java)

## 管理台中的通用 Java 模板

打开「代码生成 → 后端增删改查」，填写模块名称、包名、表名、作者和字段。选择需要的输出，例如 Entity、Mapper、Service、Controller，再预览生成的源码。这一页在浏览器中按表单生成预览；项目内生成器才按 IceeBoot 目录写入磁盘。

![管理台中的 Java 模板表单与输出配置](../../static/img/console/backend.png)

**联调检查。** 对照实际后端的 `R`、分页结构、批量删除请求、DTO/VO 和路径。生成代码后在开发库创建对应业务表，安装接口权限和菜单映射，执行后端 `sh scripts/verify.sh`。再用真实分页列表检验第一页、空结果和无权限三种情况。[菜单配置范例](../auth/permission.md)
