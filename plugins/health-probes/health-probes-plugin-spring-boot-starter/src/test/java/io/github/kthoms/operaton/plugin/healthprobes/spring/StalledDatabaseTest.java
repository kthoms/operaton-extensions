/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.healthprobes.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.io.PrintWriter;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.actuate.endpoint.ApiVersion;
import org.springframework.boot.actuate.endpoint.SecurityContext;
import org.springframework.boot.actuate.endpoint.web.WebServerNamespace;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.health.actuate.endpoint.CompositeHealthDescriptor;
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.boot.health.actuate.endpoint.HealthEndpointGroups;
import org.springframework.boot.health.actuate.endpoint.ReactiveHealthEndpointWebExtension;
import org.springframework.boot.health.registry.DefaultReactiveHealthContributorRegistry;
import org.springframework.boot.health.registry.HealthContributorRegistry;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;

/** A stalled database: the readiness group answers within one time-out, not the sum of its members' time-outs. */
@SpringBootTest(
        classes = StalledDatabaseTest.App.class,
        properties = {
            "operaton.bpm.database.schema-update=true",
            "operaton.extensions.plugin.health-probes.database-timeout=500ms",
            "operaton.extensions.plugin.health-probes.cache-ttl=0s",
            "operaton.extensions.plugin.health-probes.readiness-checks=database,deployments,failedJobs,jobExecutor",
            "management.endpoint.health.show-details=always"
        })
class StalledDatabaseTest {

    static final Gate GATE = new Gate();

    @SpringBootApplication
    static class App {
        @Bean
        DataSource dataSource() {
            return new BlockableDataSource(DataSourceBuilder.create()
                    .url("jdbc:h2:mem:health-stalled;DB_CLOSE_DELAY=-1")
                    .username("sa")
                    .password("")
                    .build());
        }
    }

    static final class Gate {
        volatile CountDownLatch latch = new CountDownLatch(0);
    }

    @Autowired
    HealthEndpoint health;

    @Autowired
    HealthEndpointGroups groups;

    @Autowired
    HealthContributorRegistry registry;

    /**
     * Every test starts from, and leaves behind, a database that answers: the gate is open and no evaluation of an
     * earlier stall is still running. A probe reports DOWN "still running" while the stalled call of the previous
     * test has not returned yet (it returns some milliseconds after the gate opens), and the first probe of a cold
     * engine can exceed its 500 ms time-out, so a test that asserts the pre-stall probe is UP waits for that first.
     */
    @BeforeEach
    void startFromAnAnsweringDatabase() {
        openTheGateAndWaitUntilTheDatabaseAnswers();
    }

    @AfterEach
    void leaveAnAnsweringDatabase() {
        openTheGateAndWaitUntilTheDatabaseAnswers();
    }

    private void openTheGateAndWaitUntilTheDatabaseAnswers() {
        GATE.latch.countDown();
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(
                                health.healthForPath("readiness").getStatus().getCode())
                        .isEqualTo("UP"));
    }

    @Test
    void theReadinessGroupAnswersWithinOneTimeOut() {
        assertThat(health.healthForPath("readiness").getStatus().getCode()).isEqualTo("UP");
        GATE.latch = new CountDownLatch(1);

        long start = System.nanoTime();
        CompositeHealthDescriptor readiness = (CompositeHealthDescriptor) health.healthForPath("readiness");
        Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

        assertThat(readiness.getStatus().getCode()).isEqualTo("DOWN");
        for (String check : new String[] {"database", "deployments", "failedJobs"}) {
            assertThat(HealthGroupsTest.status(readiness, "operatonReadiness", check))
                    .as(check)
                    .isEqualTo("DOWN");
        }
        assertThat(elapsed).as("four members, one 500 ms bound").isLessThan(Duration.ofMillis(1400));

        GATE.latch.countDown();
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(
                                health.healthForPath("readiness").getStatus().getCode())
                        .isEqualTo("UP"));
    }

    @Test
    void probesFromTwoThreadsWhileTheDatabaseStallsAreBothDownAndBackToBackProbesNeverSeeAnEarlierUp()
            throws Exception {
        for (int round = 0; round < 3; round++) {
            GATE.latch = new CountDownLatch(0);
            assertThat(health.healthForPath("readiness").getStatus().getCode()).isEqualTo("UP");
            GATE.latch = new CountDownLatch(1);

            CompletableFuture<String> a = CompletableFuture.supplyAsync(
                    () -> health.healthForPath("readiness").getStatus().getCode());
            CompletableFuture<String> b = CompletableFuture.supplyAsync(
                    () -> health.healthForPath("readiness").getStatus().getCode());

            assertThat(a.get(5, TimeUnit.SECONDS)).isEqualTo("DOWN");
            assertThat(b.get(5, TimeUnit.SECONDS)).isEqualTo("DOWN");
            GATE.latch.countDown();
            await().atMost(Duration.ofSeconds(30))
                    .untilAsserted(() -> assertThat(health.healthForPath("readiness")
                                    .getStatus()
                                    .getCode())
                            .isEqualTo("UP"));
        }
    }

    /** The reactive endpoint evaluates the indicators of a group on other threads; the group indicator is one call. */
    @Test
    void theReactiveEndpointAnswersTheStalledReadinessGroupWithinOneTimeOut() {
        ReactiveHealthEndpointWebExtension reactive = new ReactiveHealthEndpointWebExtension(
                new DefaultReactiveHealthContributorRegistry(), registry, groups, Duration.ofSeconds(10));
        var up = reactive.health(ApiVersion.V3, WebServerNamespace.SERVER, SecurityContext.NONE, true, "readiness")
                .block(Duration.ofSeconds(10));
        assertThat(up.getBody().getStatus().getCode()).isEqualTo("UP");
        GATE.latch = new CountDownLatch(1);

        long start = System.nanoTime();
        var down = reactive.health(ApiVersion.V3, WebServerNamespace.SERVER, SecurityContext.NONE, true, "readiness")
                .block(Duration.ofSeconds(10));
        Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

        assertThat(down.getBody().getStatus().getCode()).isEqualTo("DOWN");
        assertThat(elapsed).isLessThan(Duration.ofMillis(1400));
    }

    private record BlockableDataSource(DataSource delegate) implements DataSource {

        @Override
        public Connection getConnection() throws SQLException {
            try {
                GATE.latch.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new SQLException("interrupted while the database was blocked", e);
            }
            return delegate.getConnection();
        }

        @Override
        public Connection getConnection(String username, String password) throws SQLException {
            throw new SQLFeatureNotSupportedException("fixed credentials");
        }

        @Override
        public PrintWriter getLogWriter() throws SQLException {
            return delegate.getLogWriter();
        }

        @Override
        public void setLogWriter(PrintWriter out) throws SQLException {
            delegate.setLogWriter(out);
        }

        @Override
        public void setLoginTimeout(int seconds) throws SQLException {
            delegate.setLoginTimeout(seconds);
        }

        @Override
        public int getLoginTimeout() throws SQLException {
            return delegate.getLoginTimeout();
        }

        @Override
        public Logger getParentLogger() throws SQLFeatureNotSupportedException {
            return delegate.getParentLogger();
        }

        @Override
        public <T> T unwrap(Class<T> iface) throws SQLException {
            return delegate.unwrap(iface);
        }

        @Override
        public boolean isWrapperFor(Class<?> iface) throws SQLException {
            return delegate.isWrapperFor(iface);
        }
    }
}
