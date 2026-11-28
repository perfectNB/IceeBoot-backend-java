package com.iceeboot.generator;

import com.iceeboot.common.exception.IceeBootException;
import org.beetl.core.Configuration;
import org.beetl.core.GroupTemplate;
import org.beetl.core.Template;
import org.beetl.core.resource.ClasspathResourceLoader;

import javax.lang.model.SourceVersion;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Scanner;
import java.util.regex.Pattern;

/** 按项目分层生成 CRUD 模块。模板与生成路径共用一份清单。 */
public class CodeGenerator {
    private static final String BASE_PACKAGE = "com.iceeboot.framework";
    private static final String LEGACY_PACKAGE = "com.iceeboot.project.iceeboot_test";
    private static final Pattern FIELD = Pattern.compile("(?m)^\\s*(?:public|protected|private)\\s+(?!static |final )[^;{}()]+;");

    private final Path project;
    private final GroupTemplate templates;

    public CodeGenerator() {
        this(Path.of("."));
    }

    CodeGenerator(Path project) {
        this.project = project;
        try {
            templates = new GroupTemplate(new ClasspathResourceLoader("templates/"), Configuration.defaultConfiguration());
        } catch (Exception e) {
            throw new IceeBootException("初始化模板引擎失败", e);
        }
    }

    private Map<String, Path> outputs(String module, String entity, boolean legacy) {
        if (!SourceVersion.isName(module) || module.contains(".") || !SourceVersion.isName(entity) || entity.contains(".")) {
            throw new IceeBootException("模块名和实体名必须是有效的 Java 标识符");
        }
        String base = legacy ? LEGACY_PACKAGE : BASE_PACKAGE;
        Path java = project.resolve("src/main/java").resolve(base.replace('.', '/'));
        String dtoModule = legacy ? "" : module + "/";
        Map<String, Path> files = new LinkedHashMap<>();
        files.put("controller", java.resolve("controller/" + module + "/" + entity + "Controller.java"));
        files.put("service", java.resolve("service/" + module + "/I" + entity + "Service.java"));
        files.put("serviceImpl", java.resolve("service/" + module + "/impl/" + entity + "ServiceImpl.java"));
        files.put("mapper", java.resolve("mapper/" + module + "/" + entity + "Mapper.java"));
        files.put("entity", java.resolve("entity/" + module + "/" + entity + "DO.java"));
        files.put("createDto", java.resolve("dto/create/" + dtoModule + entity + "DTO.java"));
        files.put("updateDto", java.resolve("dto/update/" + dtoModule + entity + "UpdateDTO.java"));
        files.put("vo", java.resolve("vo/" + module + "/" + entity + "VO.java"));
        files.put("query", java.resolve("query/" + module + "/" + entity + "Query.java"));
        files.put("mapperXml", project.resolve("src/main/resources/mapper/" + module + "/" + entity + "Mapper.xml"));
        return files;
    }

    public void generateCode(String module, String entity) {
        Map<String, Path> files = outputs(module, entity, false);
        var variables = Map.of("packageName", module, "entityName", entity,
                "lowerEntityName", Character.toLowerCase(entity.charAt(0)) + entity.substring(1),
                "basePackage", BASE_PACKAGE, "author", "CodeIcee", "date", LocalDate.now().toString());
        List<Path> created = new ArrayList<>();
        try {
            for (Path path : files.values()) {
                if (Files.exists(path)) throw new IceeBootException("生成目标已存在：" + path);
            }
            for (var entry : files.entrySet()) {
                Template template = templates.getTemplate(entry.getKey() + ".btl");
                template.binding(variables);
                String content = template.render();
                Path path = entry.getValue();
                Files.createDirectories(path.getParent());
                Files.createFile(path);
                created.add(path);
                Files.writeString(path, content);
            }
        } catch (IOException | RuntimeException failure) {
            for (Path path : created) {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException cleanup) {
                    failure.addSuppressed(cleanup);
                }
            }
            throw new IceeBootException("生成代码失败：" + failure.getMessage(), failure);
        }
    }

    /** 保留旧生成目录的清理入口，覆盖过的业务实体仍可在本次交互中恢复。 */
    public void deleteCode(String module, String entity) {
        Map<String, Path> files = outputs(module, entity, false);
        Map<String, Path> legacy = outputs(module, entity, true);
        if (Files.exists(legacy.get("entity"))) {
            if (Files.exists(files.get("entity"))) throw new IceeBootException("新旧生成目录均有同名实体，请手动核对文件");
            files = legacy;
        }
        var input = new Scanner(System.in);
        try {
            Path model = files.get("entity");
            boolean hasFields = Files.exists(model) && FIELD.matcher(Files.readString(model)).find();
            System.out.printf("确定删除 %s 中的 %s 模块文件？%s (Y/N)%n", module, entity,
                    hasFields ? "实体包含业务字段。" : "");
            if (!confirmed(input)) return;
            Map<Path, byte[]> backups = new LinkedHashMap<>();
            for (Path path : files.values()) {
                if (Files.exists(path)) backups.put(path, Files.readAllBytes(path));
            }
            List<Path> deleted = new ArrayList<>();
            try {
                for (Path path : backups.keySet()) {
                    Files.delete(path);
                    deleted.add(path);
                }
            } catch (IOException failure) {
                for (Path path : deleted) {
                    try {
                        Files.write(path, backups.get(path), StandardOpenOption.CREATE_NEW);
                    } catch (IOException restore) {
                        failure.addSuppressed(restore);
                    }
                }
                throw failure;
            }
            if (hasFields) {
                System.out.println("是否恢复刚才删除的文件？(Y/N)");
                if (confirmed(input)) {
                    for (var entry : backups.entrySet()) {
                        Files.write(entry.getKey(), entry.getValue(), StandardOpenOption.CREATE_NEW);
                    }
                    return;
                }
            }
            for (Path parent : deleted.stream().map(Path::getParent).distinct().toList()) {
                try {
                    Files.delete(parent);
                } catch (java.nio.file.DirectoryNotEmptyException ignored) {
                    // 同包的其他实体仍在使用此目录。
                }
            }
        } catch (IOException failure) {
            throw new IceeBootException("删除代码失败", failure);
        }
    }

    private static boolean confirmed(Scanner input) {
        if (!input.hasNextLine()) return false;
        String answer = input.nextLine().trim();
        return "y".equalsIgnoreCase(answer) || "yes".equalsIgnoreCase(answer);
    }

    public static void main(String[] args) {
        if (args.length == 0) {
            new CodeGenerator().generateCode("user", "User");
        } else if (args.length == 2) {
            new CodeGenerator().generateCode(args[0], args[1]);
        } else {
            throw new IceeBootException("请提供模块名和实体名");
        }
    }
}
