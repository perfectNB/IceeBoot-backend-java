package com.iceeboot.framework.service.database;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;

import org.springframework.core.io.ClassPathResource;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/** 在数据库锁内校验两阶段的迁移历史，所有已发布的 SQL 和历史行均保持原样。 */
final class AgentMigrationPlan {
    private AgentMigrationPlan() {}

    record Script(int version, String name, String sql, String checksum) {}

    private record Installed(String name, String checksum) {}

    // master 4cae20d 与运行时分支独立发布了 V036–V041。仅认可已知的文件名与原始校验值。
    private static final Map<Integer, Installed> MASTER = Map.of(
            36, new Installed("V036__sandbox_provider.sql",
                    "9be3df7ab605823f5fead82ca005a69d92ec193ace734e51055ce4795d33c77a"),
            37, new Installed("V037__agent_user_memory_lookup.sql",
                    "40efe9afc5efa6eb6be4864b7acbb9fd574b367484c9e4e1d377e814b73a3df7"),
            38, new Installed("V038__memory_entities.sql",
                    "083bef69fde9474436ea717fc2ff7df5b032a534c479351e467a449f1f99854c"),
            39, new Installed("V039__memory_knowledge_permission.sql",
                    "7e46e373d439378c7fc906af95e2b65db77df3e0f38758a730719c15fc0da508"),
            40, new Installed("V040__memory_lifecycle.sql",
                    "59973b1c7521306e8980d6672954c1af9d819de51c72bd4d8844b23493e611fa"),
            41, new Installed("V041__memory_receipt_index.sql",
                    "3270394cbb0e9c8a974c0cfb7c2272a1c314eb6c8e4e204078915b69c374134e"));

    // 保留 master 的编号（含尚未运行的版本），运行时脚本仍按原有依赖顺序执行。
    private static int runtimeVersion(int version) {
        return MASTER.containsKey(version) ? 55 + (version - 36) : version;
    }

    static Map<String, Script> pending(Connection connection, List<String> schema, List<String> permissions)
            throws Exception {
        Map<Integer, Installed> installed = new HashMap<>();
        try (var statement = connection.createStatement();
                var rows = statement.executeQuery("SELECT version, description, checksum FROM t_agent_schema_history")) {
            while (rows.next()) {
                int version = rows.getInt(1);
                var entry = new Installed(rows.getString(2), rows.getString(3));
                if (entry.equals(MASTER.get(version))) continue;
                // 老运行时库已用原编号执行过的脚本只在内存中映射，禁止重复登记。
                if (installed.putIfAbsent(runtimeVersion(version), entry) != null)
                    throw new IceeBootException(ResponseMessage.Agent.SCHEMA_CHECKSUM_MISMATCH);
            }
        }

        var pending = new HashMap<String, Script>();
        var versions = new HashSet<Integer>();
        var digest = MessageDigest.getInstance("SHA-256");
        for (String name : Stream.concat(schema.stream(), permissions.stream()).toList()) {
            int version = runtimeVersion(Integer.parseInt(name.substring(1, 4)));
            if (!versions.add(version))
                throw new IceeBootException(ResponseMessage.Agent.SCHEMA_CHECKSUM_MISMATCH);
            byte[] data = new ClassPathResource("db/agent/" + name).getContentAsByteArray();
            String checksum = HexFormat.of().formatHex(digest.digest(data));
            Installed entry = installed.get(version);
            if (entry == null) {
                pending.put(name, new Script(version, name, new String(data, StandardCharsets.UTF_8), checksum));
            } else if (!entry.equals(new Installed(name, checksum))) {
                throw new IceeBootException(ResponseMessage.Agent.SCHEMA_CHECKSUM_MISMATCH);
            }
        }
        return pending;
    }
}
