/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.plugin.correlationinbox;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Creates and checks the inbox table. The engine's own schema scripts are a closed list, so the plugin
 * creates its table with plain JDBC DDL on the engine's data source (never in an engine command: DDL
 * commits). The statements use only constructs that H2 and PostgreSQL share ({@code IF NOT EXISTS}, {@code
 * TEXT}, {@code BIGINT} epoch milliseconds instead of time zone dependent timestamps); any other database
 * is refused at startup. Stateless.
 */
final class InboxTable {

    private static final Logger LOG = LoggerFactory.getLogger(InboxTable.class);

    static final String COLUMNS = "ID_, REV_, MESSAGE_ID_, MESSAGE_NAME_, BUSINESS_KEY_, TENANT_ID_, WITHOUT_TENANT_, "
            + "PAYLOAD_, STATE_, DEAD_REASON_, ATTEMPTS_, CREATED_AT_, TTL_MILLIS_, EXPIRES_AT_, NEXT_ATTEMPT_AT_, "
            + "DELIVERED_AT_, PROCESS_INSTANCE_ID_, JOB_ID_, LAST_ERROR_";

    private static final List<String> SUPPORTED_DATABASES = List.of("H2", "PostgreSQL");

    private InboxTable() {}

    /** The DDL of the table and its indexes for the settings' table name. */
    static List<String> ddl(String table) {
        String indexBase = table.substring(table.lastIndexOf('.') + 1);
        return List.of(
                "CREATE TABLE IF NOT EXISTS " + table + " ("
                        + "ID_ VARCHAR(64) NOT NULL, "
                        + "REV_ INTEGER NOT NULL, "
                        + "MESSAGE_ID_ VARCHAR(255) NOT NULL, "
                        + "MESSAGE_NAME_ VARCHAR(255) NOT NULL, "
                        + "BUSINESS_KEY_ VARCHAR(255), "
                        + "TENANT_ID_ VARCHAR(64), "
                        + "WITHOUT_TENANT_ BOOLEAN NOT NULL, "
                        + "PAYLOAD_ TEXT NOT NULL, "
                        + "STATE_ VARCHAR(16) NOT NULL, "
                        + "DEAD_REASON_ VARCHAR(32), "
                        + "ATTEMPTS_ INTEGER NOT NULL, "
                        + "CREATED_AT_ BIGINT NOT NULL, "
                        + "TTL_MILLIS_ BIGINT, "
                        + "EXPIRES_AT_ BIGINT, "
                        + "NEXT_ATTEMPT_AT_ BIGINT, "
                        + "DELIVERED_AT_ BIGINT, "
                        + "PROCESS_INSTANCE_ID_ VARCHAR(64), "
                        + "JOB_ID_ VARCHAR(64), "
                        + "LAST_ERROR_ TEXT, "
                        + "PRIMARY KEY (ID_))",
                "CREATE UNIQUE INDEX IF NOT EXISTS " + indexBase + "_UQ_MSG ON " + table + " (MESSAGE_ID_)",
                "CREATE INDEX IF NOT EXISTS " + indexBase + "_IDX_STATE ON " + table + " (STATE_, CREATED_AT_)");
    }

    /**
     * Makes sure the table exists, has the expected columns and has the unique index on the message id,
     * which is what keeps two concurrent submits of one message id from both being stored.
     *
     * @param create create the table and its indexes when missing (the index statements run on every start,
     *     they are {@code IF NOT EXISTS}: a table left behind by an interrupted first start or created
     *     without the index is completed); otherwise a missing table or a missing unique index is an error
     */
    static void ensure(DataSource dataSource, String table, boolean create) {
        try (Connection connection = dataSource.getConnection()) {
            String product = connection.getMetaData().getDatabaseProductName();
            if (!SUPPORTED_DATABASES.contains(product)) {
                throw new CorrelationInboxException("The correlation inbox supports the databases "
                        + SUPPORTED_DATABASES + " (verified), the engine runs on '" + product + "'");
            }
            boolean autoCommit = connection.getAutoCommit();
            connection.setAutoCommit(true);
            try {
                List<String> statements = ddl(table);
                if (!matches(connection, table)) {
                    if (!create) {
                        throw new CorrelationInboxException("The correlation inbox table " + table
                                + " is missing or incompatible and creating it is switched off (createTable=false or"
                                + " databaseSchemaUpdate=false); create it with the DDL of the README or enable"
                                + " createTable");
                    }
                    try (Statement statement = connection.createStatement()) {
                        statement.execute(statements.get(0));
                    }
                    // an existing table of another shape is not touched: stop before the indexes
                    if (!matches(connection, table)) {
                        throw new CorrelationInboxException("The table " + table + " exists but does not have the "
                                + "columns of this version of the correlation inbox plugin (" + COLUMNS + ")");
                    }
                }
                if (create) {
                    try (Statement statement = connection.createStatement()) {
                        for (String sql : statements.subList(1, statements.size())) {
                            statement.execute(sql);
                        }
                    }
                    LOG.info("Created the correlation inbox table {} (or found it complete)", table);
                } else if (!hasUniqueMessageIdIndex(connection, table)) {
                    throw new CorrelationInboxException("The correlation inbox table " + table
                            + " has no unique index on MESSAGE_ID_ and creating it is switched off (createTable=false"
                            + " or databaseSchemaUpdate=false): without it two concurrent submits of one message id"
                            + " are both stored and delivered; create it with the DDL of the README");
                }
            } finally {
                connection.setAutoCommit(autoCommit);
            }
        } catch (SQLException e) {
            throw new CorrelationInboxException(
                    "Cannot create or check the correlation inbox table " + table + ": " + e.getMessage(), e);
        }
    }

    /**
     * SQL states of "table not found" and "column not found": PostgreSQL 42P01 and 42703; H2 42S02, 42S03
     * and 42S04 (table not found, also with candidates or in an empty database) and 42S22 (column). The
     * only reasons for "no match".
     */
    private static final List<String> MISSING_STATES = List.of("42S02", "42S03", "42S04", "42P01", "42S22", "42703");

    /**
     * True when a select of every column succeeds; false when the table or a column is missing. Any other
     * failure (a permission error, a broken connection) is thrown with its cause.
     */
    private static boolean matches(Connection connection, String table) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("SELECT " + COLUMNS + " FROM " + table + " WHERE 1 = 0");
            return true;
        } catch (SQLException e) {
            if (MISSING_STATES.contains(e.getSQLState())) {
                LOG.debug("The table {} is missing or incompatible: {}", table, e.getMessage());
                return false;
            }
            throw e;
        }
    }

    /** True when an index on exactly the column MESSAGE_ID_ exists on the table and is unique. */
    private static boolean hasUniqueMessageIdIndex(Connection connection, String table) throws SQLException {
        DatabaseMetaData meta = connection.getMetaData();
        int dot = table.lastIndexOf('.');
        String schema = dot < 0 ? connection.getSchema() : identifier(meta, table.substring(0, dot));
        String name = identifier(meta, table.substring(dot + 1));
        Map<String, List<String>> columnsByIndex = new HashMap<>();
        try (ResultSet rs = meta.getIndexInfo(connection.getCatalog(), schema, name, true, false)) {
            while (rs.next()) {
                String index = rs.getString("INDEX_NAME");
                String column = rs.getString("COLUMN_NAME");
                if (index != null && column != null) {
                    columnsByIndex
                            .computeIfAbsent(index, k -> new ArrayList<>())
                            .add(column);
                }
            }
        }
        return columnsByIndex.values().stream()
                .anyMatch(columns -> columns.size() == 1 && "MESSAGE_ID_".equalsIgnoreCase(columns.get(0)));
    }

    /** The name as the database stores an unquoted identifier (PostgreSQL lower case, H2 upper case). */
    private static String identifier(DatabaseMetaData meta, String name) throws SQLException {
        if (meta.storesLowerCaseIdentifiers()) {
            return name.toLowerCase(Locale.ROOT);
        }
        return meta.storesUpperCaseIdentifiers() ? name.toUpperCase(Locale.ROOT) : name;
    }
}
