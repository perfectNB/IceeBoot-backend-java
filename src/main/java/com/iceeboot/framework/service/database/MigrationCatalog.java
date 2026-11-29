package com.iceeboot.framework.service.database;

import java.sql.Connection;
import java.util.List;
import java.util.stream.Stream;

/** 两个阶段都按数据库版本排序。已发布脚本沿用原目录、版本号和校验和。 */
final class MigrationCatalog {
    private MigrationCatalog() {}

    enum Phase { SCHEMA, PERMISSIONS }

    @FunctionalInterface
    interface Callback {
        void run(Connection connection) throws Exception;
    }

    record Script(String name, Phase phase, boolean transactional, Callback before, Callback after) {
        int version() {
            return Integer.parseInt(name.substring(1, name.indexOf("__")));
        }
    }

    private static Script schema(String name) {
        return new Script(name, Phase.SCHEMA, false, null, null);
    }

    private static Script permissions(String name) {
        return new Script(name, Phase.PERMISSIONS, true, null, null);
    }

    private static final List<Script> AGENT = List.of(
            new Script("V001__agent_baseline.sql", Phase.SCHEMA, false, AgentBaselineUpgrade::verifyLegacyData, null),
            schema("V002__agent_operations.sql"),
            schema("V003__active_code_indexes.sql"),
            permissions("V004__operations_permissions.sql"),
            schema("V006__agent_sessions.sql"),
            permissions("V007__session_permissions.sql"),
            permissions("V008__skill_import_permissions.sql"),
            schema("V009__agent_progress.sql"),
            permissions("V010__agent_stream_permissions.sql"),
            schema("V012__agent_files.sql"),
            permissions("V013__agent_workbench_permissions.sql"),
            schema("V014__agent_schedules.sql"),
            permissions("V015__agent_schedule_permissions.sql"),
            schema("V016__agent_memory.sql"),
            permissions("V017__agent_memory_permissions.sql"),
            permissions("V018__embed_agent_memory_menu.sql"),
            permissions("V019__general_user_profiles.sql"),
            schema("V020__agent_cached_tokens.sql"),
            schema("V021__model_usage_overview.sql"),
            permissions("V022__model_usage_permission.sql"),
            schema("V036__sandbox_provider.sql"),
            permissions("V037__agent_user_memory_lookup.sql"),
            schema("V038__memory_entities.sql"),
            permissions("V039__memory_knowledge_permission.sql"),
            schema("V040__memory_lifecycle.sql"),
            schema("V041__memory_receipt_index.sql"));

    private static final List<Script> AUTHORIZATION = List.of(
            permissions("V005__framework_permissions.sql"),
            new Script("V011__authorization_indexes.sql", Phase.PERMISSIONS, false, null, null));

    private static final List<Script> PAYMENT = List.of(
            schema("V023__payment_entitlements.sql"),
            permissions("V024__payment_detail_permission.sql"));

    private static final List<Script> APPROVAL = List.of(
            schema("V025__approval_workflow.sql"),
            permissions("V026__approval_permissions.sql"),
            schema("V027__approval_engine.sql"),
            permissions("V028__approval_design_menu.sql"),
            schema("V029__approval_intake.sql"),
            permissions("V030__approval_intake_permission.sql"),
            new Script("V031__approval_audience.sql", Phase.SCHEMA, false, null,
                        ApprovalNameBackfill::published),
            permissions("V032__approval_launch_menu.sql"),
            schema("V033__approval_launch_roles.sql"),
            permissions("V034__personal_approval_menus.sql"),
            new Script("V035__approval_draft_name.sql", Phase.SCHEMA, false, null,
                        ApprovalNameBackfill::draft));

    static List<Script> forPhase(Phase phase) {
        return Stream.of(AGENT, AUTHORIZATION, PAYMENT, APPROVAL)
                .flatMap(List::stream)
                .filter(script -> script.phase() == phase)
                .sorted(java.util.Comparator.comparingInt(Script::version))
                .toList();
    }
}
