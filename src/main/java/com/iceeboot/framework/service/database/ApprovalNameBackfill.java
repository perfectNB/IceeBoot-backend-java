package com.iceeboot.framework.service.database;

import java.sql.Connection;

/** 审批旧快照升级为支持按名称查询的记录。 */
final class ApprovalNameBackfill {
    private ApprovalNameBackfill() {}

    static void published(Connection connection) throws Exception {
        backfillApprovalNames(connection, "published");
    }

    static void draft(Connection connection) throws Exception {
        backfillApprovalNames(connection, "draft");
    }

    private static void backfillApprovalNames(Connection c, String snapshot) throws Exception {
        var json = new com.fasterxml.jackson.databind.ObjectMapper();
        String column = snapshot + "_name";
        try (var select = c.prepareStatement("SELECT code," + snapshot + " FROM t_workflow_blueprint WHERE "
                + snapshot + " IS NOT NULL AND " + column + "=''");
             var rows = select.executeQuery();
             var update = c.prepareStatement("UPDATE t_workflow_blueprint SET " + column + "=? WHERE code=? AND " + column + "=''")) {
            while (rows.next()) {
                update.setString(1, json.readTree(rows.getString(snapshot)).required("name").asText());
                update.setString(2, rows.getString("code"));
                update.executeUpdate();
            }
        }
    }
}
