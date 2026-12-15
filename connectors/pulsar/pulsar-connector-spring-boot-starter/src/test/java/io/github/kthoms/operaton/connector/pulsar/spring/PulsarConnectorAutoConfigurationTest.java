/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.pulsar.PulsarConnectorPlugin;
import io.github.kthoms.operaton.connector.pulsar.connector.PulsarProduceDelegate;
import io.github.kthoms.operaton.connector.pulsar.consumer.InboundAction;
import io.github.kthoms.operaton.connector.pulsar.consumer.InitialPosition;
import io.github.kthoms.operaton.connector.pulsar.consumer.PoisonHandling;
import io.github.kthoms.operaton.connector.pulsar.consumer.SubscriptionKind;
import io.github.kthoms.operaton.connector.pulsar.producer.AfterCommitDispatcher;
import io.github.kthoms.operaton.connector.pulsar.producer.PulsarMessageSender;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.testcontainers.pulsar.PulsarContainer;
import org.testcontainers.utility.DockerImageName;

/** Auto-configuration and property binding against a real Pulsar broker (one container for the class). */
class PulsarConnectorAutoConfigurationTest {

    static final PulsarContainer PULSAR = startBroker();

    private static PulsarContainer startBroker() {
        PulsarContainer container = new PulsarContainer(DockerImageName.parse("apachepulsar/pulsar:4.0.8"))
                .withEnv("PULSAR_MEM", "-Xms256m -Xmx512m -XX:MaxDirectMemorySize=256m");
        container.start();
        return container;
    }

    @AfterAll
    static void stopBroker() {
        PULSAR.stop();
    }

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
            .withConfiguration(AutoConfigurations.of(PulsarConnectorAutoConfiguration.class))
            .withUserConfiguration(EngineConfig.class);

    private static String url() {
        return "operaton.extensions.connector.pulsar.service-url=" + PULSAR.getPulsarBrokerUrl();
    }

    @Test
    void nothingIsConfiguredWithoutServiceUrl() {
        runner.run(context -> assertThat(context).doesNotHaveBean(PulsarConnectorPlugin.class));
    }

    @Test
    void producerBeansAreCreated() {
        runner.withPropertyValues(
                        url(),
                        "operaton.extensions.connector.pulsar.producer.properties.compressionType=LZ4",
                        "operaton.extensions.connector.pulsar.producer.send-timeout=5s")
                .run(context -> {
                    assertThat(context).hasSingleBean(PulsarConnectorPlugin.class);
                    assertThat(context).hasSingleBean(PulsarMessageSender.class);
                    assertThat(context.getBean("pulsarProduce")).isInstanceOf(PulsarProduceDelegate.class);
                    assertThat(context.getBean(PulsarConnectorPlugin.class).getConsumers())
                            .isEmpty();
                });
    }

    private static final String PRODUCER = "operaton.extensions.connector.pulsar.producer.";

    private static AfterCommitDispatcher.Task blocking(java.util.concurrent.CountDownLatch release) {
        return new AfterCommitDispatcher.Task() {
            @Override
            public void run() {
                try {
                    release.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }

            @Override
            public String description() {
                return "blocking test task";
            }

            @Override
            public void onAbandoned(RuntimeException reason) {}
        };
    }

    @Test
    void theSenderThreadsAreConfiguredBoundedAndClosedWithTheContext() {
        java.util.concurrent.atomic.AtomicReference<AfterCommitDispatcher> closed =
                new java.util.concurrent.atomic.AtomicReference<>();
        runner.withPropertyValues(
                        url(), PRODUCER + "threads=2", PRODUCER + "queue-capacity=7", PRODUCER + "shutdown-timeout=2s")
                .run(context -> {
                    AfterCommitDispatcher dispatcher =
                            context.getBean(PulsarMessageSender.class).dispatcher();
                    closed.set(dispatcher);
                    // 2 threads and 7 places: the tenth task is rejected
                    java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
                    for (int i = 0; i < 9; i++) {
                        dispatcher.submit(blocking(release));
                    }
                    assertThatThrownBy(() -> dispatcher.submit(blocking(release)))
                            .isInstanceOf(java.util.concurrent.RejectedExecutionException.class);
                    release.countDown();
                });
        // the context is closed: the sender threads no longer accept messages
        assertThatThrownBy(() -> closed.get().submit(blocking(new java.util.concurrent.CountDownLatch(0))))
                .isInstanceOf(java.util.concurrent.RejectedExecutionException.class);
    }

    @Test
    void invalidSenderSettingsPreventStartup() {
        for (String invalid : new String[] {
            "threads=0", "threads=257", "queue-capacity=0", "shutdown-timeout=0s", "shutdown-timeout=10m"
        }) {
            runner.withPropertyValues(url(), PRODUCER + invalid)
                    .run(context -> assertThat(context)
                            .as(invalid)
                            .hasFailed()
                            .getFailure()
                            .hasStackTraceContaining("after-commit"));
        }
    }

    @Test
    void mapsTheStringVariableLimitWithDefault2000() {
        runner.withPropertyValues(url())
                .run(context -> assertThat(
                                context.getBean(PulsarConnectorPlugin.class).getStringVariableLimit())
                        .isEqualTo(2000));
        runner.withPropertyValues(url(), "operaton.extensions.connector.pulsar.string-variable-limit=4000")
                .run(context -> assertThat(
                                context.getBean(PulsarConnectorPlugin.class).getStringVariableLimit())
                        .isEqualTo(4000));
    }

    @Test
    void aStringVariableLimitOutsideOneTo4000StopsTheStart() {
        for (String value : new String[] {"0", "-1", "4001"}) {
            runner.withPropertyValues(url(), "operaton.extensions.connector.pulsar.string-variable-limit=" + value)
                    .run(context -> assertThat(context)
                            .hasFailed()
                            .getFailure()
                            .hasStackTraceContaining("string-variable-limit must be between 1 and 4000, was " + value));
        }
    }

    @Test
    void subscriptionsAreBoundValidatedAndStarted() {
        runner.withPropertyValues(
                        url(),
                        "operaton.extensions.connector.pulsar.subscriptions[0].name=orders",
                        "operaton.extensions.connector.pulsar.subscriptions[0].topics=order-placed,order-updated",
                        "operaton.extensions.connector.pulsar.subscriptions[0].subscription-type=key-shared",
                        "operaton.extensions.connector.pulsar.subscriptions[0].initial-position=latest",
                        "operaton.extensions.connector.pulsar.subscriptions[0].action=start-process",
                        "operaton.extensions.connector.pulsar.subscriptions[0].process-definition-key=order-process",
                        "operaton.extensions.connector.pulsar.subscriptions[0].business-key=$.orderId",
                        "operaton.extensions.connector.pulsar.subscriptions[0].variables.amount=$.amount",
                        "operaton.extensions.connector.pulsar.subscriptions[0].on-poison=skip",
                        "operaton.extensions.connector.pulsar.subscriptions[0].retry-backoff=250ms")
                .run(context -> {
                    var consumers = context.getBean(PulsarConnectorPlugin.class).getConsumers();
                    assertThat(consumers).hasSize(1);
                    var subscription = consumers.get(0).subscription();
                    assertThat(subscription.topics()).containsExactly("order-placed", "order-updated");
                    assertThat(subscription.kind()).isEqualTo(SubscriptionKind.KEY_SHARED);
                    assertThat(subscription.initialPosition()).isEqualTo(InitialPosition.LATEST);
                    assertThat(subscription.subscriptionName()).isEqualTo("operaton-orders");
                    assertThat(subscription.action()).isEqualTo(InboundAction.START_PROCESS);
                    assertThat(subscription.onPoison()).isEqualTo(PoisonHandling.SKIP);
                    assertThat(subscription.retryBackoff()).isEqualTo(Duration.ofMillis(250));
                    assertThat(subscription.variables()).containsOnlyKeys("amount");
                    assertThat(consumers.get(0).isRunning()).isTrue();
                });
    }

    @Test
    void invalidSubscriptionPreventsStartup() {
        runner.withPropertyValues(
                        url(),
                        "operaton.extensions.connector.pulsar.subscriptions[0].name=broken",
                        "operaton.extensions.connector.pulsar.subscriptions[0].topics=t",
                        "operaton.extensions.connector.pulsar.subscriptions[0].action=correlate-message")
                .run(context ->
                        assertThat(context).hasFailed().getFailure().hasStackTraceContaining("requires messageName"));
    }

    @Test
    void unknownClientPropertyPreventsStartup() {
        runner.withPropertyValues(url(), "operaton.extensions.connector.pulsar.client.properties.bogus=1")
                .run(context -> assertThat(context).hasFailed().getFailure().hasStackTraceContaining("[bogus]"));
    }
}
