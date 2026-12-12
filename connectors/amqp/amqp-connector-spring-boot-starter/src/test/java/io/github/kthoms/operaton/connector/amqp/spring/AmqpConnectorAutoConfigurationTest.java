/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.amqp.AmqpConnectorPlugin;
import io.github.kthoms.operaton.connector.amqp.broker.AmqpBrokers;
import io.github.kthoms.operaton.connector.amqp.connector.AmqpPublishDelegate;
import io.github.kthoms.operaton.connector.amqp.consumer.AmqpSubscription;
import io.github.kthoms.operaton.connector.amqp.consumer.InboundAction;
import io.github.kthoms.operaton.connector.amqp.consumer.PoisonHandling;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Auto-configuration and property binding; no broker is needed (connections open lazily). */
class AmqpConnectorAutoConfigurationTest {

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
            .withConfiguration(AutoConfigurations.of(AmqpConnectorAutoConfiguration.class))
            .withUserConfiguration(EngineConfig.class);

    @Test
    void nothingIsConfiguredWithoutBrokers() {
        runner.run(context -> assertThat(context).doesNotHaveBean(AmqpConnectorPlugin.class));
    }

    @Test
    void beansAreCreatedForTheConfiguredBrokers() {
        runner.withPropertyValues(
                        "operaton.extensions.connector.amqp.brokers.main.host=localhost",
                        "operaton.extensions.connector.amqp.brokers.main.port=1",
                        "operaton.extensions.connector.amqp.brokers.main.password=s3cr3t",
                        "operaton.extensions.connector.amqp.brokers.audit.uri=amqps://u:p@audit.example.org/v",
                        "operaton.extensions.connector.amqp.default-broker=main")
                .run(context -> {
                    assertThat(context).hasSingleBean(AmqpConnectorPlugin.class);
                    assertThat(context.getBean("amqpPublish")).isInstanceOf(AmqpPublishDelegate.class);
                    AmqpBrokers brokers = context.getBean(AmqpBrokers.class);
                    assertThat(brokers.names()).containsExactly("audit", "main");
                    assertThat(brokers.get(null).name()).isEqualTo("main");
                    assertThat(brokers.get("audit").config().tls().enabled()).isTrue();
                    assertThat(brokers.get("main").config().toString()).doesNotContain("s3cr3t");
                });
    }

    @Test
    void invalidBrokerPreventsStartup() {
        runner.withPropertyValues(
                        "operaton.extensions.connector.amqp.brokers.main.uri=amqp://localhost",
                        "operaton.extensions.connector.amqp.brokers.main.host=other")
                .run(context ->
                        assertThat(context).hasFailed().getFailure().hasStackTraceContaining("either 'uri' or host"));
    }

    @Test
    void subscriptionsAreBoundAndValidated() {
        AmqpConnectorProperties properties = new Binder(new MapConfigurationPropertySource(Map.ofEntries(
                        Map.entry("operaton.extensions.connector.amqp.subscriptions[0].name", "payments"),
                        Map.entry("operaton.extensions.connector.amqp.subscriptions[0].queue", "payment-requested"),
                        Map.entry("operaton.extensions.connector.amqp.subscriptions[0].declare-queue", "true"),
                        Map.entry(
                                "operaton.extensions.connector.amqp.subscriptions[0].bindings[0].exchange", "payments"),
                        Map.entry(
                                "operaton.extensions.connector.amqp.subscriptions[0].bindings[0].routing-key",
                                "payment.requested"),
                        Map.entry(
                                "operaton.extensions.connector.amqp.subscriptions[0].bindings[0].exchange-type",
                                "topic"),
                        Map.entry("operaton.extensions.connector.amqp.subscriptions[0].action", "start-process"),
                        Map.entry(
                                "operaton.extensions.connector.amqp.subscriptions[0].process-definition-key",
                                "payment-process"),
                        Map.entry("operaton.extensions.connector.amqp.subscriptions[0].business-key", "$.paymentId"),
                        Map.entry("operaton.extensions.connector.amqp.subscriptions[0].variables.amount", "$.amount"),
                        Map.entry("operaton.extensions.connector.amqp.subscriptions[0].on-poison", "reject"),
                        Map.entry("operaton.extensions.connector.amqp.subscriptions[0].prefetch", "3"),
                        Map.entry("operaton.extensions.connector.amqp.subscriptions[0].initial-backoff", "250ms"))))
                .bind("operaton.extensions.connector.amqp", AmqpConnectorProperties.class)
                .get();

        AmqpSubscription subscription = properties.getSubscriptions().get(0).toSubscription();

        assertThat(subscription.queue()).isEqualTo("payment-requested");
        assertThat(subscription.declareQueue()).isTrue();
        assertThat(subscription.bindings()).hasSize(1);
        assertThat(subscription.bindings().get(0).exchangeType()).isEqualTo("topic");
        assertThat(subscription.action()).isEqualTo(InboundAction.START_PROCESS);
        assertThat(subscription.onPoison()).isEqualTo(PoisonHandling.REJECT);
        assertThat(subscription.prefetch()).isEqualTo(3);
        assertThat(subscription.initialBackoff()).isEqualTo(Duration.ofMillis(250));
        assertThat(subscription.variables()).containsOnlyKeys("amount");
    }

    @Test
    void invalidSubscriptionPreventsStartup() {
        runner.withPropertyValues(
                        "operaton.extensions.connector.amqp.brokers.main.host=localhost",
                        "operaton.extensions.connector.amqp.subscriptions[0].name=broken",
                        "operaton.extensions.connector.amqp.subscriptions[0].queue=q",
                        "operaton.extensions.connector.amqp.subscriptions[0].action=correlate-message")
                .run(context ->
                        assertThat(context).hasFailed().getFailure().hasStackTraceContaining("requires messageName"));
    }

    @Test
    void afterCommitSettingsAreBoundAndEachOutOfRangeValueStopsTheApplication() {
        // one sender thread by default: the sends keep the commit order of 0.1.x
        assertThat(new AmqpConnectorProperties().getPublisher().getAfterCommit().getThreads())
                .isEqualTo(1);
        String[] connection = {"operaton.extensions.connector.amqp.brokers.main.host=localhost"};
        String after = "operaton.extensions.connector.amqp.publisher.after-commit.";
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
        String[] connection = {"operaton.extensions.connector.amqp.brokers.main.host=localhost"};
        runner.withPropertyValues(connection)
                .run(context -> assertThat(
                                context.getBean(AmqpConnectorPlugin.class).getStringVariableLimit())
                        .isEqualTo(2000));
        runner.withPropertyValues(connection)
                .withPropertyValues("operaton.extensions.connector.amqp.string-variable-limit=4000")
                .run(context -> assertThat(
                                context.getBean(AmqpConnectorPlugin.class).getStringVariableLimit())
                        .isEqualTo(4000));
        for (String value : new String[] {"0", "-1", "4001"}) {
            runner.withPropertyValues(connection)
                    .withPropertyValues("operaton.extensions.connector.amqp.string-variable-limit=" + value)
                    .run(context -> assertThat(context)
                            .hasFailed()
                            .getFailure()
                            .hasStackTraceContaining("string-variable-limit must be between 1 and 4000, was " + value));
        }
    }
}
