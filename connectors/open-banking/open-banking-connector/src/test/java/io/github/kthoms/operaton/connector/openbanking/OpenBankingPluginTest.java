/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;

/** The plugin on a real (H2) engine configuration: its lifecycle guards, not only the happy start. */
class OpenBankingPluginTest {

    private static StandaloneInMemProcessEngineConfiguration configuration(String schema) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("ob-plugin-" + schema);
        configuration.setJdbcUrl("jdbc:h2:mem:ob-plugin-" + schema + ";DB_CLOSE_DELAY=1000");
        configuration.setJobExecutorActivate(false);
        return configuration;
    }

    @Test
    void theRegistryIsNotAvailableBeforeAnEngineInitialisedThePlugin() {
        assertThatThrownBy(() -> new OpenBankingPlugin().getRegistry())
                .isInstanceOf(OpenBankingException.class)
                .hasMessageContaining("not initialised");
    }

    @Test
    void aLimitOnThePluginThatDiffersFromTheLimitOfAGivenRegistryStopsTheEngine() {
        OpenBankingRegistry ready = new OpenBankingRegistry(Map.of("gc", Stubs.gocardless()), null, 1000);
        OpenBankingPlugin plugin = new OpenBankingPlugin(ready);
        plugin.setStringVariableLimit(3000);
        StandaloneInMemProcessEngineConfiguration configuration = configuration("mismatch");
        configuration.getProcessEnginePlugins().add(plugin);

        assertThatThrownBy(configuration::buildProcessEngine)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("string-variable-limit 3000");
    }

    @Test
    void aGivenRegistryWithTheSameLimitIsUsedAsIs() {
        OpenBankingRegistry ready = new OpenBankingRegistry(Map.of("gc", Stubs.gocardless()), null, 1000);
        OpenBankingPlugin plugin = new OpenBankingPlugin(ready);
        plugin.setStringVariableLimit(1000);
        StandaloneInMemProcessEngineConfiguration configuration = configuration("same");
        configuration.getProcessEnginePlugins().add(plugin);

        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            assertThat(plugin.getRegistry()).isSameAs(ready);
        } finally {
            engine.close();
        }
    }

    @Test
    void aConnectionWhoseWorstCaseOperationExceedsTheJobLockTimeStillStartsTheEngine() {
        OpenBankingConfig slow = Stubs.gocardless();
        // the job executor's default lock time is 5 minutes, the connection's default operation bound too
        slow.setMaxOperationDuration(java.time.Duration.ofMinutes(10));
        OpenBankingPlugin plugin = new OpenBankingPlugin();
        plugin.setConnections(Map.of("gc", slow));
        StandaloneInMemProcessEngineConfiguration configuration = configuration("lock");
        configuration.getProcessEnginePlugins().add(plugin);

        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(OpenBankingPlugin.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            long lock = configuration.getJobExecutor().getLockTimeInMillis();
            assertThat(plugin.getRegistry().connection("gc").config().worstCaseOperation())
                    .isGreaterThan(java.time.Duration.ofMillis(lock));
            assertThat(lock).isPositive();
            // the documented warning: names the connection and the lock time, never a secret
            assertThat(appender.list)
                    .filteredOn(event -> event.getLevel() == ch.qos.logback.classic.Level.WARN)
                    .singleElement()
                    .satisfies(event -> assertThat(event.getFormattedMessage())
                            .contains("Open Banking connection 'gc'")
                            .contains("longer than the job lock time (" + lock + " ms)")
                            .doesNotContain(Stubs.SECRET_KEY));
        } finally {
            logger.detachAppender(appender);
            engine.close();
        }
    }
}
