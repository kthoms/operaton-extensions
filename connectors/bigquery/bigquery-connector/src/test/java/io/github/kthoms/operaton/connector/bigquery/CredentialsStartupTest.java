/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.impl.jobexecutor.DefaultJobExecutor;
import org.slf4j.LoggerFactory;

/**
 * Credentials are checked when the engine starts (ERR-5), without contacting Google: a bad key file or a key that is
 * not a service account key stops {@code buildProcessEngine}, not the first call of a process. Also the startup
 * warning for a call time beyond the job lock time.
 */
class CredentialsStartupTest {

    private static final String SERVICE_ACCOUNT = "{\"type\":\"service_account\",\"client_email\":\"a@b.iam\"}";

    private static BigqueryConnectionConfig config() {
        BigqueryConnectionConfig config = new BigqueryConnectionConfig();
        config.setProjectId("my-project");
        return config;
    }

    private static StandaloneInMemProcessEngineConfiguration engineWith(BigqueryConnectionConfig connection) {
        BigqueryPlugin plugin = new BigqueryPlugin();
        plugin.setConnections(Map.of("main", connection));
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("bigquery-startup-" + UUID.randomUUID());
        configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID());
        configuration.setJobExecutorActivate(false);
        configuration.getProcessEnginePlugins().add(plugin);
        return configuration;
    }

    @Test
    void aMissingKeyFileStopsTheEngine(@TempDir Path dir) {
        BigqueryConnectionConfig connection = config();
        connection.setCredentialsFile(dir.resolve("absent.json").toString());
        assertThatThrownBy(() -> engineWith(connection).buildProcessEngine())
                .hasStackTraceContaining("BigQuery connection 'main': credentials-file")
                .hasStackTraceContaining("does not exist");
    }

    @Test
    void anUnreadableKeyFileStopsTheEngine(@TempDir Path dir) {
        BigqueryConnectionConfig connection = config();
        // a directory cannot be read as a file, on every platform and whoever runs the test
        connection.setCredentialsFile(dir.toString());
        assertThatThrownBy(() -> engineWith(connection).buildProcessEngine())
                .hasStackTraceContaining("credentials-file " + dir + " is not readable");
    }

    @Test
    void aKeyFileThatIsNotJsonStopsTheEngineWithoutEchoingIt(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("key.json");
        Files.writeString(file, "NOT-JSON-SECRET {");
        BigqueryConnectionConfig connection = config();
        connection.setCredentialsFile(file.toString());
        assertThatThrownBy(() -> engineWith(connection).buildProcessEngine())
                .hasStackTraceContaining("credentials-file): it is not valid JSON")
                .satisfies(e -> assertThat(e.toString()).doesNotContain("NOT-JSON-SECRET"));
    }

    @Test
    void aKeyThatIsNoServiceAccountKeyStopsTheEngine(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("wif.json");
        Files.writeString(
                file, "{\"type\":\"external_account\",\"credential_source\":{\"url\":\"http://x/SECRETURL\"}}");
        BigqueryConnectionConfig connection = config();
        connection.setCredentialsFile(file.toString());
        assertThatThrownBy(() -> engineWith(connection).buildProcessEngine())
                .hasStackTraceContaining("credentials-file must be a service account key")
                .hasStackTraceContaining("type 'external_account'")
                .satisfies(e -> assertThat(e.toString()).doesNotContain("SECRETURL"));

        BigqueryConnectionConfig json = config();
        json.setCredentialsJson("{\"type\":\"authorized_user\",\"refresh_token\":\"SECRETREFRESH\"}");
        assertThatThrownBy(() -> engineWith(json).buildProcessEngine())
                .hasStackTraceContaining("credentials-json must be a service account key")
                .satisfies(e -> assertThat(e.toString()).doesNotContain("SECRETREFRESH"));
    }

    @Test
    void aServiceAccountKeyPassesStartupWithoutContactingGoogle(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("sa.json");
        Files.writeString(file, SERVICE_ACCOUNT);
        BigqueryConnectionConfig connection = config();
        connection.setCredentialsFile(file.toString());
        // the key has no private key: only the first call would fail, creating the client is not part of startup
        ProcessEngine engine = engineWith(connection).buildProcessEngine();
        try {
            assertThat(engine).isNotNull();
        } finally {
            engine.close();
        }
        BigqueryConnectionConfig json = config();
        json.setCredentialsJson(SERVICE_ACCOUNT);
        assertThatCode(() -> new BigqueryConnectionRegistry(Map.of("main", json), "main"))
                .doesNotThrowAnyException();
    }

    @Test
    void aCallTimeBeyondTheJobLockTimeIsWarnedAboutAtStartup() {
        Logger logger = (Logger) LoggerFactory.getLogger(BigqueryPlugin.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            BigqueryConnectionConfig connection = config();
            connection.setAnonymous(true);
            connection.setEndpoint("http://localhost:1");
            connection.setMaxCallDuration(Duration.ofSeconds(120));
            StandaloneInMemProcessEngineConfiguration configuration = engineWith(connection);
            DefaultJobExecutor jobExecutor = new DefaultJobExecutor();
            jobExecutor.setLockTimeInMillis(60_000);
            configuration.setJobExecutor(jobExecutor);
            configuration.buildProcessEngine().close();

            assertThat(appender.list)
                    .filteredOn(event -> event.getLevel() == Level.WARN)
                    .singleElement()
                    .satisfies(event -> assertThat(event.getFormattedMessage())
                            .contains("BigQuery connection 'main'")
                            .contains("max-call-duration (PT2M)")
                            .contains("job lock time (60000 ms)"));

            appender.list.clear();
            DefaultJobExecutor longLock = new DefaultJobExecutor();
            longLock.setLockTimeInMillis(120_000);
            configuration = engineWith(connection);
            configuration.setJobExecutor(longLock);
            configuration.buildProcessEngine().close();
            assertThat(appender.list)
                    .filteredOn(event -> event.getLevel() == Level.WARN)
                    .isEmpty();
        } finally {
            logger.detachAppender(appender);
        }
    }
}
