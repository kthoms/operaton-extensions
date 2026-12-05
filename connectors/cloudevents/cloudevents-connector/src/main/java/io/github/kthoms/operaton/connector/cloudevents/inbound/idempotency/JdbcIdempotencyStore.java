/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.inbound.idempotency;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Keeps idempotency keys in a small table of the engine's database, so that duplicates are detected across restarts and
 * across several engine nodes. The claim is the primary key: of concurrent inserts of one key exactly one succeeds.
 *
 * <p>The table (default {@value #DEFAULT_TABLE}) is created by the script {@code cloudevents-idempotency.sql} (Oracle:
 * {@code cloudevents-idempotency-oracle.sql}) in this package's resources, by {@link #create} with
 * {@code initializeSchema}, or by hand. The store uses its own short auto-commit statements on connections of the given
 * data source (normally {@code processEngineConfiguration.getDataSource()}); it never takes part in the engine's
 * transaction, so a rolled-back engine call cannot roll back the record (the claim is released explicitly). Rows are
 * deleted when they expire, on a claim of the same key and every few hundred claims in general. Thread-safe.
 */
public final class JdbcIdempotencyStore implements IdempotencyStore {

    /** The default table name. */
    public static final String DEFAULT_TABLE = "OPERATON_CLOUDEVENTS_IDEMPOTENCY";

    private static final String DEFAULT_INDEX = "OPERATON_CLOUDEVENTS_IDEM_EXP";
    private static final Logger LOG = LoggerFactory.getLogger(JdbcIdempotencyStore.class);
    private static final Pattern TABLE_NAME =
            Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,62}(\\.[A-Za-z_][A-Za-z0-9_]{0,62})?");
    private static final String PROCESSING = "P";
    private static final String DONE = "D";
    private static final int PURGE_EVERY = 256;
    private static final int MAX_RESULT = 255;

    private final DataSource dataSource;
    private final String table;
    private final Clock clock;
    private final AtomicInteger sincePurge = new AtomicInteger();

    private JdbcIdempotencyStore(DataSource dataSource, String table, Clock clock) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
        if (table == null || !TABLE_NAME.matcher(table).matches()) {
            throw new IllegalArgumentException(
                    "invalid idempotency table name '%s': use letters, digits and '_', optionally schema-qualified"
                            .formatted(table));
        }
        this.table = table;
        this.clock = clock;
    }

    /**
     * Opens the store on a table that must exist.
     *
     * @throws IdempotencyStoreException when the table is missing or the database cannot be reached
     */
    public JdbcIdempotencyStore(DataSource dataSource) {
        this(dataSource, DEFAULT_TABLE, false, Clock.systemUTC());
    }

    /**
     * Opens the store, optionally creating the table when it is missing.
     *
     * @param dataSource the engine's data source
     * @param table the table name
     * @param initializeSchema whether to create the table when it does not exist
     * @param clock the time source
     * @throws IdempotencyStoreException when the table is missing (and not created) or the database cannot be reached
     */
    public JdbcIdempotencyStore(DataSource dataSource, String table, boolean initializeSchema, Clock clock) {
        this(dataSource, table, clock);
        if (!tableExists()) {
            if (!initializeSchema) {
                throw new IdempotencyStoreException(
                        "the idempotency table '%s' does not exist: run the script cloudevents-idempotency.sql (from the extension jar) or enable schema initialization"
                                .formatted(table));
            }
            createTable();
            LOG.info("CloudEvents idempotency table '{}' created", table);
        }
    }

    private boolean tableExists() {
        try (Session session = open();
                Statement statement = session.connection().createStatement()) {
            statement.execute("SELECT 1 FROM " + table + " WHERE 1 = 0");
            return true;
        } catch (SQLException probeFailure) {
            // Most databases report a missing table as an SQLException of this probe. Tell it from an unreachable
            // database by asking for a connection again: when that fails the database is the problem.
            try (Session session = open()) {
                LOG.debug("idempotency table '{}' not found: {}", table, probeFailure.getMessage());
                return false;
            } catch (SQLException unreachable) {
                unreachable.addSuppressed(probeFailure);
                throw new IdempotencyStoreException(
                        "cannot reach the database to check the idempotency table", unreachable);
            }
        }
    }

    private void createTable() {
        String script;
        try (Session session = open()) {
            String product =
                    session.connection().getMetaData().getDatabaseProductName().toLowerCase(Locale.ROOT);
            script = readScript(
                    product.contains("oracle") ? "cloudevents-idempotency-oracle.sql" : "cloudevents-idempotency.sql");
        } catch (SQLException e) {
            throw new IdempotencyStoreException("cannot determine the database to create the idempotency table", e);
        }
        String indexName = table.replace('.', '_') + "_EXP";
        try (Session session = open();
                Statement statement = session.connection().createStatement()) {
            for (String sql : script.split(";")) {
                String trimmed = sql.trim();
                if (!trimmed.isEmpty()) {
                    statement.execute(trimmed.replace(DEFAULT_INDEX, indexName).replace(DEFAULT_TABLE, table));
                }
            }
        } catch (SQLException e) {
            throw new IdempotencyStoreException("cannot create the idempotency table '" + table + "'", e);
        }
    }

    private static String readScript(String name) {
        try (InputStream in = JdbcIdempotencyStore.class.getResourceAsStream(name)) {
            if (in == null) {
                throw new IdempotencyStoreException("the schema script " + name + " is missing from the jar");
            }
            // drop comment lines: they may contain ';'
            return new String(in.readAllBytes(), StandardCharsets.UTF_8)
                    .lines()
                    .filter(line -> !line.startsWith("--"))
                    .collect(java.util.stream.Collectors.joining("\n"));
        } catch (IOException e) {
            throw new IdempotencyStoreException("cannot read the schema script " + name, e);
        }
    }

    /**
     * A connection in auto-commit mode; closing the session restores the auto-commit setting the pool handed out (on
     * every path, including a failed statement) and returns the connection.
     */
    private Session open() throws SQLException {
        Connection connection = dataSource.getConnection();
        try {
            boolean original = connection.getAutoCommit();
            if (!original) {
                connection.setAutoCommit(true);
            }
            return new Session(connection, original);
        } catch (SQLException e) {
            closeAfterFailure(connection, e);
            throw e;
        }
    }

    /** A pooled connection used in auto-commit mode, handed back in the state it was received in. */
    private static final class Session implements AutoCloseable {
        private final Connection connection;
        private final boolean originalAutoCommit;

        private Session(Connection connection, boolean originalAutoCommit) {
            this.connection = connection;
            this.originalAutoCommit = originalAutoCommit;
        }

        Connection connection() {
            return connection;
        }

        @Override
        public void close() throws SQLException {
            try {
                if (connection.getAutoCommit() != originalAutoCommit) {
                    connection.setAutoCommit(originalAutoCommit);
                }
            } finally {
                connection.close();
            }
        }
    }

    private static void closeAfterFailure(Connection connection, SQLException cause) {
        try {
            connection.close();
        } catch (SQLException closeFailure) {
            cause.addSuppressed(closeFailure);
        }
    }

    @Override
    public IdempotencyClaim claim(String route, String key, Duration processingTimeout) {
        long now = clock.millis();
        String[] wonToken = new String[1];
        try (Session session = open()) {
            Connection connection = session.connection();
            if (sincePurge.incrementAndGet() >= PURGE_EVERY) {
                sincePurge.set(0);
                purge(connection, now);
            }
            for (int attempt = 0; attempt < 3; attempt++) {
                update(
                        connection,
                        "DELETE FROM " + table + " WHERE ROUTE_ = ? AND KEY_ = ? AND EXPIRES_ <= ?",
                        route,
                        key,
                        now);
                long expiresAt = now + processingTimeout.toMillis();
                if (insert(connection, route, key, expiresAt)) {
                    // the expiry identifies the claim: a later claim of the key only exists after this one expired,
                    // so it expires later
                    wonToken[0] = Long.toString(expiresAt);
                    return IdempotencyClaim.won(wonToken[0]);
                }
                IdempotencyClaim existing = select(connection, route, key);
                if (existing != null) {
                    return existing;
                }
                // the row vanished between the insert and the select (released or expired): try again
            }
            throw new IdempotencyStoreException(
                    "cannot claim idempotency key of route '%s': the row keeps appearing and disappearing"
                            .formatted(route));
        } catch (SQLException e) {
            IdempotencyStoreException failure =
                    new IdempotencyStoreException("cannot claim idempotency key of route '" + route + "'", e);
            if (wonToken[0] != null) {
                // The row was inserted, then handing the connection back failed. The caller gets this exception and
                // so never learns it owns the claim: treat the claim as not acquired and free it now, instead of
                // holding the sender's retries back until it expires.
                try {
                    release(route, key, wonToken[0]);
                } catch (RuntimeException releaseFailure) {
                    failure.addSuppressed(releaseFailure);
                    LOG.error(
                            "CloudEvents idempotency claim of route '{}' could not be released after its connection failed to close; retries are held back until it expires",
                            route,
                            failure);
                }
            }
            throw failure;
        }
    }

    private boolean insert(Connection connection, String route, String key, long expiresAt) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO " + table + " (ROUTE_, KEY_, STATE_, RESULT_, EXPIRES_) VALUES (?, ?, ?, NULL, ?)")) {
            statement.setString(1, route);
            statement.setString(2, key);
            statement.setString(3, PROCESSING);
            statement.setLong(4, expiresAt);
            statement.executeUpdate();
            return true;
        } catch (SQLException e) {
            if (isUniqueViolation(e)) {
                return false;
            }
            throw e;
        }
    }

    private static boolean isUniqueViolation(SQLException e) {
        for (SQLException current = e; current != null; current = current.getNextException()) {
            String state = current.getSQLState();
            if (state != null && state.startsWith("23")) {
                return true;
            }
        }
        return false;
    }

    private IdempotencyClaim select(Connection connection, String route, String key) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT STATE_, RESULT_ FROM " + table + " WHERE ROUTE_ = ? AND KEY_ = ?")) {
            statement.setString(1, route);
            statement.setString(2, key);
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next()) {
                    return null;
                }
                boolean done = DONE.equals(rows.getString(1));
                String result = rows.getString(2);
                return IdempotencyClaim.duplicate(done ? (result == null ? "" : result) : null);
            }
        }
    }

    @Override
    public void complete(String route, String key, String result, Duration ttl) {
        String stored = result == null ? "" : result;
        if (stored.length() > MAX_RESULT) {
            throw new IllegalArgumentException("idempotency result is longer than " + MAX_RESULT + " characters");
        }
        long expiresAt = clock.millis() + ttl.toMillis();
        try (Session session = open()) {
            Connection connection = session.connection();
            int rows = update(
                    connection,
                    "UPDATE " + table + " SET STATE_ = ?, RESULT_ = ?, EXPIRES_ = ? WHERE ROUTE_ = ? AND KEY_ = ?",
                    DONE,
                    stored,
                    expiresAt,
                    route,
                    key);
            if (rows == 0) {
                // the processing claim expired and was purged while the engine worked: record the outcome anyway
                LOG.warn(
                        "CloudEvents idempotency claim of route '{}' expired before completion; recording it now",
                        route);
                try (PreparedStatement statement = connection.prepareStatement(
                        "INSERT INTO " + table + " (ROUTE_, KEY_, STATE_, RESULT_, EXPIRES_) VALUES (?, ?, ?, ?, ?)")) {
                    statement.setString(1, route);
                    statement.setString(2, key);
                    statement.setString(3, DONE);
                    statement.setString(4, stored);
                    statement.setLong(5, expiresAt);
                    statement.executeUpdate();
                } catch (SQLException e) {
                    if (!isUniqueViolation(e)) {
                        throw e;
                    }
                    update(
                            connection,
                            "UPDATE " + table
                                    + " SET STATE_ = ?, RESULT_ = ?, EXPIRES_ = ? WHERE ROUTE_ = ? AND KEY_ = ?",
                            DONE,
                            stored,
                            expiresAt,
                            route,
                            key);
                }
            }
        } catch (SQLException e) {
            throw new IdempotencyStoreException("cannot record the delivery of route '" + route + "'", e);
        }
    }

    @Override
    public void release(String route, String key, String token) {
        long claimExpiry;
        try {
            claimExpiry = Long.parseLong(token);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("not a claim token of this store: '" + token + "'", e);
        }
        try (Session session = open()) {
            // only the unfinished claim this delivery owns: its expiry is the token
            update(
                    session.connection(),
                    "DELETE FROM " + table + " WHERE ROUTE_ = ? AND KEY_ = ? AND STATE_ = ? AND EXPIRES_ = ?",
                    route,
                    key,
                    PROCESSING,
                    claimExpiry);
        } catch (SQLException e) {
            throw new IdempotencyStoreException("cannot release the idempotency claim of route '" + route + "'", e);
        }
    }

    /** Deletes all expired rows. Also done automatically every few hundred claims. */
    public void purgeExpired() {
        try (Session session = open()) {
            purge(session.connection(), clock.millis());
        } catch (SQLException e) {
            throw new IdempotencyStoreException("cannot purge expired idempotency keys", e);
        }
    }

    private void purge(Connection connection, long now) throws SQLException {
        int deleted = update(connection, "DELETE FROM " + table + " WHERE EXPIRES_ <= ?", now);
        LOG.debug("CloudEvents idempotency: purged {} expired keys", deleted);
    }

    private static int update(Connection connection, String sql, Object... parameters) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++) {
                Object parameter = parameters[i];
                if (parameter instanceof Long number) {
                    statement.setLong(i + 1, number);
                } else {
                    statement.setString(i + 1, (String) parameter);
                }
            }
            return statement.executeUpdate();
        }
    }
}
