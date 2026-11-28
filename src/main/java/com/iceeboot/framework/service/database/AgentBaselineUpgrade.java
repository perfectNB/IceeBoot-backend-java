package com.iceeboot.framework.service.database;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import java.sql.Connection;
import java.sql.SQLException;

import static com.iceeboot.framework.service.database.SchemaMigrationService.hasColumn;

final class AgentBaselineUpgrade {
    private AgentBaselineUpgrade() {}

    static void verifyLegacyData(Connection c) throws SQLException {
        String[][] pairs = {
            {"ai_model_config", "t_agent_model"},
            {"ai_capability", "t_agent_capability"},
            {"ai_agent_definition", "t_agent_definition"},
            {"ai_agent_release", "t_agent_release"},
            {"ai_agent_run", "t_agent_run"},
            {"ai_model_call", "t_agent_model_call"}
        };
        for (String[] pair : pairs) {
            if (!hasColumn(c, pair[0], "id")) continue;
            String query =
                    hasColumn(c, pair[1], "id")
                            ? "SELECT COUNT(*) FROM "
                                    + pair[0]
                                    + " s LEFT JOIN "
                                    + pair[1]
                                    + " t ON t.id=s.id WHERE t.id IS NULL"
                            : "SELECT COUNT(*) FROM " + pair[0];
            try (var statement = c.createStatement();
                    var rs = statement.executeQuery(query)) {
                if (rs.next() && rs.getLong(1) > 0)
                    throw new IceeBootException(ResponseMessage.Agent.SCHEMA_LEGACY_DATA_PENDING);
            }
        }
    }
}
