/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.inbound.idempotency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.cloudevents.inbound.idempotency.InMemoryIdempotencyStoreTest.MutableClock;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;

class JdbcIdempotencyStoreTest {

    /** A data source over a shared in-memory H2 database whose connections start with auto-commit off, like a pool's. */
    private static DataSource dataSource(String name) {
        String url = "jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1";
        return (DataSource) java.lang.reflect.Proxy.newProxyInstance(
                JdbcIdempotencyStoreTest.class.getClassLoader(),
                new Class<?>[] {DataSource.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("getConnection")) {
                        Connection c = DriverManager.getConnection(url);
                        c.setAutoCommit(false);
                        return c;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    private static String unique() {
        return "t" + UUID.randomUUID().toString().replace("-", "");
    }

    @Test
    void protocolOverH2() {
        DataSource ds = dataSource(unique());
        MutableClock clock = new MutableClock();
        JdbcIdempotencyStore store = new JdbcIdempotencyStore(ds, JdbcIdempotencyStore.DEFAULT_TABLE, true, clock);
        assertThat(store.claim("r", "k", Duration.ofMinutes(5)).acquired()).isTrue();
        IdempotencyClaim inFlight = store.claim("r", "k", Duration.ofMinutes(5));
        assertThat(inFlight.acquired()).isFalse();
        assertThat(inFlight.result()).isNull();
        store.complete("r", "k", "inst-9", Duration.ofHours(1));
        assertThat(store.claim("r", "k", Duration.ofMinutes(5)).result()).isEqualTo("inst-9");
        clock.now.set(clock.now.get().plus(Duration.ofHours(2)));
        IdempotencyClaim again = store.claim("r", "k", Duration.ofMinutes(5));
        assertThat(again.acquired()).isTrue();
        store.release("r", "k", again.token());
        assertThat(store.claim("r", "k", Duration.ofMinutes(5)).acquired()).isTrue();
        store.purgeExpired();
    }

    @Test
    void releaseFreesOnlyTheClaimItOwns() {
        MutableClock clock = new MutableClock();
        JdbcIdempotencyStore store =
                new JdbcIdempotencyStore(dataSource(unique()), JdbcIdempotencyStore.DEFAULT_TABLE, true, clock);
        IdempotencyStoreContract.assertReleaseIsOwnedAndNeverTouchesCompletedKeys(
                store, () -> clock.now.set(clock.now.get().plus(Duration.ofMinutes(6))));
    }

    @Test
    void autoCommitIsRestoredOnEveryPathIncludingFailures() {
        List<Boolean> autoCommitAtClose = new CopyOnWriteArrayList<>();
        DataSource ds = recording(unique(), autoCommitAtClose);
        JdbcIdempotencyStore store = new JdbcIdempotencyStore(ds, "autocommit_t", true, Clock.systemUTC());
        IdempotencyClaim claim = store.claim("r", "k", Duration.ofMinutes(1));
        store.claim("r", "k", Duration.ofMinutes(1));
        store.complete("r", "k", "inst", Duration.ofMinutes(1));
        store.release("r", "k", claim.token());
        store.purgeExpired();
        assertThat(autoCommitAtClose).isNotEmpty().containsOnly(false);
        autoCommitAtClose.clear();

        // a failing statement: the table is gone
        JdbcIdempotencyStore broken = new JdbcIdempotencyStore(ds, "autocommit_t", false, Clock.systemUTC());
        dropTable(ds, "autocommit_t");
        autoCommitAtClose.clear();
        assertThatThrownBy(() -> broken.claim("r", "k2", Duration.ofMinutes(1)))
                .isInstanceOf(IdempotencyStoreException.class);
        assertThatThrownBy(() -> broken.complete("r", "k2", "x", Duration.ofMinutes(1)))
                .isInstanceOf(IdempotencyStoreException.class);
        assertThatThrownBy(() -> broken.release("r", "k2", "1")).isInstanceOf(IdempotencyStoreException.class);
        assertThatThrownBy(broken::purgeExpired).isInstanceOf(IdempotencyStoreException.class);
        assertThat(autoCommitAtClose).hasSize(4).containsOnly(false);
    }

    @Test
    void aConnectionThatFailsToCloseAfterTheInsertDoesNotLeaveAnOrphanedClaim() {
        java.util.concurrent.atomic.AtomicBoolean failClose = new java.util.concurrent.atomic.AtomicBoolean();
        String url = "jdbc:h2:mem:" + unique() + ";DB_CLOSE_DELAY=-1";
        DataSource ds = (DataSource) java.lang.reflect.Proxy.newProxyInstance(
                JdbcIdempotencyStoreTest.class.getClassLoader(),
                new Class<?>[] {DataSource.class},
                (proxy, method, args) -> {
                    Connection real = DriverManager.getConnection(url);
                    real.setAutoCommit(false);
                    return java.lang.reflect.Proxy.newProxyInstance(
                            JdbcIdempotencyStoreTest.class.getClassLoader(),
                            new Class<?>[] {Connection.class},
                            (p, m, a) -> {
                                if (m.getName().equals("close") && failClose.get()) {
                                    real.close();
                                    throw new SQLException("close failed");
                                }
                                try {
                                    return m.invoke(real, a);
                                } catch (java.lang.reflect.InvocationTargetException e) {
                                    throw e.getCause();
                                }
                            });
                });
        JdbcIdempotencyStore store = new JdbcIdempotencyStore(ds, "close_t", true, Clock.systemUTC());

        failClose.set(true);
        // the claim row is inserted, then the connection fails to close: the caller learns nothing of a claim,
        // so the claim must not stay behind and block the sender's retry for the processing timeout
        // (the release needs its own connection, which fails to close too, after its delete went through)
        assertThatThrownBy(() -> store.claim("r", "k", Duration.ofMinutes(5)))
                .isInstanceOf(IdempotencyStoreException.class)
                .hasMessageContaining("cannot claim");
        failClose.set(false);

        IdempotencyClaim next = store.claim("r", "k", Duration.ofMinutes(5));
        assertThat(next.acquired()).as("the retry wins: no orphaned claim").isTrue();
    }

    private static void dropTable(DataSource ds, String table) {
        try (Connection c = ds.getConnection();
                Statement s = c.createStatement()) {
            s.execute("DROP TABLE " + table);
            c.commit();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Like {@link #dataSource}, and records the auto-commit setting of each connection at the moment it is closed. */
    private static DataSource recording(String name, List<Boolean> autoCommitAtClose) {
        String url = "jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1";
        return (DataSource) java.lang.reflect.Proxy.newProxyInstance(
                JdbcIdempotencyStoreTest.class.getClassLoader(),
                new Class<?>[] {DataSource.class},
                (proxy, method, args) -> {
                    if (!method.getName().equals("getConnection")) {
                        throw new UnsupportedOperationException(method.getName());
                    }
                    Connection real = DriverManager.getConnection(url);
                    real.setAutoCommit(false);
                    return java.lang.reflect.Proxy.newProxyInstance(
                            JdbcIdempotencyStoreTest.class.getClassLoader(),
                            new Class<?>[] {Connection.class},
                            (p, m, a) -> {
                                if (m.getName().equals("close")) {
                                    autoCommitAtClose.add(real.getAutoCommit());
                                }
                                try {
                                    return m.invoke(real, a);
                                } catch (java.lang.reflect.InvocationTargetException e) {
                                    throw e.getCause();
                                }
                            });
                });
    }

    @Test
    void completeAfterClaimWasPurgedStillRecords() {
        DataSource ds = dataSource(unique());
        MutableClock clock = new MutableClock();
        JdbcIdempotencyStore store = new JdbcIdempotencyStore(ds, "OPERATON_CLOUDEVENTS_IDEMPOTENCY", true, clock);
        store.claim("r", "k", Duration.ofSeconds(1));
        clock.now.set(clock.now.get().plusSeconds(5));
        store.purgeExpired();
        store.complete("r", "k", "inst", Duration.ofHours(1));
        assertThat(store.claim("r", "k", Duration.ofMinutes(1)).result()).isEqualTo("inst");
    }

    @Test
    void concurrentClaimsHaveExactlyOneWinner() throws Exception {
        JdbcIdempotencyStore store = new JdbcIdempotencyStore(
                dataSource(unique()), "OPERATON_CLOUDEVENTS_IDEMPOTENCY", true, Clock.systemUTC());
        IdempotencyStoreContract.assertSingleWinner(store);
    }

    @Test
    void missingTableFailsLoudlyUnlessInitialized() {
        DataSource ds = dataSource(unique());
        assertThatThrownBy(() -> new JdbcIdempotencyStore(ds))
                .isInstanceOf(IdempotencyStoreException.class)
                .hasMessageContaining("cloudevents-idempotency.sql");
        new JdbcIdempotencyStore(ds, "custom_table", true, Clock.systemUTC());
        new JdbcIdempotencyStore(ds, "custom_table", false, Clock.systemUTC());
    }

    @Test
    void invalidTableNameIsRejected() {
        assertThatThrownBy(() ->
                        new JdbcIdempotencyStore(dataSource(unique()), "x; DROP TABLE y", true, Clock.systemUTC()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void unreachableDatabaseIsReported() {
        DataSource broken = (DataSource) java.lang.reflect.Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] {DataSource.class}, (p, m, a) -> {
                    throw new SQLException("down");
                });
        assertThatThrownBy(() -> new JdbcIdempotencyStore(broken))
                .isInstanceOf(IdempotencyStoreException.class)
                .hasMessageContaining("cannot reach the database");
    }

    @Test
    void shippedScriptsCreateTheTable() throws Exception {
        String url = "jdbc:h2:mem:" + unique();
        try (Connection c = DriverManager.getConnection(url);
                Statement s = c.createStatement()) {
            String script = new String(JdbcIdempotencyStore.class
                    .getResourceAsStream("cloudevents-idempotency.sql")
                    .readAllBytes());
            for (String sql : script.replaceAll("(?m)^--.*$", "").split(";")) {
                if (!sql.isBlank()) {
                    s.execute(sql);
                }
            }
            s.execute("SELECT ROUTE_, KEY_, STATE_, RESULT_, EXPIRES_ FROM OPERATON_CLOUDEVENTS_IDEMPOTENCY");
        }
    }
}
