/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.gcppubsub.GcpConnectionRegistry;
import io.github.kthoms.operaton.connector.gcppubsub.GcpPubSubConnectorPlugin;
import io.github.kthoms.operaton.connector.gcppubsub.delegate.PubSubPublishDelegate;
import io.github.kthoms.operaton.connector.gcppubsub.inbound.InboundAction;
import io.github.kthoms.operaton.connector.gcppubsub.inbound.InboundSubscription;
import io.github.kthoms.operaton.connector.gcppubsub.inbound.PoisonHandling;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Auto-configuration and property binding; no Pub/Sub is needed (no subscription is started). */
class GcpPubSubConnectorAutoConfigurationTest {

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
    @org.springframework.boot.context.properties.EnableConfigurationProperties(GcpPubSubConnectorProperties.class)
    static class PropertiesOnly {}

    private static final String P = "operaton.extensions.connector.gcp-pubsub.";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(GcpPubSubConnectorAutoConfiguration.class))
            .withUserConfiguration(EngineConfig.class);

    @Test
    void beansAreCreatedForAConnection() {
        runner.withPropertyValues(
                        P + "connections.main.emulator-host=localhost:8085", P + "connections.main.project-id=demo")
                .run(context -> {
                    assertThat(context).hasSingleBean(GcpConnectionRegistry.class);
                    assertThat(context).hasSingleBean(GcpPubSubConnectorPlugin.class);
                    assertThat(context.getBean("pubsubPublish")).isInstanceOf(PubSubPublishDelegate.class);
                    assertThat(context.getBean(GcpConnectionRegistry.class)
                                    .connection(null)
                                    .name())
                            .isEqualTo("main");
                    assertThat(context.getBean(GcpPubSubConnectorPlugin.class).getConsumers())
                            .isEmpty();
                });
    }

    @Test
    void noConnectionStopsTheApplicationAtStartup() {
        runner.run(
                context -> assertThat(context.getStartupFailure())
                        .hasRootCauseMessage(
                                "No Google Cloud connection configured: define at least one connection under operaton.extensions.connector.gcp-pubsub.connections"));
    }

    @Test
    void canBeDisabled() {
        runner.withPropertyValues(P + "enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(GcpPubSubConnectorPlugin.class));
    }

    @Test
    void invalidConnectionStopsTheApplicationAtStartup() {
        runner.withPropertyValues(
                        P + "connections.main.emulator-host=localhost:8085", P + "connections.main.publish-timeout=3s")
                .run(
                        context -> assertThat(context.getStartupFailure())
                                .hasRootCauseMessage(
                                        "Google Cloud connection 'main': publish-timeout must be at least PT10S (a limit of the Pub/Sub client), was PT3S"));
    }

    @Test
    void subscriptionsAreBoundAndValidated() {
        new ApplicationContextRunner()
                .withUserConfiguration(PropertiesOnly.class)
                .withPropertyValues(
                        P + "connections.main.emulator-host=localhost:8085",
                        P + "subscriptions[0].name=orders",
                        P + "subscriptions[0].subscription=order-placed-engine",
                        P + "subscriptions[0].action=start-process",
                        P + "subscriptions[0].process-definition-key=order-process",
                        P + "subscriptions[0].business-key=$.orderId",
                        P + "subscriptions[0].variables.amount=$.amount",
                        P + "subscriptions[0].dead-letter-topic=order-placed-dlq",
                        P + "subscriptions[0].concurrency=4",
                        P + "subscriptions[0].max-ack-extension=2m",
                        P + "consumer.shutdown-timeout=3s")
                .run(context -> {
                    GcpPubSubConnectorProperties properties = context.getBean(GcpPubSubConnectorProperties.class);
                    InboundSubscription s = properties.getSubscriptions().get(0).toSubscription();
                    assertThat(s.action()).isEqualTo(InboundAction.START_PROCESS);
                    assertThat(s.onPoison()).isEqualTo(PoisonHandling.DEAD_LETTER);
                    assertThat(s.concurrency()).isEqualTo(4);
                    assertThat(s.maxAckExtension()).isEqualTo(Duration.ofMinutes(2));
                    assertThat(s.variables()).containsOnlyKeys("amount");
                    assertThat(properties.getConsumer().getShutdownTimeout()).isEqualTo(Duration.ofSeconds(3));
                });
    }

    @Test
    void invalidSubscriptionStopsTheApplicationAtStartup() {
        runner.withPropertyValues(
                        P + "connections.main.emulator-host=localhost:8085",
                        P + "subscriptions[0].name=orders",
                        P + "subscriptions[0].subscription=s",
                        P + "subscriptions[0].action=start-process")
                .run(context -> assertThat(context.getStartupFailure())
                        .hasRootCauseMessage(
                                "Pub/Sub subscription 'orders': action START_PROCESS requires processDefinitionKey"));
    }

    @Test
    void tlsAndCredentialPropertiesBindOntoTheConnection() {
        new ApplicationContextRunner()
                .withUserConfiguration(PropertiesOnly.class)
                .withPropertyValues(
                        P + "connections.main.project-id=demo",
                        P + "connections.main.trust-store=/etc/ca.p12",
                        P + "connections.main.trust-store-password=pw",
                        P + "connections.main.key-store=/etc/client.p12",
                        P + "connections.main.key-store-type=JKS",
                        P + "connections.main.endpoint=pubsub.example.com:443")
                .run(context -> {
                    var c = context.getBean(GcpPubSubConnectorProperties.class)
                            .getConnections()
                            .get("main");
                    assertThat(c.getTrustStore()).isEqualTo("/etc/ca.p12");
                    assertThat(c.getKeyStoreType()).isEqualTo("JKS");
                    assertThat(c.getTrustStoreType()).isEqualTo("PKCS12");
                    assertThat(c.getEndpoint()).isEqualTo("pubsub.example.com:443");
                    assertThat(c.toString()).doesNotContain("pw").contains("custom");
                });
    }

    @Test
    void stringVariableLimitIsBoundWithDefault2000AndOutOfRangeValuesStopTheApplication() {
        String[] connection = {
            "operaton.extensions.connector.gcp-pubsub.connections.main.emulator-host=localhost:8085",
            "operaton.extensions.connector.gcp-pubsub.connections.main.project-id=demo"
        };
        runner.withPropertyValues(connection)
                .run(context -> assertThat(
                                context.getBean(GcpConnectionRegistry.class).stringVariableLimit())
                        .isEqualTo(2000));
        runner.withPropertyValues(connection)
                .withPropertyValues("operaton.extensions.connector.gcp-pubsub.string-variable-limit=4000")
                .run(context -> assertThat(
                                context.getBean(GcpConnectionRegistry.class).stringVariableLimit())
                        .isEqualTo(4000));
        for (String value : new String[] {"0", "-1", "4001"}) {
            runner.withPropertyValues(connection)
                    .withPropertyValues("operaton.extensions.connector.gcp-pubsub.string-variable-limit=" + value)
                    .run(context -> assertThat(context)
                            .hasFailed()
                            .getFailure()
                            .hasStackTraceContaining("string-variable-limit must be between 1 and 4000, was " + value));
        }
    }
}
