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
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import org.operaton.bpm.engine.OptimisticLockingException;

/**
 * The SQL of the inbox table. Every method runs on the connection it is given, which in practice is the
 * connection of the running engine command, so that inbox changes commit or roll back together with the
 * engine's own changes. Changes of an existing row are guarded by its revision (optimistic locking): a
 * lost race throws {@link OptimisticLockingException}, which the job executor treats as "try again".
 * Stateless and thread-safe.
 */
final class InboxRepository {

    private static final int MAX_ERROR = 2000;

    /** The mutable columns of a row; everything else is fixed at submission. */
    record Change(
            InboxState state,
            DeadReason deadReason,
            int attempts,
            Instant expiresAt,
            Instant nextAttemptAt,
            Instant deliveredAt,
            String processInstanceId,
            String jobId,
            String lastError) {

        static Change of(InboxEntry e) {
            return new Change(
                    e.state(),
                    e.deadReason(),
                    e.attempts(),
                    e.expiresAt(),
                    e.nextAttemptAt(),
                    e.deliveredAt(),
                    e.processInstanceId(),
                    e.jobId(),
                    e.lastError());
        }
    }

    private final String table;

    InboxRepository(String table) {
        this.table = table;
    }

    void insert(Connection c, InboxEntry e) {
        String sql = "INSERT INTO " + table + " (" + InboxTable.COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, "
                + "?, ?, ?, ?, ?, ?, ?, ?, ?)";
        try (PreparedStatement s = c.prepareStatement(sql)) {
            int i = 1;
            s.setString(i++, e.id());
            s.setInt(i++, e.revision());
            s.setString(i++, e.messageId());
            s.setString(i++, e.messageName());
            s.setString(i++, e.businessKey());
            s.setString(i++, e.tenantId());
            s.setBoolean(i++, e.withoutTenant());
            s.setString(i++, PayloadCodec.encode(e.correlationKeys(), e.variables()));
            s.setString(i++, e.state().name());
            s.setString(i++, e.deadReason() == null ? null : e.deadReason().name());
            s.setInt(i++, e.attempts());
            s.setLong(i++, e.createdAt().toEpochMilli());
            setMillis(s, i++, e.ttl() == null ? null : e.ttl().toMillis());
            setMillis(s, i++, millis(e.expiresAt()));
            setMillis(s, i++, millis(e.nextAttemptAt()));
            setMillis(s, i++, millis(e.deliveredAt()));
            s.setString(i++, e.processInstanceId());
            s.setString(i++, e.jobId());
            s.setString(i, truncate(e.lastError()));
            s.executeUpdate();
        } catch (SQLException ex) {
            throw failure("insert the entry for the message id " + e.messageId(), ex);
        }
    }

    Optional<InboxEntry> findById(Connection c, String id) {
        return queryOne(c, "ID_ = ?", id);
    }

    Optional<InboxEntry> findByMessageId(Connection c, String messageId) {
        return queryOne(c, "MESSAGE_ID_ = ?", messageId);
    }

    /**
     * @param visibleTenants the tenants the caller may see besides entries without a tenant, or null for no
     *     restriction
     */
    List<InboxEntry> list(Connection c, InboxQuery q, List<String> visibleTenants) {
        List<Object> params = new ArrayList<>();
        String sql = "SELECT " + InboxTable.COLUMNS + " FROM " + table + where(q, visibleTenants, params)
                + " ORDER BY CREATED_AT_ " + (q.isNewestFirst() ? "DESC" : "ASC") + ", ID_ ASC LIMIT ? OFFSET ?";
        params.add(q.limit());
        params.add(q.offset());
        try (PreparedStatement s = c.prepareStatement(sql)) {
            bind(s, params);
            try (ResultSet rs = s.executeQuery()) {
                List<InboxEntry> entries = new ArrayList<>();
                while (rs.next()) {
                    entries.add(map(rs));
                }
                return entries;
            }
        } catch (SQLException ex) {
            throw failure("list inbox entries", ex);
        }
    }

    long count(Connection c, InboxQuery q, List<String> visibleTenants) {
        List<Object> params = new ArrayList<>();
        String sql = "SELECT COUNT(*) FROM " + table + where(q, visibleTenants, params);
        try (PreparedStatement s = c.prepareStatement(sql)) {
            bind(s, params);
            try (ResultSet rs = s.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        } catch (SQLException ex) {
            throw failure("count inbox entries", ex);
        }
    }

    /**
     * Takes the entry for this transaction: raises its revision, which locks the row until the transaction
     * ends. Of two transactions that claim the same revision, the second waits for the first and then fails
     * with an {@link OptimisticLockingException} before it touches any process instance.
     *
     * @return the entry at its new revision
     */
    InboxEntry claim(Connection c, InboxEntry current) {
        int rows;
        try (PreparedStatement s = c.prepareStatement("UPDATE " + table + " SET REV_ = ? WHERE ID_ = ? AND REV_ = ?")) {
            s.setInt(1, current.revision() + 1);
            s.setString(2, current.id());
            s.setInt(3, current.revision());
            rows = s.executeUpdate();
        } catch (SQLException ex) {
            throw failure("claim the entry " + current.id(), ex);
        }
        requireOne(rows, current, "claimed");
        return current.withRevision(current.revision() + 1);
    }

    /** Writes the change if the row still has the revision of {@code current}; otherwise throws. */
    void update(Connection c, InboxEntry current, Change change) {
        String sql = "UPDATE " + table + " SET REV_ = ?, STATE_ = ?, DEAD_REASON_ = ?, ATTEMPTS_ = ?, EXPIRES_AT_ = ?, "
                + "NEXT_ATTEMPT_AT_ = ?, DELIVERED_AT_ = ?, PROCESS_INSTANCE_ID_ = ?, JOB_ID_ = ?, LAST_ERROR_ = ? "
                + "WHERE ID_ = ? AND REV_ = ?";
        int rows;
        try (PreparedStatement s = c.prepareStatement(sql)) {
            int i = 1;
            s.setInt(i++, current.revision() + 1);
            s.setString(i++, change.state().name());
            s.setString(
                    i++,
                    change.deadReason() == null ? null : change.deadReason().name());
            s.setInt(i++, change.attempts());
            setMillis(s, i++, millis(change.expiresAt()));
            setMillis(s, i++, millis(change.nextAttemptAt()));
            setMillis(s, i++, millis(change.deliveredAt()));
            s.setString(i++, change.processInstanceId());
            s.setString(i++, change.jobId());
            s.setString(i++, truncate(change.lastError()));
            s.setString(i++, current.id());
            s.setInt(i, current.revision());
            rows = s.executeUpdate();
        } catch (SQLException ex) {
            throw failure("update the entry " + current.id(), ex);
        }
        requireOne(rows, current, "changed");
    }

    void delete(Connection c, InboxEntry current) {
        int rows;
        try (PreparedStatement s = c.prepareStatement("DELETE FROM " + table + " WHERE ID_ = ? AND REV_ = ?")) {
            s.setString(1, current.id());
            s.setInt(2, current.revision());
            rows = s.executeUpdate();
        } catch (SQLException ex) {
            throw failure("delete the entry " + current.id(), ex);
        }
        requireOne(rows, current, "deleted");
    }

    int deleteDeliveredBefore(Connection c, Instant before, List<String> visibleTenants) {
        List<Object> params = new ArrayList<>();
        params.add(InboxState.DELIVERED.name());
        params.add(before.toEpochMilli());
        String sql = "DELETE FROM " + table + " WHERE STATE_ = ? AND DELIVERED_AT_ < ?"
                + tenantCondition(visibleTenants, params, " AND ");
        try (PreparedStatement s = c.prepareStatement(sql)) {
            bind(s, params);
            return s.executeUpdate();
        } catch (SQLException ex) {
            throw failure("delete delivered entries before " + before, ex);
        }
    }

    private static void requireOne(int rows, InboxEntry current, String what) {
        if (rows != 1) {
            throw new OptimisticLockingException("The correlation inbox entry " + current.id() + " (message id "
                    + current.messageId() + ") was not " + what + ": it is no longer at revision "
                    + current.revision() + " (changed or deleted by another transaction)");
        }
    }

    private Optional<InboxEntry> queryOne(Connection c, String condition, String value) {
        try (PreparedStatement s =
                c.prepareStatement("SELECT " + InboxTable.COLUMNS + " FROM " + table + " WHERE " + condition)) {
            s.setString(1, value);
            try (ResultSet rs = s.executeQuery()) {
                return rs.next() ? Optional.of(map(rs)) : Optional.empty();
            }
        } catch (SQLException ex) {
            throw failure("read the entry for " + value, ex);
        }
    }

    /** The condition that restricts to entries without a tenant and those of the tenants, or "" for no restriction. */
    private static String tenantCondition(List<String> visibleTenants, List<Object> params, String prefix) {
        if (visibleTenants == null) {
            return "";
        }
        if (visibleTenants.isEmpty()) {
            return prefix + "TENANT_ID_ IS NULL";
        }
        params.addAll(visibleTenants);
        return prefix + "(TENANT_ID_ IS NULL OR TENANT_ID_ IN ("
                + visibleTenants.stream().map(t -> "?").collect(Collectors.joining(", ")) + "))";
    }

    private static String where(InboxQuery q, List<String> visibleTenants, List<Object> params) {
        List<String> conditions = new ArrayList<>();
        if (!q.states().isEmpty()) {
            conditions.add("STATE_ IN (" + q.states().stream().map(st -> "?").collect(Collectors.joining(", ")) + ")");
            q.states().forEach(st -> params.add(st.name()));
        }
        if (q.deadReason() != null) {
            // deadBecause() restricts the dead entries only; entries of the other requested states stay
            conditions.add("(STATE_ <> 'DEAD' OR DEAD_REASON_ = ?)");
            params.add(q.deadReason().name());
        }
        if (q.messageName() != null) {
            conditions.add("MESSAGE_NAME_ = ?");
            params.add(q.messageName());
        }
        if (q.messageId() != null) {
            conditions.add("MESSAGE_ID_ = ?");
            params.add(q.messageId());
        }
        if (q.businessKey() != null) {
            conditions.add("BUSINESS_KEY_ = ?");
            params.add(q.businessKey());
        }
        if (q.tenantId() != null) {
            conditions.add("TENANT_ID_ = ?");
            params.add(q.tenantId());
        }
        String visible = tenantCondition(visibleTenants, params, "");
        if (!visible.isEmpty()) {
            conditions.add(visible);
        }
        return conditions.isEmpty() ? "" : " WHERE " + String.join(" AND ", conditions);
    }

    private static void bind(PreparedStatement s, List<Object> params) throws SQLException {
        for (int i = 0; i < params.size(); i++) {
            s.setObject(i + 1, params.get(i));
        }
    }

    private static InboxEntry map(ResultSet rs) throws SQLException {
        String id = rs.getString("ID_");
        PayloadCodec.Payload payload = PayloadCodec.decode(id, rs.getString("PAYLOAD_"));
        String deadReason = rs.getString("DEAD_REASON_");
        Long ttl = getLong(rs, "TTL_MILLIS_");
        return new InboxEntry(
                id,
                rs.getInt("REV_"),
                rs.getString("MESSAGE_ID_"),
                rs.getString("MESSAGE_NAME_"),
                rs.getString("BUSINESS_KEY_"),
                rs.getString("TENANT_ID_"),
                rs.getBoolean("WITHOUT_TENANT_"),
                payload.correlationKeys(),
                payload.variables(),
                InboxState.valueOf(rs.getString("STATE_")),
                deadReason == null ? null : DeadReason.valueOf(deadReason),
                rs.getInt("ATTEMPTS_"),
                Instant.ofEpochMilli(rs.getLong("CREATED_AT_")),
                ttl == null ? null : Duration.ofMillis(ttl),
                instant(rs, "EXPIRES_AT_"),
                instant(rs, "NEXT_ATTEMPT_AT_"),
                instant(rs, "DELIVERED_AT_"),
                rs.getString("PROCESS_INSTANCE_ID_"),
                rs.getString("JOB_ID_"),
                rs.getString("LAST_ERROR_"));
    }

    private static Long getLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Long value = getLong(rs, column);
        return value == null ? null : Instant.ofEpochMilli(value);
    }

    private static Long millis(Instant instant) {
        return instant == null ? null : instant.toEpochMilli();
    }

    private static void setMillis(PreparedStatement s, int index, Long value) throws SQLException {
        if (value == null) {
            s.setNull(index, Types.BIGINT);
        } else {
            s.setLong(index, value);
        }
    }

    private static String truncate(String error) {
        return error == null || error.length() <= MAX_ERROR ? error : error.substring(0, MAX_ERROR);
    }

    /**
     * A failed statement as an exception. A serialization failure or deadlock (SQL state 40001, 40P01: what
     * PostgreSQL and H2 report when two transactions change the same row) is an optimistic locking
     * failure, so the job executor retries it without using up a retry of the job.
     */
    private static RuntimeException failure(String what, SQLException cause) {
        if ("40001".equals(cause.getSQLState()) || "40P01".equals(cause.getSQLState())) {
            return new OptimisticLockingException(
                    "Cannot " + what + ": another transaction changed the same row (SQL state " + cause.getSQLState()
                            + ")",
                    cause);
        }
        return new CorrelationInboxException(
                "Cannot " + what + " (SQL state " + cause.getSQLState() + "): " + cause.getMessage(), cause);
    }
}
