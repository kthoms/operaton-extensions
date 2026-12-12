/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.awssqssns.AwsConnectionRegistry;
import io.github.kthoms.operaton.connector.awssqssns.AwsSqsSnsConnectorPlugin;
import io.github.kthoms.operaton.connector.awssqssns.delegate.SnsPublishDelegate;
import io.github.kthoms.operaton.connector.awssqssns.delegate.SqsSendDelegate;
import io.github.kthoms.operaton.connector.awssqssns.inbound.InboundAction;
import io.github.kthoms.operaton.connector.awssqssns.inbound.InboundSubscription;
import io.github.kthoms.operaton.connector.awssqssns.inbound.MessageEnvelope;
import io.github.kthoms.operaton.connector.awssqssns.inbound.PoisonHandling;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Auto-configuration and property binding; no AWS is needed (clients connect lazily, no subscription is started). */
class AwsSqsSnsConnectorAutoConfigurationTest {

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

    @Configuration(proxyBeanMethods = false)
    @org.springframework.boot.context.properties.EnableConfigurationProperties(AwsSqsSnsConnectorProperties.class)
    static class PropertiesOnly {}

    private static final String P = "operaton.extensions.connector.aws-sqs-sns.";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(AwsSqsSnsConnectorAutoConfiguration.class))
            .withUserConfiguration(EngineConfig.class);

    @Test
    void beansAreCreatedForAConnection() {
        runner.withPropertyValues(
                        P + "connections.main.endpoint=http://localhost:4566",
                        P + "connections.main.region=eu-west-1",
                        P + "connections.main.access-key=test",
                        P + "connections.main.secret-key=test")
                .run(context -> {
                    assertThat(context).hasSingleBean(AwsConnectionRegistry.class);
                    assertThat(context).hasSingleBean(AwsSqsSnsConnectorPlugin.class);
                    assertThat(context.getBean("sqsSend")).isInstanceOf(SqsSendDelegate.class);
                    assertThat(context.getBean("snsPublish")).isInstanceOf(SnsPublishDelegate.class);
                    assertThat(context.getBean(AwsConnectionRegistry.class)
                                    .connection(null)
                                    .name())
                            .isEqualTo("main");
                    assertThat(context.getBean(AwsSqsSnsConnectorPlugin.class).getConsumers())
                            .isEmpty();
                });
    }

    @Test
    void noConnectionStopsTheApplicationAtStartup() {
        runner.run(
                context -> assertThat(context.getStartupFailure())
                        .hasRootCauseMessage(
                                "No AWS connection configured: define at least one connection under operaton.extensions.connector.aws-sqs-sns.connections"));
    }

    @Test
    void canBeDisabled() {
        runner.withPropertyValues(P + "enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(AwsSqsSnsConnectorPlugin.class));
    }

    @Test
    void subscriptionsAreBoundAndValidated() {
        new ApplicationContextRunner()
                .withUserConfiguration(PropertiesOnly.class)
                .withPropertyValues(
                        P + "connections.main.endpoint=http://localhost:4566",
                        P + "subscriptions[0].name=orders",
                        P + "subscriptions[0].queue=order-placed",
                        P + "subscriptions[0].action=start-process",
                        P + "subscriptions[0].process-definition-key=order-process",
                        P + "subscriptions[0].business-key=$.orderId",
                        P + "subscriptions[0].variables.amount=$.amount",
                        P + "subscriptions[0].envelope=sns",
                        P + "subscriptions[0].dead-letter-queue=order-placed-dlq",
                        P + "subscriptions[0].wait-time=5s",
                        P + "subscriptions[0].retry-backoff=2s",
                        P + "consumer.shutdown-timeout=3s")
                .run(context -> {
                    AwsSqsSnsConnectorProperties properties = context.getBean(AwsSqsSnsConnectorProperties.class);
                    InboundSubscription s = properties.getSubscriptions().get(0).toSubscription();
                    assertThat(s.action()).isEqualTo(InboundAction.START_PROCESS);
                    assertThat(s.envelope()).isEqualTo(MessageEnvelope.SNS);
                    assertThat(s.onPoison()).isEqualTo(PoisonHandling.DEAD_LETTER);
                    assertThat(s.waitTime()).isEqualTo(Duration.ofSeconds(5));
                    assertThat(s.retryBackoff()).isEqualTo(Duration.ofSeconds(2));
                    assertThat(s.variables()).containsOnlyKeys("amount");
                    assertThat(properties.getConsumer().getShutdownTimeout()).isEqualTo(Duration.ofSeconds(3));
                });
    }

    @Test
    void invalidSubscriptionStopsTheApplicationAtStartup() {
        runner.withPropertyValues(
                        P + "connections.main.endpoint=http://localhost:4566",
                        P + "subscriptions[0].name=orders",
                        P + "subscriptions[0].queue=q",
                        P + "subscriptions[0].action=start-process")
                .run(context -> assertThat(context.getStartupFailure())
                        .hasRootCauseMessage(
                                "SQS subscription 'orders': action START_PROCESS requires processDefinitionKey"));
    }

    @Test
    void afterCommitSettingsAreBoundAndEachOutOfRangeValueStopsTheApplication() {
        // one sender thread by default: the sends keep the commit order of 0.1.x
        assertThat(new AwsSqsSnsConnectorProperties()
                        .getDelivery()
                        .getAfterCommit()
                        .getThreads())
                .isEqualTo(1);
        String[] connection = {
            P + "connections.main.endpoint=http://localhost:4566",
            P + "connections.main.region=eu-west-1",
            P + "connections.main.access-key=test",
            P + "connections.main.secret-key=test"
        };
        String after = P + "delivery.after-commit.";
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
        String[] connection = {
            "operaton.extensions.connector.aws-sqs-sns.connections.main.endpoint=http://localhost:4566",
            "operaton.extensions.connector.aws-sqs-sns.connections.main.region=eu-west-1",
            "operaton.extensions.connector.aws-sqs-sns.connections.main.access-key=test",
            "operaton.extensions.connector.aws-sqs-sns.connections.main.secret-key=test"
        };
        runner.withPropertyValues(connection)
                .run(context -> assertThat(
                                context.getBean(AwsConnectionRegistry.class).stringVariableLimit())
                        .isEqualTo(2000));
        runner.withPropertyValues(connection)
                .withPropertyValues("operaton.extensions.connector.aws-sqs-sns.string-variable-limit=4000")
                .run(context -> assertThat(
                                context.getBean(AwsConnectionRegistry.class).stringVariableLimit())
                        .isEqualTo(4000));
        for (String value : new String[] {"0", "-1", "4001"}) {
            runner.withPropertyValues(connection)
                    .withPropertyValues("operaton.extensions.connector.aws-sqs-sns.string-variable-limit=" + value)
                    .run(context -> assertThat(context)
                            .hasFailed()
                            .getFailure()
                            .hasStackTraceContaining("string-variable-limit must be between 1 and 4000, was " + value));
        }
    }
}
