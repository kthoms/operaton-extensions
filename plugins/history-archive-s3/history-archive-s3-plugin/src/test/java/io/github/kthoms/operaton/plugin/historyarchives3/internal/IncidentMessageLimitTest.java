/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.historyarchives3.HistoryArchiveS3Plugin;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.Incident;

/**
 * The incident-message-limit inside a real engine (H2): a cleanup report's incident message is cut to the
 * limit, the default 2000 (ACT_RU_INCIDENT.INCIDENT_MSG_ is NVARCHAR2(2000) on Oracle) or a raised 4000 (the
 * column on the other databases), and a message up to the limit is stored whole. The engine itself does not
 * shorten it: without the cut, 4001 characters fail the command on H2.
 */
class IncidentMessageLimitTest {

    static final ProcessEngine ENGINE = engine();

    private static ProcessEngine engine() {
        HistoryArchiveS3Plugin plugin = new HistoryArchiveS3Plugin();
        plugin.setBucket("unused");
        plugin.setEndpoint("http://localhost:1");
        plugin.setAccessKey("test");
        plugin.setSecretKey("test");
        plugin.setVerifyBucketOnStart(false);
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("incident-limit-" + UUID.randomUUID());
        configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.getProcessEnginePlugins().add(plugin);
        return configuration.buildProcessEngine();
    }

    @AfterAll
    static void stop() {
        ENGINE.close();
    }

    @BeforeEach
    void resolveReports() {
        execute(context -> CleanupReports.resolveAll(context));
    }

    private static <T> T execute(org.operaton.bpm.engine.impl.interceptor.Command<T> command) {
        return ((ProcessEngineConfigurationImpl) ENGINE.getProcessEngineConfiguration())
                .getCommandExecutorTxRequired()
                .execute(command);
    }

    private static Incident report(String message, int limit) {
        execute(context -> CleanupReports.report(context, CleanupReports.GAP, null, message, limit));
        return ENGINE.getRuntimeService()
                .createIncidentQuery()
                .incidentType(CleanupReports.INCIDENT_TYPE)
                .singleResult();
    }

    @ParameterizedTest(name = "limit {0}: a message of {1} characters is stored with {2}")
    @CsvSource({"2000, 2000, 2000", "2000, 2001, 2000", "4000, 4000, 4000", "4000, 4001, 4000"})
    void theIncidentMessageIsCutToTheLimit(int limit, int length, int stored) {
        String message = "m".repeat(length);

        Incident incident = report(message, limit);

        assertThat(incident.getIncidentMessage()).hasSize(stored);
        if (length <= limit) {
            assertThat(incident.getIncidentMessage()).isEqualTo(message);
        } else {
            assertThat(incident.getIncidentMessage()).startsWith("mmm").endsWith("...");
        }
    }

    @Test
    void theDefaultIsTheOracleColumn() {
        assertThat(CleanupReports.DEFAULT_INCIDENT_MESSAGE_LIMIT).isEqualTo(2000);
        assertThat(report("m".repeat(5000), CleanupReports.DEFAULT_INCIDENT_MESSAGE_LIMIT)
                        .getIncidentMessage())
                .hasSize(2000);
    }

    @Test
    void theEngineDoesNotShortenTheMessageItself() {
        // the premise of the cut: on H2 (4000, as PostgreSQL, MySQL, MariaDB, SQL Server, DB2) 4001 characters fail
        // the command; pinned on every Operaton minor of the matrix
        assertThatThrownBy(() -> report("m".repeat(4001), 4001)).hasStackTraceContaining("INCIDENT_MSG_");
    }

    @ParameterizedTest(name = "limit {0}")
    @CsvSource({"2000", "4000"})
    void theCutNeverSplitsASurrogatePair(int limit) {
        // an emoji (two chars) whose high surrogate is the last char kept before the "..."
        String message = "m".repeat(limit - 4) + "\uD83D\uDE00" + "m".repeat(10);

        Incident incident = report(message, limit);

        assertThat(incident.getIncidentMessage()).isEqualTo("m".repeat(limit - 4) + "...");
        assertThat(incident.getIncidentMessage()).hasSizeLessThanOrEqualTo(limit);
    }

    @Test
    void aTinyLimitNeverSplitsASurrogatePairEither() {
        assertThat(CleanupReports.truncate("ab\uD83D\uDE00cd", 3)).isEqualTo("ab");
        assertThat(CleanupReports.truncate("a\uD83D\uDE00cdef", 5)).isEqualTo("a...");
        assertThat(CleanupReports.truncate("ab\uD83D\uDE00cdefg", 7)).isEqualTo("ab\uD83D\uDE00...");
    }

    @Test
    void aTinyLimitCutsWithoutTheEllipsis() {
        assertThat(CleanupReports.truncate("abcdef", 3)).isEqualTo("abc");
        assertThat(CleanupReports.truncate("abcdef", 4)).isEqualTo("a...");
        assertThat(CleanupReports.truncate("abc", 3)).isEqualTo("abc");
    }
}
