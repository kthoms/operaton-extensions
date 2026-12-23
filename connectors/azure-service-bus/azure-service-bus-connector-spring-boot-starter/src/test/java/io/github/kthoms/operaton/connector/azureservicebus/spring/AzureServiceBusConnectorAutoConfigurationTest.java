/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.azureservicebus.AzureConnectionRegistry;
import io.github.kthoms.operaton.connector.azureservicebus.AzureServiceBusConnectorPlugin;
import io.github.kthoms.operaton.connector.azureservicebus.AzureServiceBusException;
import io.github.kthoms.operaton.connector.azureservicebus.delegate.ServiceBusSendDelegate;
import io.github.kthoms.operaton.connector.azureservicebus.inbound.InboundAction;
import io.github.kthoms.operaton.connector.azureservicebus.inbound.InboundSubscription;
import io.github.kthoms.operaton.connector.azureservicebus.inbound.PoisonHandling;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Auto-configuration and property binding; no Service Bus is needed (no subscription is started). */
class AzureServiceBusConnectorAutoConfigurationTest {

    private static final String SECRET = "SharedAccessKey=top-secret-key";
    private static final String CONNECTION_STRING =
            "Endpoint=sb://localhost;SharedAccessKeyName=RootManageSharedAccessKey;" + SECRET
                    + ";UseDevelopmentEmulator=true;";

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
    @org.springframework.boot.context.properties.EnableConfigurationProperties(AzureServiceBusConnectorProperties.class)
    static class PropertiesOnly {}

    private static final String P = "operaton.extensions.connector.azure-service-bus.";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(AzureServiceBusConnectorAutoConfiguration.class))
            .withUserConfiguration(EngineConfig.class);

    @Test
    void beansAreCreatedForAConnection() {
        runner.withPropertyValues(
                        P + "connections.main.connection-string=" + CONNECTION_STRING,
                        P + "connections.main.emulator=true")
                .run(context -> {
                    assertThat(context).hasSingleBean(AzureConnectionRegistry.class);
                    assertThat(context).hasSingleBean(AzureServiceBusConnectorPlugin.class);
                    assertThat(context.getBean("serviceBusSend")).isInstanceOf(ServiceBusSendDelegate.class);
                    assertThat(context.getBean(AzureConnectionRegistry.class)
                                    .connection(null)
                                    .name())
                            .isEqualTo("main");
                    assertThat(context.getBean(AzureServiceBusConnectorPlugin.class)
                                    .getConsumers())
                            .isEmpty();
                });
    }

    @Test
    void theStringVariableLimitDefaultsTo2000AndIsBoundToTheRegistry() {
        runner.withPropertyValues(
                        P + "connections.main.connection-string=" + CONNECTION_STRING,
                        P + "connections.main.emulator=true")
                .run(context -> assertThat(
                                context.getBean(AzureConnectionRegistry.class).stringVariableLimit())
                        .isEqualTo(2000));
        runner.withPropertyValues(
                        P + "connections.main.connection-string=" + CONNECTION_STRING,
                        P + "connections.main.emulator=true",
                        P + "string-variable-limit=3000")
                .run(context -> assertThat(
                                context.getBean(AzureConnectionRegistry.class).stringVariableLimit())
                        .isEqualTo(3000));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "4001"})
    void aStringVariableLimitOutsideOneTo4000StopsTheApplicationAtStartup(String limit) {
        runner.withPropertyValues(
                        P + "connections.main.connection-string=" + CONNECTION_STRING,
                        P + "connections.main.emulator=true",
                        P + "string-variable-limit=" + limit)
                .run(context -> assertThat(context.getStartupFailure())
                        .hasStackTraceContaining("string-variable-limit must be between 1 and 4000, was " + limit));
    }

    @Test
    void theRetiredMaxVariableLengthOfASubscriptionIsRefusedNotIgnored() {
        runner.withPropertyValues(
                        P + "connections.main.connection-string=" + CONNECTION_STRING,
                        P + "connections.main.emulator=true",
                        P + "subscriptions[0].name=orders",
                        P + "subscriptions[0].queue=order-placed",
                        P + "subscriptions[0].action=start-process",
                        P + "subscriptions[0].process-definition-key=order-process",
                        P + "subscriptions[0].max-variable-length=3000")
                .run(context -> assertThat(context.getStartupFailure())
                        .hasStackTraceContaining("max-variable-length was replaced")
                        .hasStackTraceContaining("string-variable-limit"));
    }

    /** The setter fires before the name is bound here, so the message must not be built from the name. */
    @Test
    void theRetiredMaxVariableLengthIsRefusedEvenWhenBoundBeforeTheName() {
        runner.withPropertyValues(
                        P + "connections.main.connection-string=" + CONNECTION_STRING,
                        P + "connections.main.emulator=true",
                        P + "subscriptions[0].max-variable-length=3000",
                        P + "subscriptions[0].name=orders",
                        P + "subscriptions[0].queue=order-placed",
                        P + "subscriptions[0].action=start-process",
                        P + "subscriptions[0].process-definition-key=order-process")
                .run(context -> assertThat(context.getStartupFailure())
                        .hasStackTraceContaining("max-variable-length was replaced")
                        .hasStackTraceContaining("string-variable-limit")
                        .satisfies(e -> assertThat(stackText(e)).doesNotContain("'null'")));
    }

    private static String stackText(Throwable e) {
        StringBuilder text = new StringBuilder();
        for (Throwable t = e; t != null; t = t.getCause()) {
            text.append(t.getMessage()).append('\n');
        }
        return text.toString();
    }

    @Test
    void maxBodyBytesIsBoundToTheSubscriptionAndDefaultsTo10MiB() {
        new ApplicationContextRunner()
                .withUserConfiguration(PropertiesOnly.class)
                .withPropertyValues(
                        P + "subscriptions[0].name=orders",
                        P + "subscriptions[0].queue=order-placed",
                        P + "subscriptions[0].action=start-process",
                        P + "subscriptions[0].process-definition-key=order-process",
                        P + "subscriptions[0].max-body-bytes=2048",
                        P + "subscriptions[1].name=other",
                        P + "subscriptions[1].queue=other-q",
                        P + "subscriptions[1].action=start-process",
                        P + "subscriptions[1].process-definition-key=order-process")
                .run(context -> {
                    var subscriptions = context.getBean(AzureServiceBusConnectorProperties.class)
                            .getSubscriptions();
                    assertThat(subscriptions.get(0).toSubscription().maxBodyBytes())
                            .isEqualTo(2048);
                    assertThat(subscriptions.get(1).toSubscription().maxBodyBytes())
                            .isEqualTo(10L * 1024 * 1024);
                });
    }

    @Test
    void noConnectionStopsTheApplicationAtStartup() {
        runner.run(
                context -> assertThat(context.getStartupFailure())
                        .hasRootCauseMessage(
                                "No Azure Service Bus connection configured: define at least one connection under operaton.extensions.connector.azure-service-bus.connections"));
    }

    @Test
    void canBeDisabled() {
        runner.withPropertyValues(P + "enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(AzureServiceBusConnectorPlugin.class));
    }

    @Test
    void invalidConnectionStopsTheApplicationAtStartup() {
        runner.withPropertyValues(
                        P + "connections.main.connection-string=" + CONNECTION_STRING,
                        P + "connections.main.emulator=true",
                        P + "connections.main.send-timeout=0s")
                .run(
                        context -> assertThat(context.getStartupFailure())
                                .hasRootCauseMessage(
                                        "Azure Service Bus connection 'main': send-timeout must be between PT1S and PT10M, was PT0S"));
    }

    @Test
    void anOverTheBoundSettingStopsTheApplicationAtStartup() {
        runner.withPropertyValues(
                        P + "connections.main.connection-string=" + CONNECTION_STRING,
                        P + "connections.main.emulator=true",
                        P + "connections.main.send-timeout=11m")
                .run(
                        context -> assertThat(context.getStartupFailure())
                                .hasRootCauseMessage(
                                        "Azure Service Bus connection 'main': send-timeout must be between PT1S and PT10M, was PT11M"));
    }

    @Test
    void aRetryDelayOfSendTimeoutOrMoreStopsTheApplicationAtStartup() {
        runner.withPropertyValues(
                        P + "connections.main.connection-string=" + CONNECTION_STRING,
                        P + "connections.main.emulator=true",
                        P + "connections.main.send-timeout=5s",
                        P + "connections.main.retry-delay=5s")
                .run(context -> assertThat(context.getStartupFailure())
                        .rootCause()
                        .hasMessageContaining("retry-delay must be positive and less than send-timeout")
                        .hasMessageContaining("was PT5S"));
    }

    @Test
    void aShutdownTimeoutOutsideItsBoundsStopsTheApplicationAtStartup() {
        for (String bad : new String[] {"11m", "0s", "600001ms", "9223372036854775807s", "-5s", "500us"}) {
            runner.withPropertyValues(
                            P + "connections.main.connection-string=" + CONNECTION_STRING,
                            P + "connections.main.emulator=true",
                            P + "consumer.shutdown-timeout=" + bad)
                    .run(
                            context -> assertThat(context.getStartupFailure())
                                    .as("shutdown-timeout=" + bad)
                                    .rootCause()
                                    .isInstanceOf(AzureServiceBusException.class)
                                    .hasMessageContaining(
                                            "operaton.extensions.connector.azure-service-bus.consumer.shutdown-timeout must be between"));
        }
    }

    @Test
    void anOverTheBoundSubscriptionSettingStopsTheApplicationAtStartup() {
        runner.withPropertyValues(
                        P + "connections.main.connection-string=" + CONNECTION_STRING,
                        P + "connections.main.emulator=true",
                        P + "subscriptions[0].name=orders",
                        P + "subscriptions[0].queue=order-placed",
                        P + "subscriptions[0].action=start-process",
                        P + "subscriptions[0].process-definition-key=order-process",
                        P + "subscriptions[0].prefetch-count=8001")
                .run(context -> assertThat(context.getStartupFailure())
                        .rootCause()
                        .hasMessageContaining("prefetch-count must be between 0 and 8000, was 8001"));
    }

    @Test
    void subscriptionsAreBoundAndValidated() {
        new ApplicationContextRunner()
                .withUserConfiguration(PropertiesOnly.class)
                .withPropertyValues(
                        P + "connections.main.connection-string=" + CONNECTION_STRING,
                        P + "connections.main.emulator=true",
                        P + "subscriptions[0].name=orders",
                        P + "subscriptions[0].queue=order-placed",
                        P + "subscriptions[0].action=start-process",
                        P + "subscriptions[0].process-definition-key=order-process",
                        P + "subscriptions[0].business-key=$.orderId",
                        P + "subscriptions[0].variables.amount=$.amount",
                        P + "subscriptions[0].concurrency=4",
                        P + "subscriptions[0].max-lock-renewal=2m",
                        P + "subscriptions[0].retry-backoff=20s",
                        P + "subscriptions[1].name=payments",
                        P + "subscriptions[1].topic=payments",
                        P + "subscriptions[1].subscription=engine",
                        P + "subscriptions[1].action=correlate-message",
                        P + "subscriptions[1].message-name=payment-received",
                        P + "subscriptions[1].business-key=$.orderId",
                        P + "subscriptions[1].on-poison=drop",
                        P + "consumer.shutdown-timeout=3s")
                .run(context -> {
                    AzureServiceBusConnectorProperties properties =
                            context.getBean(AzureServiceBusConnectorProperties.class);
                    InboundSubscription s = properties.getSubscriptions().get(0).toSubscription();
                    assertThat(s.action()).isEqualTo(InboundAction.START_PROCESS);
                    assertThat(s.onPoison()).isEqualTo(PoisonHandling.DEAD_LETTER);
                    assertThat(s.concurrency()).isEqualTo(4);
                    assertThat(s.maxLockRenewal()).isEqualTo(Duration.ofMinutes(2));
                    assertThat(s.retryBackoff()).isEqualTo(Duration.ofSeconds(20));
                    assertThat(s.variables()).containsOnlyKeys("amount");
                    InboundSubscription p = properties.getSubscriptions().get(1).toSubscription();
                    assertThat(p.entity()).isEqualTo("payments/engine");
                    assertThat(p.onPoison()).isEqualTo(PoisonHandling.DROP);
                    assertThat(p.retryBackoff()).isEqualTo(Duration.ofSeconds(5));
                    assertThat(properties.getConsumer().getShutdownTimeout()).isEqualTo(Duration.ofSeconds(3));
                });
    }

    @Test
    void invalidSubscriptionStopsTheApplicationAtStartup() {
        runner.withPropertyValues(
                        P + "connections.main.connection-string=" + CONNECTION_STRING,
                        P + "connections.main.emulator=true",
                        P + "subscriptions[0].name=orders",
                        P + "subscriptions[0].queue=q",
                        P + "subscriptions[0].action=start-process")
                .run(
                        context -> assertThat(context.getStartupFailure())
                                .hasRootCauseMessage(
                                        "Service Bus subscription 'orders': action START_PROCESS requires processDefinitionKey"));
    }

    @Test
    void connectionPropertiesBindAndTheSecretIsNeverPrinted() {
        new ApplicationContextRunner()
                .withUserConfiguration(PropertiesOnly.class)
                .withPropertyValues(
                        P + "connections.main.fully-qualified-namespace=ns.servicebus.windows.net",
                        P + "connections.main.transport=amqp-web-sockets",
                        P + "connections.main.max-retries=5",
                        P + "connections.main.retry-delay=2s",
                        P + "connections.main.max-body-bytes=1000000",
                        P + "connections.other.connection-string=" + CONNECTION_STRING,
                        P + "connections.other.emulator=true")
                .run(context -> {
                    var connections = context.getBean(AzureServiceBusConnectorProperties.class)
                            .getConnections();
                    var main = connections.get("main");
                    assertThat(main.getFullyQualifiedNamespace()).isEqualTo("ns.servicebus.windows.net");
                    assertThat(main.getTransport().name()).isEqualTo("AMQP_WEB_SOCKETS");
                    assertThat(main.getMaxRetries()).isEqualTo(5);
                    assertThat(main.getRetryDelay()).isEqualTo(Duration.ofSeconds(2));
                    assertThat(main.getMaxBodyBytes()).isEqualTo(1_000_000);
                    assertThat(connections.get("other").toString()).doesNotContain("top-secret-key");
                });
    }
}
