/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.redis.RedisConnectorPlugin;
import io.github.kthoms.operaton.connector.redis.connection.RedisConnections;
import io.github.kthoms.operaton.connector.redis.connector.RedisDelegate;
import io.github.kthoms.operaton.connector.redis.consumer.InboundAction;
import io.github.kthoms.operaton.connector.redis.consumer.PoisonHandling;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Auto-configuration and property binding; no server is needed (connections open lazily). */
class RedisConnectorAutoConfigurationTest {

    @Configuration(proxyBeanMethods = false)
    static class EngineConfig {
        @Bean(destroyMethod = "close")
        ProcessEngine processEngine() {
            return new StandaloneInMemProcessEngineConfiguration()
                    .setJdbcUrl("jdbc:h2:mem:starter-test;DB_CLOSE_DELAY=1000")
                    .setJobExecutorActivate(false)
                    .setDatabaseSchemaUpdate("true")
                    .buildProcessEngine();
        }
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(RedisConnectorAutoConfiguration.class))
            .withUserConfiguration(EngineConfig.class);

    @Test
    void nothingIsConfiguredWithoutConnections() {
        runner.run(context -> assertThat(context).doesNotHaveBean(RedisConnectorPlugin.class));
    }

    @Test
    void connectionBeansAreCreatedAndBound() {
        runner.withPropertyValues(
                        "operaton.extensions.connector.redis.connections.main.uri=rediss://app:pw@cache:6380/2",
                        "operaton.extensions.connector.redis.connections.main.command-timeout=3s",
                        "operaton.extensions.connector.redis.connections.other.host=other-host",
                        "operaton.extensions.connector.redis.connections.other.tls.enabled=true",
                        "operaton.extensions.connector.redis.connections.other.tls.ca-certificate=/ca.pem",
                        "operaton.extensions.connector.redis.default-connection=main")
                .run(context -> {
                    assertThat(context).hasSingleBean(RedisConnectorPlugin.class);
                    assertThat(context.getBean("redis")).isInstanceOf(RedisDelegate.class);
                    RedisConnections connections = context.getBean(RedisConnections.class);
                    assertThat(connections.names()).containsExactly("main", "other");
                    var main = connections.get(null).config();
                    assertThat(main.host()).isEqualTo("cache");
                    assertThat(main.port()).isEqualTo(6380);
                    assertThat(main.database()).isEqualTo(2);
                    assertThat(main.tls().enabled()).isTrue();
                    assertThat(main.commandTimeout()).isEqualTo(Duration.ofSeconds(3));
                    var other = connections.get("other").config();
                    assertThat(other.tls().caCertificate()).isEqualTo("/ca.pem");
                    assertThat(other.tls().verifyHostname()).isTrue();
                    assertThat(main.toString()).doesNotContain("pw");
                });
    }

    @Test
    void invalidConnectionPreventsStartup() {
        runner.withPropertyValues(
                        "operaton.extensions.connector.redis.connections.main.uri=redis://h",
                        "operaton.extensions.connector.redis.connections.main.host=x")
                .run(context ->
                        assertThat(context).hasFailed().getFailure().hasStackTraceContaining("either 'uri' or"));
    }

    @Test
    void subscriptionsAreBoundValidatedAndPassedToThePlugin() {
        // the consumers are started by the lifecycle, which needs a server: only the binding is checked here
        runner.withPropertyValues(
                        "operaton.extensions.connector.redis.connections.main.host=localhost",
                        "operaton.extensions.connector.redis.connections.main.port=1",
                        "operaton.extensions.connector.redis.subscriptions[0].name=orders",
                        "operaton.extensions.connector.redis.subscriptions[0].stream=order-placed",
                        "operaton.extensions.connector.redis.subscriptions[0].action=start-process",
                        "operaton.extensions.connector.redis.subscriptions[0].process-definition-key=order-process",
                        "operaton.extensions.connector.redis.subscriptions[0].business-key=$.orderId",
                        "operaton.extensions.connector.redis.subscriptions[0].variables.amount=field:payload#$.amount",
                        "operaton.extensions.connector.redis.subscriptions[0].on-poison=skip",
                        "operaton.extensions.connector.redis.subscriptions[0].initial-backoff=250ms",
                        "operaton.extensions.connector.redis.subscriptions[0].claim-idle=2m")
                .run(context -> {
                    // nothing listens on port 1: the lifecycle reaching the connection proves the subscription was
                    // bound and passed validation
                    assertThat(context)
                            .hasFailed()
                            .getFailure()
                            .hasStackTraceContaining("Redis connection 'main' (localhost:1, db 0)");
                });
    }

    @Test
    void boundSubscriptionValuesAreMappedOntoTheSubscription() {
        RedisConnectorProperties.Subscription bound = new RedisConnectorProperties.Subscription();
        bound.setName("orders");
        bound.setStream("order-placed");
        bound.setAction(InboundAction.START_PROCESS);
        bound.setProcessDefinitionKey("order-process");
        bound.setOnPoison(PoisonHandling.SKIP);
        bound.setInitialBackoff(Duration.ofMillis(250));

        var subscription = bound.toSubscription();

        assertThat(subscription.stream()).isEqualTo("order-placed");
        assertThat(subscription.group()).isEqualTo("operaton-orders");
        assertThat(subscription.onPoison()).isEqualTo(PoisonHandling.SKIP);
        assertThat(subscription.initialBackoff()).isEqualTo(Duration.ofMillis(250));
    }

    @Test
    void afterCommitSettingsAreBoundAndEachOutOfRangeValueStopsTheApplication() {
        // one sender thread by default: the sends keep the commit order of 0.1.x
        assertThat(new RedisConnectorProperties()
                        .getPublisher()
                        .getAfterCommit()
                        .getThreads())
                .isEqualTo(1);
        String[] connection = {"operaton.extensions.connector.redis.connections.main.host=localhost"};
        String after = "operaton.extensions.connector.redis.publisher.after-commit.";
        runner.withPropertyValues(connection)
                .withPropertyValues(after + "threads=2", after + "queue-capacity=50", after + "shutdown-timeout=3s")
                .run(context -> assertThat(context).hasNotFailed());
        // each of the three settings reaches the dispatcher that validates it
        String[][] outOfRange = {
            {"threads=0", "after-commit threads must be between 1 and 256"},
            {"queue-capacity=0", "after-commit queue capacity must be between 1 and"},
            {"shutdown-timeout=0s", "after-commit shutdown timeout must be positive"}
        };
        for (String[] bad : outOfRange) {
            runner.withPropertyValues(connection)
                    .withPropertyValues(after + bad[0])
                    .run(context -> assertThat(context).hasFailed().getFailure().hasStackTraceContaining(bad[1]));
        }
    }

    @Test
    void stringVariableLimitIsBoundWithDefault2000AndOutOfRangeValuesStopTheApplication() {
        String[] connection = {"operaton.extensions.connector.redis.connections.main.host=localhost"};
        runner.withPropertyValues(connection)
                .run(context -> assertThat(
                                context.getBean(RedisConnectorPlugin.class).getStringVariableLimit())
                        .isEqualTo(2000));
        runner.withPropertyValues(connection)
                .withPropertyValues("operaton.extensions.connector.redis.string-variable-limit=4000")
                .run(context -> assertThat(
                                context.getBean(RedisConnectorPlugin.class).getStringVariableLimit())
                        .isEqualTo(4000));
        for (String value : new String[] {"0", "-1", "4001"}) {
            runner.withPropertyValues(connection)
                    .withPropertyValues("operaton.extensions.connector.redis.string-variable-limit=" + value)
                    .run(context -> assertThat(context)
                            .hasFailed()
                            .getFailure()
                            .hasStackTraceContaining("string-variable-limit must be between 1 and 4000, was " + value));
        }
    }
}
