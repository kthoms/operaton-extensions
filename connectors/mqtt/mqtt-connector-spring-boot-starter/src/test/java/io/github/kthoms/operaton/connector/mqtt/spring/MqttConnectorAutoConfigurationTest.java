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
package io.github.kthoms.operaton.connector.mqtt.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.mqtt.MqttConnectorPlugin;
import io.github.kthoms.operaton.connector.mqtt.MqttVersion;
import io.github.kthoms.operaton.connector.mqtt.QosLevel;
import io.github.kthoms.operaton.connector.mqtt.broker.BrokerConfig;
import io.github.kthoms.operaton.connector.mqtt.broker.MqttBrokers;
import io.github.kthoms.operaton.connector.mqtt.connector.MqttPublishDelegate;
import io.github.kthoms.operaton.connector.mqtt.consumer.InboundAction;
import io.github.kthoms.operaton.connector.mqtt.consumer.MqttSubscription;
import io.github.kthoms.operaton.connector.mqtt.consumer.PoisonHandling;
import io.github.kthoms.operaton.connector.mqtt.consumer.RetainedHandling;
import io.github.kthoms.operaton.connector.mqtt.publisher.AfterCommitDispatcher;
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
class MqttConnectorAutoConfigurationTest {

    @Configuration(proxyBeanMethods = false)
    static class EngineConfig {
        @Bean(destroyMethod = "close")
        ProcessEngine processEngine() {
            return new StandaloneInMemProcessEngineConfiguration()
                    .setJdbcUrl("jdbc:h2:mem:mqtt-starter-test;DB_CLOSE_DELAY=1000")
                    .setJobExecutorActivate(false)
                    .setDatabaseSchemaUpdate("true")
                    .buildProcessEngine();
        }
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(MqttConnectorAutoConfiguration.class))
            .withUserConfiguration(EngineConfig.class);

    private static final String P = "operaton.extensions.connector.mqtt.";

    @Test
    void nothingIsConfiguredWithoutABroker() {
        runner.run(context -> {
            assertThat(context).doesNotHaveBean(MqttConnectorPlugin.class);
            assertThat(context).doesNotHaveBean("mqttPublish");
        });
    }

    @Test
    void aSingleBrokerIsTheDefaultAndGetsTheDelegateBean() {
        runner.withPropertyValues(P + "brokers.main.host=broker.example.com").run(context -> {
            assertThat(context).hasSingleBean(MqttConnectorPlugin.class);
            assertThat(context.getBean("mqttPublish")).isInstanceOf(MqttPublishDelegate.class);
            MqttBrokers brokers = context.getBean(MqttBrokers.class);
            assertThat(brokers.names()).containsExactly("main");
            BrokerConfig config = brokers.get(null).config();
            assertThat(config.host()).isEqualTo("broker.example.com");
            assertThat(config.port()).isEqualTo(1883);
            assertThat(config.version()).isEqualTo(MqttVersion.V5);
            assertThat(config.tls().enabled()).isFalse();
        });
    }

    @Test
    void mapsTheStringVariableLimitWithDefault2000() {
        runner.withPropertyValues(P + "brokers.main.host=broker.example.com")
                .run(context -> assertThat(
                                context.getBean(MqttConnectorPlugin.class).getStringVariableLimit())
                        .isEqualTo(2000));
        runner.withPropertyValues(P + "brokers.main.host=broker.example.com", P + "string-variable-limit=4000")
                .run(context -> assertThat(
                                context.getBean(MqttConnectorPlugin.class).getStringVariableLimit())
                        .isEqualTo(4000));
    }

    @Test
    void aStringVariableLimitOutsideOneTo4000StopsTheStart() {
        for (String value : new String[] {"0", "-1", "4001"}) {
            runner.withPropertyValues(P + "brokers.main.host=broker.example.com", P + "string-variable-limit=" + value)
                    .run(context -> assertThat(context)
                            .hasFailed()
                            .getFailure()
                            .hasStackTraceContaining("string-variable-limit must be between 1 and 4000, was " + value));
        }
    }

    private static final String PUBLISHER = P + "publisher.";
    private static final String ONE_BROKER = P + "brokers.main.host=broker.example.com";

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
                        ONE_BROKER,
                        PUBLISHER + "threads=2",
                        PUBLISHER + "queue-capacity=7",
                        PUBLISHER + "shutdown-timeout=2s")
                .run(context -> {
                    AfterCommitDispatcher dispatcher =
                            context.getBean(MqttBrokers.class).dispatcher();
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
            runner.withPropertyValues(ONE_BROKER, PUBLISHER + invalid)
                    .run(context -> assertThat(context)
                            .as(invalid)
                            .hasFailed()
                            .getFailure()
                            .hasStackTraceContaining("after-commit"));
        }
    }

    @Test
    void brokerSettingsAreBoundAndThePasswordIsNotShown() {
        runner.withPropertyValues(
                        P + "brokers.edge.host=edge.example.com",
                        P + "brokers.edge.tls.enabled=true",
                        P + "brokers.edge.version=v3_1_1",
                        P + "brokers.edge.username=app",
                        P + "brokers.edge.password=s3cr3t",
                        P + "brokers.edge.client-id-prefix=node-a",
                        P + "brokers.edge.publish-timeout=3s",
                        P + "brokers.edge.keep-alive=45s",
                        P + "brokers.edge.session-expiry=2h",
                        P + "brokers.plant.host=plant.example.com",
                        P + "brokers.plant.port=1884",
                        P + "default-broker=plant")
                .run(context -> {
                    MqttBrokers brokers = context.getBean(MqttBrokers.class);
                    assertThat(brokers.names()).containsExactly("edge", "plant");
                    assertThat(brokers.get(null).name()).isEqualTo("plant");
                    assertThat(brokers.get(null).config().port()).isEqualTo(1884);
                    BrokerConfig edge = brokers.get("edge").config();
                    assertThat(edge.port()).isEqualTo(8883);
                    assertThat(edge.tls().enabled()).isTrue();
                    assertThat(edge.version()).isEqualTo(MqttVersion.V3_1_1);
                    assertThat(edge.clientIdPrefix()).isEqualTo("node-a");
                    assertThat(edge.publishTimeout()).isEqualTo(Duration.ofSeconds(3));
                    assertThat(edge.keepAlive()).isEqualTo(Duration.ofSeconds(45));
                    assertThat(edge.sessionExpiry()).isEqualTo(Duration.ofHours(2));
                    assertThat(edge.toString()).doesNotContain("s3cr3t");
                });
    }

    private static BrokerConfig bind(Map<String, String> broker) {
        Map<String, String> source = new java.util.LinkedHashMap<>();
        broker.forEach((key, value) -> source.put(P + "brokers.secure." + key, value));
        MqttConnectorProperties properties = new Binder(new MapConfigurationPropertySource(source))
                .bind("operaton.extensions.connector.mqtt", MqttConnectorProperties.class)
                .get();
        return properties.getBrokers().get("secure").toConfig("secure");
    }

    @Test
    void tlsTrustAndClientKeyStoresAreBoundAndNoPasswordIsShown() {
        BrokerConfig config = bind(Map.of(
                "host", "broker.example.com",
                "tls.enabled", "true",
                "tls.trust-store", "/etc/mqtt/trust.p12",
                "tls.trust-store-password", "trust-pw-1",
                "tls.key-store", "/etc/mqtt/client.jks",
                "tls.key-store-password", "key-pw-2",
                "tls.store-type", "JKS"));
        BrokerConfig.Tls tls = config.tls();
        assertThat(tls.enabled()).isTrue();
        assertThat(config.port()).isEqualTo(8883);
        assertThat(tls.trustStore()).isEqualTo("/etc/mqtt/trust.p12");
        assertThat(tls.trustStorePassword()).isEqualTo("trust-pw-1");
        assertThat(tls.keyStore()).isEqualTo("/etc/mqtt/client.jks");
        assertThat(tls.keyStorePassword()).isEqualTo("key-pw-2");
        assertThat(tls.storeType()).isEqualTo("JKS");
        assertThat(config.toString() + config.describe() + tls)
                .doesNotContain("trust-pw-1")
                .doesNotContain("key-pw-2");
    }

    @Test
    void aCaCertificateIsBound() {
        BrokerConfig config = bind(Map.of(
                "host", "broker.example.com",
                "tls.enabled", "true",
                "tls.ca-certificate", "/etc/mqtt/ca.pem"));
        assertThat(config.tls().caCertificate()).isEqualTo("/etc/mqtt/ca.pem");
    }

    @Test
    void aCaCertificateTogetherWithATrustStoreIsRefused() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> bind(Map.of(
                        "host", "broker.example.com",
                        "tls.enabled", "true",
                        "tls.ca-certificate", "/etc/mqtt/ca.pem",
                        "tls.trust-store", "/etc/mqtt/trust.p12")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("either caCertificate or trustStore");
    }

    @Test
    void tlsSettingsWithoutEnablingTlsAreRefused() {
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> bind(Map.of("host", "broker.example.com", "tls.ca-certificate", "/etc/mqtt/ca.pem")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("TLS is not enabled");
    }

    @Test
    void severalBrokersWithoutADefaultAreRefusedWhenAnUnnamedOneIsNeeded() {
        runner.withPropertyValues(P + "brokers.a.host=a", P + "brokers.b.host=b")
                .run(context -> {
                    MqttBrokers brokers = context.getBean(MqttBrokers.class);
                    org.assertj.core.api.Assertions.assertThatThrownBy(() -> brokers.get(null))
                            .hasMessageContaining("several brokers are configured");
                });
    }

    @Test
    void aBrokerWithoutAHostPreventsStartup() {
        runner.withPropertyValues(P + "brokers.main.port=1883")
                .run(context ->
                        assertThat(context).hasFailed().getFailure().hasStackTraceContaining("host is required"));
    }

    @Test
    void subscriptionsAreBoundAndValidated() {
        MqttConnectorProperties properties = new Binder(new MapConfigurationPropertySource(Map.ofEntries(
                        Map.entry(P + "subscriptions[0].name", "readings"),
                        Map.entry(P + "subscriptions[0].topic-filter", "sensors/+/reading"),
                        Map.entry(P + "subscriptions[0].qos", "2"),
                        Map.entry(P + "subscriptions[0].clean-start", "true"),
                        Map.entry(P + "subscriptions[0].action", "start-process"),
                        Map.entry(P + "subscriptions[0].process-definition-key", "reading-process"),
                        Map.entry(P + "subscriptions[0].business-key", "$.readingId"),
                        Map.entry(P + "subscriptions[0].variables.value", "$.value"),
                        Map.entry(P + "subscriptions[0].variables.sensor", "topic:1"),
                        Map.entry(P + "subscriptions[0].retained-messages", "process"),
                        Map.entry(P + "subscriptions[0].on-poison", "discard"),
                        Map.entry(P + "subscriptions[0].prefetch", "7"),
                        Map.entry(P + "subscriptions[0].max-body-bytes", "2048"),
                        Map.entry(P + "subscriptions[0].initial-backoff", "250ms"))))
                .bind("operaton.extensions.connector.mqtt", MqttConnectorProperties.class)
                .get();

        MqttSubscription subscription = properties.getSubscriptions().get(0).toSubscription();

        assertThat(subscription.topicFilter()).isEqualTo("sensors/+/reading");
        assertThat(subscription.qos()).isEqualTo(QosLevel.EXACTLY_ONCE);
        assertThat(subscription.cleanStart()).isTrue();
        assertThat(subscription.action()).isEqualTo(InboundAction.START_PROCESS);
        assertThat(subscription.retainedMessages()).isEqualTo(RetainedHandling.PROCESS);
        assertThat(subscription.onPoison()).isEqualTo(PoisonHandling.DISCARD);
        assertThat(subscription.prefetch()).isEqualTo(7);
        assertThat(subscription.maxBodyBytes()).isEqualTo(2048);
        assertThat(subscription.initialBackoff()).isEqualTo(Duration.ofMillis(250));
        assertThat(subscription.variables()).containsOnlyKeys("value", "sensor");
    }

    @Test
    void invalidSubscriptionPreventsStartup() {
        runner.withPropertyValues(
                        P + "brokers.main.host=h",
                        P + "subscriptions[0].name=broken",
                        P + "subscriptions[0].topic-filter=a/b",
                        P + "subscriptions[0].action=correlate-message")
                .run(context ->
                        assertThat(context).hasFailed().getFailure().hasStackTraceContaining("requires messageName"));
    }

    @Test
    void invalidQosPreventsStartup() {
        runner.withPropertyValues(
                        P + "brokers.main.host=h",
                        P + "subscriptions[0].name=broken",
                        P + "subscriptions[0].topic-filter=a/b",
                        P + "subscriptions[0].qos=3",
                        P + "subscriptions[0].action=start-process",
                        P + "subscriptions[0].process-definition-key=p")
                .run(context ->
                        assertThat(context).hasFailed().getFailure().hasStackTraceContaining("QoS must be 0, 1 or 2"));
    }
}
