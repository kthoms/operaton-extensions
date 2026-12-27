/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.github.tomakehurst.wiremock.WireMockServer;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.impl.jobexecutor.DefaultJobExecutor;
import org.slf4j.LoggerFactory;

/** max-call-duration against the job executor's lock time of a real engine: a WARN at startup when it reaches it. */
class DocusignPluginLockTimeTest {

    private final Logger logger = (Logger) LoggerFactory.getLogger(DocusignPlugin.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private WireMockServer server;

    @BeforeEach
    void capture() {
        server = TestSupport.startServer();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void release() {
        logger.detachAppender(appender);
        server.stop();
    }

    @Test
    void aMaxCallDurationThatReachesTheJobLockTimeIsWarnedAboutAtStartup() {
        DocusignConfig config = TestSupport.config(server);
        config.setMaxCallDuration(Duration.ofMinutes(5)); // the job executor's default lock time

        start(config, 300_000).close();

        assertThat(warnings())
                .singleElement()
                .satisfies(message -> assertThat(message)
                        .contains("max-call-duration (PT5M)")
                        .contains("300000 ms")
                        .contains("lockTimeInMillis"));
    }

    @Test
    void aMaxCallDurationAboveAShortenedJobLockTimeIsWarnedAbout() {
        DocusignConfig config = TestSupport.config(server); // max-call-duration PT10S

        start(config, 5_000).close();

        assertThat(warnings())
                .singleElement()
                .satisfies(message -> assertThat(message).contains("max-call-duration (PT10S)"));
    }

    @Test
    void aMaxCallDurationBelowTheJobLockTimeIsNotWarnedAbout() {
        DocusignConfig config = TestSupport.config(server);
        config.setMaxCallDuration(Duration.ofMillis(299_999));

        start(config, 300_000).close();

        assertThat(warnings()).isEmpty();
    }

    private List<String> warnings() {
        return appender.list.stream()
                .filter(e -> e.getLevel() == Level.WARN)
                .map(ILoggingEvent::getFormattedMessage)
                .filter(m -> m.contains("max-call-duration"))
                .toList();
    }

    private static ProcessEngine start(DocusignConfig config, int lockTimeMillis) {
        ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("docusign-lock-" + UUID.randomUUID());
        configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        configuration.setJobExecutorActivate(false);
        DefaultJobExecutor jobExecutor = new DefaultJobExecutor();
        jobExecutor.setLockTimeInMillis(lockTimeMillis);
        configuration.setJobExecutor(jobExecutor);
        configuration.getProcessEnginePlugins().add(new DocusignPlugin(config));
        return configuration.buildProcessEngine();
    }
}
