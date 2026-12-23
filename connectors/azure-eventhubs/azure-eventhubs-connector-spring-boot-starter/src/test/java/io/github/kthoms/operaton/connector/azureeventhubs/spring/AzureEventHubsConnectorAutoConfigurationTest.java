/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.azureeventhubs.AzureConnectionConfig;
import io.github.kthoms.operaton.connector.azureeventhubs.AzureConnectionRegistry;
import io.github.kthoms.operaton.connector.azureeventhubs.AzureEventHubsConnectorPlugin;
import io.github.kthoms.operaton.connector.azureeventhubs.delegate.EventHubsSendDelegate;
import io.github.kthoms.operaton.connector.azureeventhubs.inbound.BodyFormat;
import io.github.kthoms.operaton.connector.azureeventhubs.inbound.FailureHandling;
import io.github.kthoms.operaton.connector.azureeventhubs.inbound.InboundAction;
import io.github.kthoms.operaton.connector.azureeventhubs.inbound.InboundSubscription;
import io.github.kthoms.operaton.connector.azureeventhubs.inbound.StartPosition;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Auto-configuration and property binding; no Event Hubs is needed (no subscription is started). */
class AzureEventHubsConnectorAutoConfigurationTest {

    private static final String SECRET = "SharedAccessKey=top-secret-key";
    private static final String CONNECTION_STRING =
            "Endpoint=sb://localhost:5672;SharedAccessKeyName=RootManageSharedAccessKey;" + SECRET
                    + ";UseDevelopmentEmulator=true;";
    private static final String STORAGE_SECRET = "AccountKey=storage-top-secret";
    private static final String CHECKPOINT_STRING =
            "DefaultEndpointsProtocol=https;AccountName=acct;" + STORAGE_SECRET + ";EndpointSuffix=core.windows.net";

    @Configuration(proxyBeanMethods = false)
    static class EngineConfig {
        @Bean(destroyMethod = "close")
        ProcessEngine processEngine() {
            return new StandaloneInMemProcessEngineConfiguration()
                    .setJdbcUrl("jdbc:h2:mem:eventhubs-starter-test;DB_CLOSE_DELAY=1000")
                    .setJobExecutorActivate(false)
                    .setDatabaseSchemaUpdate("true")
                    .buildProcessEngine();
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(AzureEventHubsConnectorProperties.class)
    static class PropertiesOnly {}

    private static final String P = "operaton.extensions.connector.azure-eventhubs.";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(AzureEventHubsConnectorAutoConfiguration.class))
            .withUserConfiguration(EngineConfig.class);

    private final ApplicationContextRunner propertiesOnly =
            new ApplicationContextRunner().withUserConfiguration(PropertiesOnly.class);

    private static String[] connection(String... more) {
        String[] base = {
            P + "connections.main.connection-string=" + CONNECTION_STRING, P + "connections.main.emulator=true"
        };
        String[] all = new String[base.length + more.length];
        System.arraycopy(base, 0, all, 0, base.length);
        System.arraycopy(more, 0, all, base.length, more.length);
        return all;
    }

    @Test
    void beansAreCreatedForAConnection() {
        runner.withPropertyValues(connection()).run(context -> {
            assertThat(context).hasSingleBean(AzureConnectionRegistry.class);
            assertThat(context).hasSingleBean(AzureEventHubsConnectorPlugin.class);
            assertThat(context.getBean("eventHubsSend")).isInstanceOf(EventHubsSendDelegate.class);
            assertThat(context.getBean(AzureConnectionRegistry.class)
                            .connection(null)
                            .name())
                    .isEqualTo("main");
            assertThat(context.getBean(AzureEventHubsConnectorPlugin.class).getConsumers())
                    .isEmpty();
        });
    }

    @Test
    void theDefaultConnectionIsBound() {
        runner.withPropertyValues(connection(
                        P + "connections.second.connection-string=" + CONNECTION_STRING,
                        P + "connections.second.emulator=true",
                        P + "default-connection=second"))
                .run(context -> assertThat(context.getBean(AzureConnectionRegistry.class)
                                .connection(null)
                                .name())
                        .isEqualTo("second"));
    }

    @Test
    void theStringVariableLimitDefaultsTo2000AndIsBoundToTheRegistry() {
        runner.withPropertyValues(connection())
                .run(context -> assertThat(
                                context.getBean(AzureConnectionRegistry.class).stringVariableLimit())
                        .isEqualTo(2000));
        runner.withPropertyValues(connection(P + "string-variable-limit=3000"))
                .run(context -> assertThat(
                                context.getBean(AzureConnectionRegistry.class).stringVariableLimit())
                        .isEqualTo(3000));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "4001"})
    void aStringVariableLimitOutsideOneTo4000StopsTheApplicationAtStartup(String limit) {
        runner.withPropertyValues(connection(P + "string-variable-limit=" + limit))
                .run(context -> assertThat(context.getStartupFailure())
                        .hasStackTraceContaining("string-variable-limit must be between 1 and 4000, was " + limit));
    }

    @Test
    void noConnectionStopsTheApplicationAtStartup() {
        runner.run(
                context -> assertThat(context.getStartupFailure())
                        .hasRootCauseMessage(
                                "No Azure Event Hubs connection configured: define at least one connection under operaton.extensions.connector.azure-eventhubs.connections"));
    }

    @Test
    void canBeDisabled() {
        runner.withPropertyValues(P + "enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(AzureEventHubsConnectorPlugin.class));
    }

    @Test
    void invalidConnectionStopsTheApplicationAtStartup() {
        runner.withPropertyValues(connection(P + "connections.main.send-timeout=0s"))
                .run(
                        context -> assertThat(context.getStartupFailure())
                                .hasRootCauseMessage(
                                        "Azure Event Hubs connection 'main': send-timeout must be between PT1S and PT10M, was PT0S"));
    }

    @Test
    void invalidSubscriptionStopsTheApplicationAtStartup() {
        runner.withPropertyValues(connection(
                        P + "subscriptions[0].name=orders",
                        P + "subscriptions[0].event-hub=h",
                        P + "subscriptions[0].action=start-process"))
                .run(context -> assertThat(context.getStartupFailure())
                        .hasStackTraceContaining("action START_PROCESS requires processDefinitionKey"));
    }

    @Test
    void everyConnectionPropertyIsBound() {
        propertiesOnly
                .withPropertyValues(
                        P + "connections.main.fully-qualified-namespace=ns.servicebus.windows.net",
                        P + "connections.main.transport=amqp-web-sockets",
                        P + "connections.main.send-timeout=45s",
                        P + "connections.main.max-retries=5",
                        P + "connections.main.retry-delay=2s",
                        P + "connections.main.max-body-bytes=1000000",
                        P + "connections.main.startup-timeout=40s",
                        P + "connections.main.checkpoint-blob-endpoint=https://acct.blob.core.windows.net",
                        P + "connections.main.checkpoint-container=my-checkpoints",
                        P + "connections.main.create-checkpoint-container=false",
                        P + "connections.other.connection-string=" + CONNECTION_STRING,
                        P + "connections.other.emulator=true",
                        P + "connections.other.checkpoint-connection-string=" + CHECKPOINT_STRING)
                .run(context -> {
                    var connections = context.getBean(AzureEventHubsConnectorProperties.class)
                            .getConnections();
                    AzureConnectionConfig main = connections.get("main");
                    assertThat(main.getFullyQualifiedNamespace()).isEqualTo("ns.servicebus.windows.net");
                    assertThat(main.getTransport().name()).isEqualTo("AMQP_WEB_SOCKETS");
                    assertThat(main.getSendTimeout()).isEqualTo(Duration.ofSeconds(45));
                    assertThat(main.getMaxRetries()).isEqualTo(5);
                    assertThat(main.getRetryDelay()).isEqualTo(Duration.ofSeconds(2));
                    assertThat(main.getMaxBodyBytes()).isEqualTo(1_000_000);
                    assertThat(main.getStartupTimeout()).isEqualTo(Duration.ofSeconds(40));
                    assertThat(main.getCheckpointBlobEndpoint()).isEqualTo("https://acct.blob.core.windows.net");
                    assertThat(main.getCheckpointContainer()).isEqualTo("my-checkpoints");
                    assertThat(main.isCreateCheckpointContainer()).isFalse();
                    assertThat(main.isEmulator()).isFalse();
                    AzureConnectionConfig other = connections.get("other");
                    assertThat(other.getConnectionString()).isEqualTo(CONNECTION_STRING);
                    assertThat(other.isEmulator()).isTrue();
                    assertThat(other.getCheckpointConnectionString()).isEqualTo(CHECKPOINT_STRING);
                    // the defaults
                    assertThat(other.getSendTimeout()).isEqualTo(Duration.ofSeconds(30));
                    assertThat(other.getCheckpointContainer()).isEqualTo("operaton-eventhubs-checkpoints");
                    assertThat(other.isCreateCheckpointContainer()).isTrue();
                    // no secret is ever printed
                    assertThat(other.toString())
                            .doesNotContain("top-secret-key")
                            .doesNotContain("storage-top-secret");
                });
    }

    @Test
    void everySubscriptionPropertyIsBoundAndDefaultsAreTheDocumentedOnes() {
        propertiesOnly
                .withPropertyValues(
                        P + "subscriptions[0].name=orders",
                        P + "subscriptions[0].connection=main",
                        P + "subscriptions[0].event-hub=orders-hub",
                        P + "subscriptions[0].consumer-group=engine",
                        P + "subscriptions[0].checkpoint-container=orders-cp",
                        P + "subscriptions[0].action=start-process",
                        P + "subscriptions[0].process-definition-key=order-process",
                        P + "subscriptions[0].tenant-id=acme",
                        P + "subscriptions[0].business-key=property:orderId",
                        P + "subscriptions[0].variables.amount=body",
                        P + "subscriptions[0].body-format=text",
                        P + "subscriptions[0].start-position=earliest",
                        P + "subscriptions[0].max-batch-size=25",
                        P + "subscriptions[0].max-wait-time=3s",
                        P + "subscriptions[0].prefetch-count=300",
                        P + "subscriptions[0].retry-backoff=20s",
                        P + "subscriptions[0].max-retry-backoff=2m",
                        P + "subscriptions[0].max-attempts=7",
                        P + "subscriptions[0].on-failure=skip",
                        P + "subscriptions[0].max-body-bytes=2048",
                        P + "subscriptions[0].deduplicate=false",
                        P + "subscriptions[0].load-balancing-interval=15s",
                        P + "subscriptions[0].ownership-expiration=2m",
                        P + "subscriptions[0].checkpoint-timeout=45s",
                        P + "subscriptions[1].name=alerts",
                        P + "subscriptions[1].event-hub=alerts-hub",
                        P + "subscriptions[1].action=correlate-message",
                        P + "subscriptions[1].message-name=alert",
                        P + "subscriptions[1].correlation-keys.orderId=$.orderId",
                        P + "subscriptions[2].name=started",
                        P + "subscriptions[2].event-hub=h",
                        P + "subscriptions[2].action=start-by-message",
                        P + "subscriptions[2].message-name=start-by-event",
                        P + "consumer.shutdown-timeout=3s")
                .run(context -> {
                    AzureEventHubsConnectorProperties properties =
                            context.getBean(AzureEventHubsConnectorProperties.class);
                    InboundSubscription s = properties.getSubscriptions().get(0).toSubscription();
                    assertThat(s.name()).isEqualTo("orders");
                    assertThat(s.connection()).isEqualTo("main");
                    assertThat(s.eventHub()).isEqualTo("orders-hub");
                    assertThat(s.consumerGroup()).isEqualTo("engine");
                    assertThat(s.checkpointContainer()).isEqualTo("orders-cp");
                    assertThat(s.action()).isEqualTo(InboundAction.START_PROCESS);
                    assertThat(s.processDefinitionKey()).isEqualTo("order-process");
                    assertThat(s.tenantId()).isEqualTo("acme");
                    assertThat(s.variables()).containsOnlyKeys("amount");
                    assertThat(s.businessKey()).hasToString("property:orderId");
                    assertThat(s.bodyFormat()).isEqualTo(BodyFormat.TEXT);
                    assertThat(s.startPosition()).isEqualTo(StartPosition.EARLIEST);
                    assertThat(s.maxBatchSize()).isEqualTo(25);
                    assertThat(s.maxWaitTime()).isEqualTo(Duration.ofSeconds(3));
                    assertThat(s.prefetchCount()).isEqualTo(300);
                    assertThat(s.retryBackoff()).isEqualTo(Duration.ofSeconds(20));
                    assertThat(s.maxRetryBackoff()).isEqualTo(Duration.ofMinutes(2));
                    assertThat(s.maxAttempts()).isEqualTo(7);
                    assertThat(s.onFailure()).isEqualTo(FailureHandling.SKIP);
                    assertThat(s.maxBodyBytes()).isEqualTo(2048);
                    assertThat(s.deduplicate()).isFalse();
                    assertThat(s.loadBalancingInterval()).isEqualTo(Duration.ofSeconds(15));
                    assertThat(s.ownershipExpiration()).isEqualTo(Duration.ofMinutes(2));
                    assertThat(s.checkpointTimeout()).isEqualTo(Duration.ofSeconds(45));

                    InboundSubscription a = properties.getSubscriptions().get(1).toSubscription();
                    assertThat(a.action()).isEqualTo(InboundAction.CORRELATE_MESSAGE);
                    assertThat(a.messageName()).isEqualTo("alert");
                    assertThat(a.correlationKeys()).containsOnlyKeys("orderId");
                    // the defaults
                    assertThat(a.consumerGroup()).isEqualTo("$Default");
                    assertThat(a.startPosition()).isEqualTo(StartPosition.LATEST);
                    assertThat(a.onFailure()).isEqualTo(FailureHandling.BLOCK);
                    assertThat(a.deduplicate()).isTrue();
                    assertThat(a.maxBatchSize()).isEqualTo(10);
                    assertThat(a.maxBodyBytes()).isEqualTo(1024L * 1024);
                    assertThat(a.bodyFormat()).isEqualTo(BodyFormat.JSON);
                    assertThat(a.connection()).isNull();
                    assertThat(a.checkpointContainer()).isNull();
                    assertThat(a.checkpointTimeout()).isEqualTo(Duration.ofSeconds(30));

                    InboundSubscription m = properties.getSubscriptions().get(2).toSubscription();
                    assertThat(m.action()).isEqualTo(InboundAction.START_BY_MESSAGE);

                    assertThat(properties.getConsumer().getShutdownTimeout()).isEqualTo(Duration.ofSeconds(3));
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1s", "0s", "301s", "PT5M0.001S", "PT-1000000000H"})
    void aShutdownTimeoutOutsideOneMillisecondToFiveMinutesStopsTheApplicationAtStartup(String timeout) {
        runner.withPropertyValues(connection(P + "consumer.shutdown-timeout=" + timeout))
                .run(context -> assertThat(context.getStartupFailure())
                        .hasStackTraceContaining(
                                "operaton.extensions.connector.azure-eventhubs.consumer.shutdown-timeout must be"
                                        + " between 1ms and 5m, was "));
    }

    @Test
    void aNullShutdownTimeoutIsRefusedNamingTheProperty() {
        // property binding keeps the default for an empty value; a null can only come from code
        AzureEventHubsConnectorProperties properties = new AzureEventHubsConnectorProperties();
        properties.getConsumer().setShutdownTimeout(null);
        AzureConnectionConfig config = new AzureConnectionConfig();
        config.setConnectionString(CONNECTION_STRING);
        config.setEmulator(true);
        AzureConnectionRegistry registry =
                new AzureConnectionRegistry(java.util.Map.of("main", config), null, (m, f) -> {});
        try {
            assertThatThrownBy(() -> new AzureEventHubsConnectorAutoConfiguration()
                            .azureEventHubsConnectorPlugin(registry, properties))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("operaton.extensions.connector.azure-eventhubs.consumer.shutdown-timeout must be"
                            + " between 1ms and 5m, was null");
        } finally {
            registry.close();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"1ms", "5m"})
    void aShutdownTimeoutAtTheBoundsIsAccepted(String timeout) {
        runner.withPropertyValues(connection(P + "consumer.shutdown-timeout=" + timeout))
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(AzureEventHubsConnectorPlugin.class));
    }

    @Test
    void aCheckpointTimeoutOutsideItsBoundsStopsTheApplicationAtStartup() {
        runner.withPropertyValues(connection(
                        P + "subscriptions[0].name=orders",
                        P + "subscriptions[0].event-hub=h",
                        P + "subscriptions[0].action=start-process",
                        P + "subscriptions[0].process-definition-key=p",
                        P + "subscriptions[0].checkpoint-timeout=500ms"))
                .run(context -> assertThat(context.getStartupFailure())
                        .hasStackTraceContaining("checkpoint-timeout must be between PT1S and PT10M, was PT0.5S"));
    }

    @Test
    void aBackoffOverItsUpperBoundStopsTheApplicationAtStartupNamingTheSetting() {
        runner.withPropertyValues(connection(
                        P + "subscriptions[0].name=orders",
                        P + "subscriptions[0].event-hub=h",
                        P + "subscriptions[0].action=start-process",
                        P + "subscriptions[0].process-definition-key=p",
                        P + "subscriptions[0].max-retry-backoff=2h"))
                .run(context -> assertThat(context.getStartupFailure())
                        .hasStackTraceContaining("Event Hubs subscription 'orders': max-retry-backoff must be between"
                                + " retry-backoff (PT1S) and PT1H, was PT2H"));
    }

    @Test
    void anOwnershipExpirationUnderTwoIntervalsNamesTheProperties() {
        runner.withPropertyValues(connection(
                        P + "subscriptions[0].name=orders",
                        P + "subscriptions[0].event-hub=h",
                        P + "subscriptions[0].action=start-process",
                        P + "subscriptions[0].process-definition-key=p",
                        P + "subscriptions[0].ownership-expiration=45s"))
                .run(context -> assertThat(context.getStartupFailure())
                        .hasStackTraceContaining("Event Hubs subscription 'orders': ownership-expiration (PT45S)"
                                + " must be at least twice load-balancing-interval (PT30S"));
    }

    @Test
    void aConnectionTimeoutOverItsUpperBoundStopsTheApplicationAtStartupNamingTheProperty() {
        runner.withPropertyValues(connection(P + "connections.main.startup-timeout=11m"))
                .run(context -> assertThat(context.getStartupFailure())
                        .hasRootCauseMessage("Azure Event Hubs connection 'main': startup-timeout must be between PT1S"
                                + " and PT10M, was PT11M"));
    }

    @Test
    void inboundConsumersAreOffUnlessSubscriptionsAreConfigured() {
        runner.withPropertyValues(connection())
                .run(context -> assertThat(context.getBean(AzureEventHubsConnectorPlugin.class)
                                .getConsumers())
                        .isEmpty());
    }

    @Test
    void withoutAProcessEngineTheConnectionsAndTheDelegateExistButNoSubscriptionLifecycle() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AzureEventHubsConnectorAutoConfiguration.class))
                .withPropertyValues(connection())
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(AzureConnectionRegistry.class);
                    assertThat(context.getBean(AzureEventHubsConnectorPlugin.EVENTHUBS_SEND_BEAN))
                            .isInstanceOf(EventHubsSendDelegate.class);
                    assertThat(context).doesNotHaveBean(AzureEventHubsInboundLifecycle.class);
                });
        runner.withPropertyValues(connection())
                .run(context -> assertThat(context).hasSingleBean(AzureEventHubsInboundLifecycle.class));
    }

    @Test
    void theAutoConfigurationIsOrderedAfterTheOperatonStarter() throws Exception {
        org.springframework.boot.autoconfigure.AutoConfiguration annotation =
                AzureEventHubsConnectorAutoConfiguration.class.getAnnotation(
                        org.springframework.boot.autoconfigure.AutoConfiguration.class);
        assertThat(annotation.afterName())
                .containsExactly("org.operaton.bpm.spring.boot.starter.OperatonBpmAutoConfiguration");
        // the name is a real class, not a typo that Spring would ignore
        assertThat(Class.forName(annotation.afterName()[0])).isNotNull();
    }
}
