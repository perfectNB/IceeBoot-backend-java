package com.iceeboot.framework.service.database;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import lombok.extern.slf4j.Slf4j;

import lombok.RequiredArgsConstructor;

import org.springframework.boot.*;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.*;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.*;
import java.util.*;
import java.util.regex.*;

import javax.sql.DataSource;

/** 框架数据库版本管理。MySQL DDL 隐式提交，按列/索引元数据恢复未完成升级。 */
@Slf4j
@Service
@RequiredArgsConstructor
@Order(Ordered.HIGHEST_PRECEDENCE)
public class SchemaMigrationService implements ApplicationRunner {
    private final DataSource source;
    @Override
    public void run(ApplicationArguments args) {
        migrateSchema();
    }

    public void migrateSchema() {
        migrate(MigrationCatalog.forPhase(MigrationCatalog.Phase.SCHEMA));
    }

    public void migratePermissions() {
        migrate(MigrationCatalog.forPhase(MigrationCatalog.Phase.PERMISSIONS));
    }

    private synchronized void migrate(List<MigrationCatalog.Script> migrations) {
        try (Connection connection = source.getConnection()) {
            boolean mysql =
                    connection
                            .getMetaData()
                            .getDatabaseProductName()
                            .toLowerCase(Locale.ROOT)
                            .contains("mysql");
            String lock = "iceeboot:agent:" + connection.getCatalog();
            boolean acquired = false;
            try {
                if (mysql) {
                    try (var s = connection.prepareStatement("SELECT GET_LOCK(?,30)")) {
                        s.setString(1, lock);
                        try (var rs = s.executeQuery()) {
                            acquired = rs.next() && rs.getInt(1) == 1;
                        }
                    }
                    if (!acquired)
                        throw new IceeBootException(ResponseMessage.Database.SCHEMA_LOCK_FAILED);
                }
                try (var statement = connection.createStatement()) {
                    statement.execute(
                            "CREATE TABLE IF NOT EXISTS t_agent_schema_history(version INT NOT NULL"
                                + " PRIMARY KEY,description VARCHAR(160) NOT NULL,checksum"
                                + " VARCHAR(64) NOT NULL,installed_at TIMESTAMP NOT NULL DEFAULT"
                                + " CURRENT_TIMESTAMP)");
                }
                for (var migration : migrations) {
                    log.debug("检查数据库迁移 {}", migration.name());
                    apply(connection, migration);
                }
            } finally {
                if (acquired)
                    try (var s = connection.prepareStatement("SELECT RELEASE_LOCK(?)")) {
                        s.setString(1, lock);
                        s.execute();
                    }
            }
        } catch (IceeBootException e) {
            throw e;
        } catch (Exception e) {
            log.error("数据库迁移失败，异常类型 {}", e.getClass().getName());
            throw new IceeBootException(ResponseMessage.Database.SCHEMA_MIGRATION_FAILED, e);
        }
    }

    private void apply(Connection c, MigrationCatalog.Script migration) throws Exception {
        String name = migration.name();
        int version = migration.version();
        String sql =
                new ClassPathResource("db/agent/" + name)
                        .getContentAsString(StandardCharsets.UTF_8);
        String checksum =
                HexFormat.of()
                        .formatHex(
                                MessageDigest.getInstance("SHA-256")
                                        .digest(sql.getBytes(StandardCharsets.UTF_8)));
        try (var statement =
                c.prepareStatement("SELECT checksum FROM t_agent_schema_history WHERE version=?")) {
            statement.setInt(1, version);
            try (var rs = statement.executeQuery()) {
                if (rs.next()) {
                    if (!checksum.equals(rs.getString(1)))
                        throw new IceeBootException(ResponseMessage.Database.SCHEMA_CHECKSUM_MISMATCH);
                    return;
                }
            }
        }
        if (migration.before() != null) migration.before().run(c);
        // V011 依赖基础 RBAC 表，必须在 DatabaseInitService 完成后执行，DDL 不包在事务里。
        boolean transactional = migration.transactional();
        if (transactional) c.setAutoCommit(false);
        try {
            for (String statement : sql.replaceAll("(?m)^--[^\n]*", "").split(";")) {
                String ddl = statement.trim();
                if (ddl.isEmpty() || alreadyApplied(c, ddl)) continue;
                ScriptUtils.executeSqlScript(
                        c, new ByteArrayResource((ddl + ";").getBytes(StandardCharsets.UTF_8)));
            }
            if (migration.after() != null) migration.after().run(c);
            try (var statement =
                    c.prepareStatement(
                            "INSERT INTO t_agent_schema_history(version,description,checksum)"
                                    + " VALUES(?,?,?)")) {
                statement.setInt(1, version);
                statement.setString(2, name);
                statement.setString(3, checksum);
                statement.executeUpdate();
            }
            if (transactional) c.commit();
        } catch (Exception e) {
            if (transactional) c.rollback();
            throw e;
        } finally {
            if (transactional) c.setAutoCommit(true);
        }
    }

    private boolean alreadyApplied(Connection c, String sql) throws SQLException {
        Matcher column =
                Pattern.compile("(?is)^ALTER TABLE (\\w+) ADD COLUMN (\\w+) .*").matcher(sql);
        if (column.matches()) return hasColumn(c, column.group(1), column.group(2));
        Matcher add =
                Pattern.compile("(?is)^ALTER TABLE (\\w+) ADD (?:UNIQUE )?INDEX (\\w+).*").matcher(sql);
        if (add.matches()) return hasIndex(c, add.group(1), add.group(2));
        Matcher drop = Pattern.compile("(?is)^ALTER TABLE (\\w+) DROP INDEX (\\w+).*").matcher(sql);
        return drop.matches() && !hasIndex(c, drop.group(1), drop.group(2));
    }

    static boolean hasColumn(Connection c, String table, String name) throws SQLException {
        for (String candidate : List.of(table, table.toUpperCase(Locale.ROOT)))
            try (var rs = c.getMetaData().getColumns(c.getCatalog(), null, candidate, null)) {
                while (rs.next())
                    if (name.equalsIgnoreCase(rs.getString("COLUMN_NAME"))) return true;
            }
        return false;
    }

    private boolean hasIndex(Connection c, String table, String name) throws SQLException {
        for (String candidate : List.of(table, table.toUpperCase(Locale.ROOT)))
            try (var rs =
                    c.getMetaData().getIndexInfo(c.getCatalog(), null, candidate, false, false)) {
                while (rs.next())
                    if (name.equalsIgnoreCase(rs.getString("INDEX_NAME"))
                            || (c.getMetaData().getDatabaseProductName().equals("H2")
                                    && rs.getString("INDEX_NAME") != null
                                    && rs.getString("INDEX_NAME")
                                            .toUpperCase(Locale.ROOT)
                                            .startsWith(name.toUpperCase(Locale.ROOT) + "_INDEX_")))
                        return true;
            }
        return false;
    }
}
