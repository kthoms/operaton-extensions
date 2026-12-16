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
package io.github.kthoms.operaton.plugin.idempotentstart;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Creates and checks the guard table. The engine's own schema scripts are a closed list, so the plugin creates
 * its table with plain JDBC DDL on the engine's data source (never inside an engine command: DDL commits). The
 * statements use only constructs that H2 and PostgreSQL share ({@code IF NOT EXISTS}, {@code BIGINT} epoch
 * milliseconds); any other database is refused at startup. Stateless.
 *
 * <p>The primary key over definition key, business key and tenant is the uniqueness guarantee: of two
 * transactions that insert the same key, the second waits for the first and fails when it commits.
 */
final class GuardTable {

    private static final Logger LOG = LoggerFactory.getLogger(GuardTable.class);

    static final String NAME = "OPR_IDEMPOTENT_START";

    static final String COLUMNS = "PROC_DEF_KEY_, BUSINESS_KEY_, TENANT_ID_, PROC_INST_ID_, CREATED_AT_";

    private static final Set<String> KEY_COLUMNS = Set.of("PROC_DEF_KEY_", "BUSINESS_KEY_", "TENANT_ID_");

    private static final List<String> SUPPORTED_DATABASES = List.of("H2", "PostgreSQL");

    /**
     * SQL states of "table not found" and "column not found": PostgreSQL 42P01 and 42703; H2 42S02, 42S03 and
     * 42S04 (table not found, also with candidates or in an empty database) and 42S22 (column).
     */
    private static final List<String> MISSING_STATES = List.of("42S02", "42S03", "42S04", "42P01", "42S22", "42703");

    private GuardTable() {}

    /** The DDL of the table and its index for the table name (with the engine's prefix). */
    static List<String> ddl(String table) {
        String indexBase = table.substring(table.lastIndexOf('.') + 1);
        return List.of(
                "CREATE TABLE IF NOT EXISTS " + table + " ("
                        + "PROC_DEF_KEY_ VARCHAR(255) NOT NULL, "
                        + "BUSINESS_KEY_ VARCHAR(255) NOT NULL, "
                        + "TENANT_ID_ VARCHAR(64) NOT NULL, "
                        + "PROC_INST_ID_ VARCHAR(64) NOT NULL, "
                        + "CREATED_AT_ BIGINT NOT NULL, "
                        + "PRIMARY KEY (PROC_DEF_KEY_, BUSINESS_KEY_, TENANT_ID_))",
                "CREATE INDEX IF NOT EXISTS " + indexBase + "_IDX_PI ON " + table + " (PROC_INST_ID_)");
    }

    /**
     * Makes sure the table exists, has the expected columns and its primary key.
     *
     * @param create create the table and its index when missing (the index statement runs on every start, it is
     *     {@code IF NOT EXISTS}); otherwise a missing table is an error
     */
    static void ensure(DataSource dataSource, String table, boolean create) {
        try (Connection connection = dataSource.getConnection()) {
            String product = connection.getMetaData().getDatabaseProductName();
            if (!SUPPORTED_DATABASES.contains(product)) {
                throw new IdempotentStartException("The idempotent start plugin supports the databases "
                        + SUPPORTED_DATABASES + " (verified), the engine runs on '" + product + "'");
            }
            boolean autoCommit = connection.getAutoCommit();
            connection.setAutoCommit(true);
            try {
                List<String> statements = ddl(table);
                if (!matches(connection, table)) {
                    if (!create) {
                        throw new IdempotentStartException("The idempotent start table " + table
                                + " is missing or incompatible and creating it is switched off (createTable=false or"
                                + " databaseSchemaUpdate=false); create it with the DDL of the README or enable"
                                + " createTable");
                    }
                    try (Statement statement = connection.createStatement()) {
                        statement.execute(statements.get(0));
                    }
                    if (!matches(connection, table)) {
                        throw new IdempotentStartException("The table " + table + " exists but does not have the"
                                + " columns of this version of the idempotent start plugin (" + COLUMNS + ")");
                    }
                }
                if (!hasKeyOnColumns(connection, table)) {
                    throw new IdempotentStartException("The idempotent start table " + table
                            + " has no primary key on (PROC_DEF_KEY_, BUSINESS_KEY_, TENANT_ID_): without it two"
                            + " concurrent starts with one business key both succeed; recreate it with the DDL of"
                            + " the README");
                }
                if (create) {
                    try (Statement statement = connection.createStatement()) {
                        statement.execute(statements.get(1));
                    }
                    LOG.info("Created the idempotent start table {} (or found it complete)", table);
                }
            } finally {
                connection.setAutoCommit(autoCommit);
            }
        } catch (SQLException e) {
            throw new IdempotentStartException(
                    "Cannot create or check the idempotent start table " + table + ": " + e.getMessage(), e);
        }
    }

    /**
     * True when a select of every column succeeds; false when the table or a column is missing. Any other failure
     * (a permission error, a broken connection) is thrown with its cause.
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

    /** True when the primary key of the table consists of exactly the three key columns. */
    private static boolean hasKeyOnColumns(Connection connection, String table) throws SQLException {
        DatabaseMetaData meta = connection.getMetaData();
        int dot = table.lastIndexOf('.');
        String schema = dot < 0 ? connection.getSchema() : identifier(meta, table.substring(0, dot));
        String name = identifier(meta, table.substring(dot + 1));
        Set<String> columns = new TreeSet<>();
        try (ResultSet rs = meta.getPrimaryKeys(connection.getCatalog(), schema, name)) {
            while (rs.next()) {
                columns.add(rs.getString("COLUMN_NAME").toUpperCase(Locale.ROOT));
            }
        }
        return columns.equals(new TreeSet<>(KEY_COLUMNS));
    }

    /** The name as the database stores an unquoted identifier (PostgreSQL lower case, H2 upper case). */
    private static String identifier(DatabaseMetaData meta, String name) throws SQLException {
        if (meta.storesLowerCaseIdentifiers()) {
            return name.toLowerCase(Locale.ROOT);
        }
        return meta.storesUpperCaseIdentifiers() ? name.toUpperCase(Locale.ROOT) : name;
    }
}
