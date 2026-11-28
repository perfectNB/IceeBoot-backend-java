package com.iceeboot.generator;

import com.iceeboot.common.annotation.RequirePermission;
import com.iceeboot.common.exception.IceeBootException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.core.annotation.AnnotatedElementUtils;

import javax.tools.ToolProvider;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.*;

class CodeGeneratorTest {
    @TempDir Path project;

    @Test
    void generatedCrudCompilesAndProtectsEveryEndpoint() throws Exception {
        CodeGenerator generator = new CodeGenerator(project);
        generator.generateCode("example", "Class");
        Path classes = Files.createDirectory(project.resolve("classes"));
        var args = new ArrayList<>(List.of("-classpath", System.getProperty("java.class.path"),
                "-d", classes.toString(), "-proc:full"));
        try (var files = Files.walk(project.resolve("src/main/java"))) {
            files.filter(path -> path.toString().endsWith(".java")).forEach(path -> args.add(path.toString()));
        }
        assertThat(ToolProvider.getSystemJavaCompiler().run(null, null, null, args.toArray(String[]::new))).isZero();
        try (var loader = new URLClassLoader(new java.net.URL[]{classes.toUri().toURL()}, getClass().getClassLoader())) {
            var controller = loader.loadClass("com.iceeboot.framework.controller.example.ClassController");
            assertThat(controller.getAnnotation(RequestMapping.class).value()).containsExactly("/v1/class");
            var endpoints = java.util.Arrays.stream(controller.getDeclaredMethods())
                    .filter(method -> AnnotatedElementUtils.hasAnnotation(method, RequestMapping.class)).toList();
            assertThat(endpoints).hasSize(5).allSatisfy(method -> {
                assertThat(method.getAnnotation(RequirePermission.class).dynamic()).isTrue();
                assertThat(method.getGenericReturnType().getTypeName()).doesNotContain("ClassDO");
            });
            var create = controller.getMethod("createClass", loader.loadClass("com.iceeboot.framework.dto.create.example.ClassDTO"));
            assertThat(create.getGenericReturnType().getTypeName()).contains("framework.vo.example.ClassVO");
        }
    }

    @Test
    void existingBusinessFilesArePreserved() throws Exception {
        Path path = project.resolve("src/main/java/com/iceeboot/framework/entity/example/WidgetDO.java");
        Files.createDirectories(path.getParent());
        Files.writeString(path, "existing entity");
        assertThatThrownBy(() -> new CodeGenerator(project).generateCode("example", "Widget"))
                .isInstanceOf(IceeBootException.class);
        assertThatThrownBy(() -> new CodeGenerator(project).deleteCode("example", "Widget"))
                .isInstanceOf(IceeBootException.class).hasMessageContaining("文件不属于");
        assertThat(Files.readString(path)).isEqualTo("existing entity");
        assertThat(project.resolve("src/main/java/com/iceeboot/framework/controller")).doesNotExist();
    }
}
