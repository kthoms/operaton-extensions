/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webhook.idempotency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.webhook.idempotency.InMemoryIdempotencyStoreTest.MutableClock;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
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
        assertThat(store.claim("r", "k", Duration.ofMinutes(5)).acquired()).isTrue();
        store.release("r", "k");
        assertThat(store.claim("r", "k", Duration.ofMinutes(5)).acquired()).isTrue();
        store.purgeExpired();
    }

    @Test
    void completeAfterClaimWasPurgedStillRecords() {
        DataSource ds = dataSource(unique());
        MutableClock clock = new MutableClock();
        JdbcIdempotencyStore store = new JdbcIdempotencyStore(ds, "OPERATON_WEBHOOK_IDEMPOTENCY", true, clock);
        store.claim("r", "k", Duration.ofSeconds(1));
        clock.now.set(clock.now.get().plusSeconds(5));
        store.purgeExpired();
        store.complete("r", "k", "inst", Duration.ofHours(1));
        assertThat(store.claim("r", "k", Duration.ofMinutes(1)).result()).isEqualTo("inst");
    }

    @Test
    void concurrentClaimsHaveExactlyOneWinner() throws Exception {
        JdbcIdempotencyStore store =
                new JdbcIdempotencyStore(dataSource(unique()), "OPERATON_WEBHOOK_IDEMPOTENCY", true, Clock.systemUTC());
        IdempotencyStoreContract.assertSingleWinner(store);
    }

    @Test
    void missingTableFailsLoudlyUnlessInitialized() {
        DataSource ds = dataSource(unique());
        assertThatThrownBy(() -> new JdbcIdempotencyStore(ds))
                .isInstanceOf(IdempotencyStoreException.class)
                .hasMessageContaining("webhook-idempotency.sql");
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
                    .getResourceAsStream("webhook-idempotency.sql")
                    .readAllBytes());
            for (String sql : script.replaceAll("(?m)^--.*$", "").split(";")) {
                if (!sql.isBlank()) {
                    s.execute(sql);
                }
            }
            s.execute("SELECT ROUTE_, KEY_, STATE_, RESULT_, EXPIRES_ FROM OPERATON_WEBHOOK_IDEMPOTENCY");
        }
    }
}
