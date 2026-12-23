/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.azureeventhubs.inbound.InboundSubscription;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * The lifecycle of the plugin on a real embedded engine, without Azure: nothing here reaches the network (the
 * connection string names a host that is never contacted because no producer or consumer is created).
 */
class PluginLifecycleTest {

    private static final String CS =
            "Endpoint=sb://ns.servicebus.windows.net/;SharedAccessKeyName=k;SharedAccessKey=c2VjcmV0c2VjcmV0c2VjcmV0";

    private static AzureEventHubsConnectorPlugin plugin(String connection) {
        AzureConnectionConfig config = new AzureConnectionConfig();
        config.setConnectionString(CS);
        AzureEventHubsConnectorPlugin plugin = new AzureEventHubsConnectorPlugin();
        plugin.setConnections(Map.of(connection, config));
        plugin.setAutoStartConsumers(false);
        return plugin;
    }

    private static final AzureEventHubsConnectorPlugin PLUGIN = plugin("azure");

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @Test
    void aClosedPluginRefusesTheRegistryAndANewStartAndCloseIsIdempotent() {
        AzureEventHubsConnectorPlugin own = plugin("azure");
        assertThat(own.getRegistry()).isNotNull();

        own.close();
        own.close();

        assertThatThrownBy(own::getRegistry)
                .isInstanceOf(AzureEventHubsException.class)
                .hasMessageContaining("closed");
        assertThatThrownBy(() -> own.startConsumers(engine.getProcessEngine()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("closed");
        assertThat(own.getConsumers()).isEmpty();
    }

    @Test
    void aSubscriptionOnAnUnknownConnectionFailsTheStartLoudlyAndLeavesNoConsumerAndAllowsAnotherStart() {
        AzureEventHubsConnectorPlugin own = plugin("azure");
        own.setSubscriptions(List.of(InboundSubscription.builder("s")
                .connection("nope")
                .eventHub("hub")
                .startProcess("p")
                .build()));
        try {
            assertThatThrownBy(() -> own.startConsumers(engine.getProcessEngine()))
                    .isInstanceOf(AzureEventHubsException.class)
                    .hasMessageContaining("nope");
            assertThat(own.getConsumers()).isEmpty();
            // the failed start did not leave the plugin "already started"
            assertThatThrownBy(() -> own.startConsumers(engine.getProcessEngine()))
                    .isInstanceOf(AzureEventHubsException.class)
                    .hasMessageContaining("nope");
        } finally {
            own.close();
        }
    }

    @Test
    void aPluginWithoutSubscriptionsStartsNoConsumerAndCannotBeStartedTwiceWithoutStopping() {
        AzureEventHubsConnectorPlugin own = plugin("azure");
        try {
            own.startConsumers(engine.getProcessEngine());
            assertThat(own.getConsumers()).isEmpty();
            assertThatThrownBy(() -> own.startConsumers(engine.getProcessEngine()))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("already started");
            own.stopConsumers();
            own.startConsumers(engine.getProcessEngine());
        } finally {
            own.close();
        }
    }

    private static InboundSubscription.Builder route(String name, String hub) {
        return InboundSubscription.builder(name).eventHub(hub).startProcess("p");
    }

    @Test
    void twoSubscriptionsWithOneNameStopTheStartBeforeAnyConsumerStarts() {
        AzureEventHubsConnectorPlugin own = plugin("azure");
        own.setSubscriptions(
                List.of(route("same", "a").build(), route("same", "b").build()));
        try {
            assertThatThrownBy(() -> own.startConsumers(engine.getProcessEngine()))
                    .isInstanceOf(AzureEventHubsException.class)
                    .hasMessageContaining("Two Event Hubs subscriptions are named 'same'")
                    .hasMessageContaining("event hub 'a'")
                    .hasMessageContaining("event hub 'b'");
            assertThat(own.getConsumers()).isEmpty();
        } finally {
            own.close();
        }
    }

    @Test
    void twoSubscriptionsOnTheSamePartitionsStopTheStartNamingBoth() {
        AzureEventHubsConnectorPlugin own = plugin("azure");
        // the first names connection, group and container explicitly, the second takes the defaults that resolve to
        // the same ones, and writes the event hub in another case (Event Hubs names ignore case)
        own.setSubscriptions(List.of(
                route("first", "orders")
                        .connection("azure")
                        .consumerGroup("$Default")
                        .checkpointContainer(AzureConnectionConfig.DEFAULT_CHECKPOINT_CONTAINER)
                        .build(),
                route("second", "Orders").build()));
        try {
            assertThatThrownBy(() -> own.startConsumers(engine.getProcessEngine()))
                    .isInstanceOf(AzureEventHubsException.class)
                    .hasMessageContaining("'first' and 'second'")
                    .hasMessageContaining("consumer group '$Default'")
                    .hasMessageContaining("connection 'azure'")
                    .hasMessageContaining("split the partitions");
            assertThat(own.getConsumers()).isEmpty();
        } finally {
            own.close();
        }
    }

    @Test
    void subscriptionsThatDifferInTheEventHubTheGroupOrTheContainerCanRunSideBySide() {
        AzureEventHubsConnectorPlugin own = plugin("azure");
        try {
            AzureEventHubsConnectorPlugin.checkDistinct(
                    List.of(
                            route("a", "orders").build(),
                            route("b", "orders").consumerGroup("audit").build(),
                            route("c", "orders").checkpointContainer("other").build(),
                            route("d", "payments").build()),
                    own.getRegistry());
            // a consumer group that differs only in case is the same group
            assertThatThrownBy(() -> AzureEventHubsConnectorPlugin.checkDistinct(
                            List.of(
                                    route("a", "orders").consumerGroup("audit").build(),
                                    route("b", "orders").consumerGroup("AUDIT").build()),
                            own.getRegistry()))
                    .hasMessageContaining("'a' and 'b'");
        } finally {
            own.close();
        }
    }
}
