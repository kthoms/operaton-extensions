/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.jms.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.jms.DestinationType;
import io.github.kthoms.operaton.connector.jms.JmsConnectorPlugin;
import io.github.kthoms.operaton.connector.jms.broker.JmsBrokers;
import io.github.kthoms.operaton.connector.jms.connector.JmsRequestDelegate;
import io.github.kthoms.operaton.connector.jms.connector.JmsSendDelegate;
import io.github.kthoms.operaton.connector.jms.consumer.InboundAction;
import io.github.kthoms.operaton.connector.jms.consumer.JmsSubscription;
import io.github.kthoms.operaton.connector.jms.consumer.PoisonHandling;
import io.github.kthoms.operaton.connector.jms.publisher.AfterCommitDispatcher;
import jakarta.jms.ConnectionFactory;
import java.time.Duration;
import java.util.Map;
import org.apache.activemq.artemis.jms.client.ActiveMQConnectionFactory;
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
class JmsConnectorAutoConfigurationTest {

    @Configuration(proxyBeanMethods = false)
    static class EngineConfig {
        @Bean(destroyMethod = "close")
        ProcessEngine processEngine() {
            return new StandaloneInMemProcessEngineConfiguration()
                    .setJdbcUrl("jdbc:h2:mem:jms-starter-test;DB_CLOSE_DELAY=1000")
                    .setJobExecutorActivate(false)
                    .setDatabaseSchemaUpdate("true")
                    .buildProcessEngine();
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class OneFactory {
        @Bean
        ConnectionFactory connectionFactory() {
            return new ActiveMQConnectionFactory("tcp://localhost:1");
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class TwoFactories {
        @Bean
        ConnectionFactory legacyFactory() {
            return new ActiveMQConnectionFactory("tcp://localhost:1");
        }

        @Bean
        ConnectionFactory auditFactory() {
            return new ActiveMQConnectionFactory("tcp://localhost:2");
        }
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(JmsConnectorAutoConfiguration.class))
            .withUserConfiguration(EngineConfig.class);

    @Test
    void nothingIsConfiguredWithoutAConnectionFactory() {
        runner.run(context -> assertThat(context).doesNotHaveBean(JmsConnectorPlugin.class));
    }

    @Test
    void aSingleConnectionFactoryBecomesTheDefaultBroker() {
        runner.withUserConfiguration(OneFactory.class).run(context -> {
            assertThat(context).hasSingleBean(JmsConnectorPlugin.class);
            assertThat(context.getBean("jmsSend")).isInstanceOf(JmsSendDelegate.class);
            assertThat(context.getBean("jmsRequest")).isInstanceOf(JmsRequestDelegate.class);
            JmsBrokers brokers = context.getBean(JmsBrokers.class);
            assertThat(brokers.names()).containsExactly("default");
            assertThat(brokers.get(null).config().connectionFactory())
                    .isSameAs(context.getBean(ConnectionFactory.class));
        });
    }

    @Test
    void mapsTheStringVariableLimitWithDefault2000() {
        runner.withUserConfiguration(OneFactory.class)
                .run(context -> assertThat(
                                context.getBean(JmsConnectorPlugin.class).getStringVariableLimit())
                        .isEqualTo(2000));
        runner.withUserConfiguration(OneFactory.class)
                .withPropertyValues("operaton.extensions.connector.jms.string-variable-limit=4000")
                .run(context -> {
                    assertThat(context.getBean(JmsConnectorPlugin.class).getStringVariableLimit())
                            .isEqualTo(4000);
                    assertThat(context.getBean("jmsRequest")).isInstanceOf(JmsRequestDelegate.class);
                });
    }

    @Test
    void aStringVariableLimitOutsideOneTo4000StopsTheStart() {
        for (String value : new String[] {"0", "-1", "4001"}) {
            runner.withUserConfiguration(OneFactory.class)
                    .withPropertyValues("operaton.extensions.connector.jms.string-variable-limit=" + value)
                    .run(context -> assertThat(context)
                            .hasFailed()
                            .getFailure()
                            .hasStackTraceContaining("string-variable-limit must be between 1 and 4000, was " + value));
        }
    }

    @Test
    void namedBrokersReferToConnectionFactoryBeans() {
        runner.withUserConfiguration(TwoFactories.class)
                .withPropertyValues(
                        "operaton.extensions.connector.jms.brokers.legacy.connection-factory=legacyFactory",
                        "operaton.extensions.connector.jms.brokers.legacy.username=app",
                        "operaton.extensions.connector.jms.brokers.legacy.password=s3cr3t",
                        "operaton.extensions.connector.jms.brokers.audit.connection-factory=auditFactory",
                        "operaton.extensions.connector.jms.default-broker=legacy")
                .run(context -> {
                    JmsBrokers brokers = context.getBean(JmsBrokers.class);
                    assertThat(brokers.names()).containsExactly("audit", "legacy");
                    assertThat(brokers.get(null).name()).isEqualTo("legacy");
                    assertThat(brokers.get("audit").config().connectionFactory())
                            .isSameAs(context.getBean("auditFactory"));
                    assertThat(brokers.get("legacy").config().toString()).doesNotContain("s3cr3t");
                });
    }

    private static final String PUBLISHER = "operaton.extensions.connector.jms.publisher.";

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
        runner.withUserConfiguration(OneFactory.class)
                .withPropertyValues(
                        PUBLISHER + "threads=2", PUBLISHER + "queue-capacity=7", PUBLISHER + "shutdown-timeout=2s")
                .run(context -> {
                    AfterCommitDispatcher dispatcher =
                            context.getBean(JmsBrokers.class).dispatcher();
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
            runner.withUserConfiguration(OneFactory.class)
                    .withPropertyValues(PUBLISHER + invalid)
                    .run(context -> assertThat(context)
                            .as(invalid)
                            .hasFailed()
                            .getFailure()
                            .hasStackTraceContaining("after-commit"));
        }
    }

    @Test
    void severalConnectionFactoriesWithoutNamesPreventStartup() {
        runner.withUserConfiguration(TwoFactories.class)
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("there are several ConnectionFactory beans"));
    }

    @Test
    void unknownConnectionFactoryBeanPreventsStartup() {
        runner.withUserConfiguration(OneFactory.class)
                .withPropertyValues("operaton.extensions.connector.jms.brokers.main.connection-factory=nope")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("there is no ConnectionFactory bean 'nope'"));
    }

    @Test
    void brokersWithoutAnyConnectionFactoryPreventStartupLoudly() {
        runner.withPropertyValues("operaton.extensions.connector.jms.brokers.main.username=x")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("there are no ConnectionFactory beans"));
    }

    @Test
    void subscriptionsAreBoundAndValidated() {
        JmsConnectorProperties properties = new Binder(new MapConfigurationPropertySource(Map.ofEntries(
                        Map.entry("operaton.extensions.connector.jms.subscriptions[0].name", "orders"),
                        Map.entry("operaton.extensions.connector.jms.subscriptions[0].destination", "orders.status"),
                        Map.entry("operaton.extensions.connector.jms.subscriptions[0].destination-type", "topic"),
                        Map.entry("operaton.extensions.connector.jms.subscriptions[0].subscription-name", "engine"),
                        Map.entry("operaton.extensions.connector.jms.subscriptions[0].durable", "false"),
                        Map.entry("operaton.extensions.connector.jms.subscriptions[0].selector", "region = 'EU'"),
                        Map.entry("operaton.extensions.connector.jms.subscriptions[0].action", "start-process"),
                        Map.entry(
                                "operaton.extensions.connector.jms.subscriptions[0].process-definition-key",
                                "order-process"),
                        Map.entry("operaton.extensions.connector.jms.subscriptions[0].business-key", "$.orderId"),
                        Map.entry("operaton.extensions.connector.jms.subscriptions[0].variables.amount", "$.amount"),
                        Map.entry("operaton.extensions.connector.jms.subscriptions[0].on-poison", "reject"),
                        Map.entry("operaton.extensions.connector.jms.subscriptions[0].concurrency", "3"),
                        Map.entry("operaton.extensions.connector.jms.subscriptions[0].max-body-bytes", "2048"),
                        Map.entry("operaton.extensions.connector.jms.subscriptions[0].initial-backoff", "250ms"))))
                .bind("operaton.extensions.connector.jms", JmsConnectorProperties.class)
                .get();

        JmsSubscription subscription = properties.getSubscriptions().get(0).toSubscription();

        assertThat(subscription.destination()).isEqualTo("orders.status");
        assertThat(subscription.destinationType()).isEqualTo(DestinationType.TOPIC);
        assertThat(subscription.subscriptionName()).isEqualTo("engine");
        assertThat(subscription.durable()).isFalse();
        assertThat(subscription.selector()).isEqualTo("region = 'EU'");
        assertThat(subscription.action()).isEqualTo(InboundAction.START_PROCESS);
        assertThat(subscription.onPoison()).isEqualTo(PoisonHandling.REJECT);
        assertThat(subscription.concurrency()).isEqualTo(3);
        assertThat(subscription.maxBodyBytes()).isEqualTo(2048);
        assertThat(subscription.initialBackoff()).isEqualTo(Duration.ofMillis(250));
        assertThat(subscription.variables()).containsOnlyKeys("amount");
    }

    @Test
    void invalidSubscriptionPreventsStartup() {
        runner.withUserConfiguration(OneFactory.class)
                .withPropertyValues(
                        "operaton.extensions.connector.jms.subscriptions[0].name=broken",
                        "operaton.extensions.connector.jms.subscriptions[0].destination=q",
                        "operaton.extensions.connector.jms.subscriptions[0].action=correlate-message")
                .run(context ->
                        assertThat(context).hasFailed().getFailure().hasStackTraceContaining("requires messageName"));
    }
}
