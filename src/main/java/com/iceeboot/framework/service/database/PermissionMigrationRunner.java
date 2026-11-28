package com.iceeboot.framework.service.database;

import lombok.RequiredArgsConstructor;

import org.springframework.boot.*;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Service;

/** RBAC 表初始化完成后升级菜单、接口权限与关联。 */
@Service
@RequiredArgsConstructor
@Order(Ordered.HIGHEST_PRECEDENCE + 200)
public class PermissionMigrationRunner implements ApplicationRunner {
    private final SchemaMigrationService migrations;

    @Override
    public void run(ApplicationArguments args) {
        migrations.migratePermissions();
    }
}
