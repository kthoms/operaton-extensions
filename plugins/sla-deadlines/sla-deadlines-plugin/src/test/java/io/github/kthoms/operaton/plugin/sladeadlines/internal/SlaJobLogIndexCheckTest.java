/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines.internal;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.kthoms.operaton.plugin.sladeadlines.SlaDeadlinesPlugin;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.slf4j.LoggerFactory;

/** The startup warning about the missing index on ACT_HI_JOB_LOG(JOB_ID_). */
class SlaJobLogIndexCheckTest {

    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final Logger logger = (Logger) LoggerFactory.getLogger(SlaJobLogIndexCheck.class);
    private final String url = "jdbc:h2:mem:sla-index-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1";
    private final java.util.List<ProcessEngine> engines = new java.util.ArrayList<>();

    @BeforeEach
    void attach() {
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void detach() {
        logger.detachAppender(appender);
        engines.forEach(ProcessEngine::close);
    }

    private void build(String history) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("index-" + UUID.randomUUID());
        configuration.setJdbcUrl(url);
        configuration.setJdbcDriver("org.h2.Driver");
        configuration.setJdbcUsername("sa");
        configuration.setJdbcPassword("");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory(history);
        configuration.getProcessEnginePlugins().add(new SlaDeadlinesPlugin());
        engines.add(configuration.buildProcessEngine());
    }

    @Test
    void warnsWithTheStatementWhenTheIndexIsMissingAtHistoryFull() {
        build("full");

        assertThat(appender.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getFormattedMessage())
                    .contains("ACT_HI_JOB_LOG has no index on JOB_ID_")
                    .contains("create index SLA_IDX_HI_JOB_LOG_JOB_ID on ACT_HI_JOB_LOG(JOB_ID_)");
        });
    }

    @Test
    void staysQuietBelowHistoryFullBecauseNoJobLogIsWritten() {
        build("audit");

        assertThat(appender.list).isEmpty();
    }

    @Test
    void staysQuietOnceTheIndexExists() throws SQLException {
        build("full");
        appender.list.clear();
        try (Connection connection = DriverManager.getConnection(url, "sa", "");
                var statement = connection.createStatement()) {
            statement.execute("create index SLA_IDX_HI_JOB_LOG_JOB_ID on ACT_HI_JOB_LOG(JOB_ID_)");
        }

        build("full");

        assertThat(appender.list).isEmpty();
    }
}
