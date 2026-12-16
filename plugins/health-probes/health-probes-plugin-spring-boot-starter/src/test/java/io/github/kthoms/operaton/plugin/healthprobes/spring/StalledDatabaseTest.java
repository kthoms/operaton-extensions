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
import java.util.concurrent.CountDownLatch;
import java.util.logging.Logger;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.health.actuate.endpoint.CompositeHealthDescriptor;
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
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

    @AfterEach
    void open() {
        GATE.latch.countDown();
    }

    @Test
    void theReadinessGroupAnswersWithinOneTimeOut() {
        assertThat(health.healthForPath("readiness").getStatus().getCode()).isEqualTo("UP");
        GATE.latch = new CountDownLatch(1);

        long start = System.nanoTime();
        CompositeHealthDescriptor readiness = (CompositeHealthDescriptor) health.healthForPath("readiness");
        Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

        assertThat(readiness.getStatus().getCode()).isEqualTo("DOWN");
        assertThat(readiness.getComponents().get("operatonDatabase").getStatus().getCode())
                .isEqualTo("DOWN");
        assertThat(readiness
                        .getComponents()
                        .get("operatonDeployments")
                        .getStatus()
                        .getCode())
                .isEqualTo("DOWN");
        assertThat(readiness
                        .getComponents()
                        .get("operatonFailedJobs")
                        .getStatus()
                        .getCode())
                .isEqualTo("DOWN");
        assertThat(elapsed).as("four members, one 500 ms bound").isLessThan(Duration.ofMillis(1400));

        GATE.latch.countDown();
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(
                                health.healthForPath("readiness").getStatus().getCode())
                        .isEqualTo("UP"));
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
