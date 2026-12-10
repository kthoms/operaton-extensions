/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awslambda;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.impl.jobexecutor.DefaultJobExecutor;
import org.slf4j.LoggerFactory;

/** The startup WARN about call times that reach the job lock time, and the plugin's setter contract. */
class AwsLambdaConnectorPluginTest {

    private Logger logger;
    private ListAppender<ILoggingEvent> logged;
    private Level level;

    @BeforeEach
    void capture() {
        logger = (Logger) LoggerFactory.getLogger(AwsLambdaConnectorPlugin.class);
        logged = new ListAppender<>();
        logged.start();
        logger.addAppender(logged);
        level = logger.getLevel();
        logger.setLevel(Level.INFO);
    }

    @AfterEach
    void release() {
        logger.detachAppender(logged);
        logger.setLevel(level);
    }

    private static LambdaConfig config(Duration socketTimeout) {
        LambdaConfig config = new LambdaConfig();
        config.setRegion("eu-west-1");
        config.setSocketTimeout(socketTimeout);
        return config;
    }

    private static StandaloneInMemProcessEngineConfiguration engineWithLock(int lockMillis) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        DefaultJobExecutor jobExecutor = new DefaultJobExecutor();
        jobExecutor.setLockTimeInMillis(lockMillis);
        configuration.setJobExecutor(jobExecutor);
        return configuration;
    }

    @Test
    void warnsForEveryConnectionWhoseWorstCaseReachesTheLockTime() {
        AwsLambdaConnectorPlugin plugin = new AwsLambdaConnectorPlugin();
        plugin.setConnections(Map.of("slow", config(Duration.ofMinutes(14)), "fast", config(Duration.ofSeconds(30))));
        var engine = engineWithLock(300_000);

        plugin.preInit(engine);
        plugin.postInit(engine);

        assertThat(logged.list).hasSize(1);
        ILoggingEvent warning = logged.list.get(0);
        assertThat(warning.getLevel()).isEqualTo(Level.WARN);
        assertThat(warning.getFormattedMessage())
                .contains("Lambda connection 'slow'")
                .contains("PT14M10S")
                .contains("300000 ms")
                .contains("another node")
                .doesNotContain("'fast'");
        plugin.close();
    }

    @Test
    void theDefaultsStayBelowTheDefaultLockTimeAndWarnNothing() {
        AwsLambdaConnectorPlugin plugin = new AwsLambdaConnectorPlugin();
        LambdaConfig defaults = new LambdaConfig();
        defaults.setRegion("eu-west-1");
        plugin.setConnections(Map.of("main", defaults));
        var engine = engineWithLock(300_000);

        plugin.preInit(engine);
        plugin.postInit(engine);

        assertThat(logged.list).isEmpty();
        plugin.close();
    }

    @Test
    void withoutAJobExecutorNothingIsComparedAndTheReasonIsLogged() {
        AwsLambdaConnectorPlugin plugin = new AwsLambdaConnectorPlugin();
        plugin.setConnections(Map.of("slow", config(Duration.ofMinutes(14))));
        var engine = new StandaloneInMemProcessEngineConfiguration();
        engine.setJobExecutor(null);

        plugin.preInit(engine);
        plugin.postInit(engine);

        assertThat(logged.list).hasSize(1);
        assertThat(logged.list.get(0).getLevel()).isEqualTo(Level.INFO);
        plugin.close();
    }

    @Test
    void settingsGivenNextToAReadyRegistryAreRefusedInsteadOfIgnored() {
        try (LambdaRegistry registry = new LambdaRegistry(Map.of("main", config(Duration.ofSeconds(30))), null)) {
            AwsLambdaConnectorPlugin plugin = new AwsLambdaConnectorPlugin(registry);

            assertThatThrownBy(() -> plugin.setConnections(Map.of("other", config(Duration.ofSeconds(1)))))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("'connections' was set, but the plugin was given a ready registry");
            assertThatThrownBy(() -> plugin.setDefaultConnection("main"))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("'defaultConnection'");
        }
    }
}
