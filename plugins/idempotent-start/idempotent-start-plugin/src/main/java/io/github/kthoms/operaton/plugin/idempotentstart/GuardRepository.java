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
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.Date;
import java.util.Optional;
import java.util.Set;
import org.operaton.bpm.engine.OptimisticLockingException;

/**
 * The SQL of the guard table and of the one read of the engine's history table. Every method runs on the
 * connection it is given, in practice the connection of the running engine command, so that a guard row
 * commits or rolls back together with the start or end of its process instance. Values are always bound as
 * parameters; only the table names (from the engine's configured prefix) are part of the statement text.
 * Stateless and thread-safe.
 *
 * <p>The tenant is stored as the empty string for "no tenant", because a primary key column cannot be {@code
 * NULL} and {@code NULL} would never collide.
 */
final class GuardRepository {

    /** The SQL state of a unique or primary key violation, the same in H2 and PostgreSQL. */
    static final String UNIQUE_VIOLATION = "23505";

    /**
     * SQL states of a lost lock race that is not a duplicate: H2's lock timeout (HYT00), its "concurrent update"
     * (90131) and PostgreSQL's serialization failure (40001) and deadlock (40P01).
     */
    private static final Set<String> LOCK_CONFLICT = Set.of("HYT00", "90131", "40001", "40P01");

    /** A guard row: the instance that holds a key. */
    record Row(String processInstanceId, long createdAt) {}

    private final String table;
    private final String historyTable;

    /**
     * @param table the guard table with the engine's prefix
     * @param historyTable the engine's {@code ACT_HI_PROCINST} with the engine's prefix
     */
    GuardRepository(String table, String historyTable) {
        this.table = table;
        this.historyTable = historyTable;
    }

    String table() {
        return table;
    }

    Optional<Row> find(Connection c, GuardKey key) {
        String sql = "SELECT PROC_INST_ID_, CREATED_AT_ FROM " + table
                + " WHERE PROC_DEF_KEY_ = ? AND BUSINESS_KEY_ = ? AND TENANT_ID_ = ?";
        try (PreparedStatement s = c.prepareStatement(sql)) {
            bind(s, key);
            try (ResultSet rs = s.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                return Optional.of(new Row(rs.getString(1), rs.getLong(2)));
            }
        } catch (SQLException e) {
            throw failure("read the guard row of " + key, e);
        }
    }

    /** The key an instance holds, if it has a guard row. */
    Optional<GuardKey> findByInstance(Connection c, String processInstanceId) {
        String sql = "SELECT PROC_DEF_KEY_, BUSINESS_KEY_, TENANT_ID_ FROM " + table + " WHERE PROC_INST_ID_ = ?";
        try (PreparedStatement s = c.prepareStatement(sql)) {
            s.setString(1, processInstanceId);
            try (ResultSet rs = s.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                String tenant = rs.getString(3);
                return Optional.of(new GuardKey(rs.getString(1), rs.getString(2), tenant.isEmpty() ? null : tenant));
            }
        } catch (SQLException e) {
            throw failure("read the guard row of the process instance " + processInstanceId, e);
        }
    }

    /**
     * Inserts the guard row. Blocks while another transaction holds an uncommitted row of the same key.
     *
     * @return false when the key is taken (a concurrent start committed first); true when the row was inserted
     */
    boolean insert(Connection c, GuardKey key, String processInstanceId, Date now) {
        String sql = "INSERT INTO " + table + " (" + GuardTable.COLUMNS + ") VALUES (?, ?, ?, ?, ?)";
        try (PreparedStatement s = c.prepareStatement(sql)) {
            bind(s, key);
            s.setString(4, processInstanceId);
            s.setLong(5, now.getTime());
            s.executeUpdate();
            return true;
        } catch (SQLException e) {
            if (UNIQUE_VIOLATION.equals(e.getSQLState())) {
                return false;
            }
            throw failure("insert the guard row of " + key + " for the process instance " + processInstanceId, e);
        }
    }

    /** Deletes the row of the key if it still belongs to the given instance. */
    int deleteStale(Connection c, GuardKey key, String processInstanceId) {
        String sql = "DELETE FROM " + table
                + " WHERE PROC_DEF_KEY_ = ? AND BUSINESS_KEY_ = ? AND TENANT_ID_ = ? AND PROC_INST_ID_ = ?";
        try (PreparedStatement s = c.prepareStatement(sql)) {
            bind(s, key);
            s.setString(4, processInstanceId);
            return s.executeUpdate();
        } catch (SQLException e) {
            throw failure("delete the stale guard row of " + key, e);
        }
    }

    /** Deletes the rows of an instance that ends; returns how many there were (0 or 1). */
    int deleteByInstance(Connection c, String processInstanceId) {
        try (PreparedStatement s = c.prepareStatement("DELETE FROM " + table + " WHERE PROC_INST_ID_ = ?")) {
            s.setString(1, processInstanceId);
            return s.executeUpdate();
        } catch (SQLException e) {
            throw failure("delete the guard row of the process instance " + processInstanceId, e);
        }
    }

    /**
     * The most recently ended instance of the key in the engine's history that ended at or after {@code since},
     * other than {@code exceptId}.
     *
     * @param exceptId an instance to leave out (the one being started), or {@code null} for none
     */
    Optional<String> findEndedSince(Connection c, GuardKey key, Date since, String exceptId) {
        String tenantCondition = key.tenantId() == null ? "TENANT_ID_ IS NULL" : "TENANT_ID_ = ?";
        String sql = "SELECT ID_ FROM " + historyTable + " WHERE PROC_DEF_KEY_ = ? AND BUSINESS_KEY_ = ? AND "
                + tenantCondition + " AND END_TIME_ IS NOT NULL AND END_TIME_ >= ?"
                + (exceptId == null ? "" : " AND ID_ <> ?") + " ORDER BY END_TIME_ DESC";
        try (PreparedStatement s = c.prepareStatement(sql)) {
            int i = 1;
            s.setString(i++, key.processDefinitionKey());
            s.setString(i++, key.businessKey());
            if (key.tenantId() != null) {
                s.setString(i++, key.tenantId());
            }
            s.setTimestamp(i++, new Timestamp(since.getTime()));
            if (exceptId != null) {
                s.setString(i, exceptId);
            }
            s.setMaxRows(1);
            try (ResultSet rs = s.executeQuery()) {
                return rs.next() ? Optional.of(rs.getString(1)) : Optional.empty();
            }
        } catch (SQLException e) {
            throw failure("read the ended instances of " + key + " from " + historyTable, e);
        }
    }

    private static void bind(PreparedStatement s, GuardKey key) throws SQLException {
        s.setString(1, key.processDefinitionKey());
        s.setString(2, key.businessKey());
        s.setString(3, key.tenantId() == null ? "" : key.tenantId());
    }

    private RuntimeException failure(String action, SQLException e) {
        if (e.getSQLState() != null && LOCK_CONFLICT.contains(e.getSQLState())) {
            // a lost lock race between concurrent transactions: the caller (or the job executor) may try again
            OptimisticLockingException conflict = new OptimisticLockingException("Cannot " + action + " in " + table
                    + ": a concurrent transaction holds the row (" + e.getSQLState() + "); try again");
            conflict.initCause(e);
            return conflict;
        }
        return new IdempotentStartException("Cannot " + action + " in " + table + ": " + e.getMessage(), e);
    }
}
