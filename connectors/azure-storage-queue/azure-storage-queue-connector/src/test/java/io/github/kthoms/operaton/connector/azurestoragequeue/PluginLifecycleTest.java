/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.azurestoragequeue.inbound.InboundSubscription;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngineConfiguration;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/** Starting, stopping and refusing at start: the consumer lifecycle of the plugin. */
class PluginLifecycleTest {

    private static ProcessEngineConfigurationImpl configuration(String name, AzureStorageQueueConnectorPlugin plugin) {
        ProcessEngineConfigurationImpl configuration = (ProcessEngineConfigurationImpl)
                ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration()
                        .setProcessEngineName(name)
                        .setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1")
                        .setJobExecutorActivate(false);
        configuration.getProcessEnginePlugins().add(plugin);
        return configuration;
    }

    private static InboundSubscription subscription(String queue) {
        return InboundSubscription.builder("s")
                .queue(queue)
                .startProcess("p")
                .onPoison(io.github.kthoms.operaton.connector.azurestoragequeue.inbound.PoisonHandling.DROP)
                .pollInterval(Duration.ofMillis(100))
                .build();
    }

    @Test
    void consumersStartWithTheEngineAndStopOnClose() {
        AzureStorageQueueConnectorPlugin plugin = EngineSupport.plugin();
        plugin.setAutoStartConsumers(true);
        plugin.setSubscriptions(List.of(subscription(AzuriteSupport.newQueue())));
        ProcessEngine engine = configuration("queue-life-1", plugin).buildProcessEngine();
        try {
            assertThat(plugin.getConsumers()).hasSize(1);
            assertThatThrownBy(() -> plugin.startConsumers(engine))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("already started");
            plugin.stopConsumers();
            assertThat(plugin.getConsumers()).isEmpty();
            plugin.stopConsumers();
            plugin.startConsumers(engine);
            assertThat(plugin.getConsumers()).hasSize(1);
        } finally {
            engine.close();
            plugin.close();
            plugin.close();
        }
        assertThatThrownBy(() -> plugin.startConsumers(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("closed");
    }

    @Test
    void aMissingQueueStopsTheEngineStart() {
        AzureStorageQueueConnectorPlugin plugin = EngineSupport.plugin();
        plugin.setAutoStartConsumers(true);
        plugin.setSubscriptions(List.of(subscription("no-such-queue-q")));
        try {
            assertThatThrownBy(() -> configuration("queue-life-2", plugin).buildProcessEngine())
                    .hasMessageContaining("subscription 's'")
                    .hasMessageContaining("HTTP 404 QueueNotFound");
            assertThat(plugin.getConsumers()).isEmpty();
        } finally {
            plugin.close();
        }
    }

    @Test
    void aMissingPoisonQueueStopsTheEngineStart() {
        AzureStorageQueueConnectorPlugin plugin = EngineSupport.plugin();
        plugin.setAutoStartConsumers(true);
        plugin.setSubscriptions(List.of(InboundSubscription.builder("s")
                .queue(AzuriteSupport.newQueue())
                .startProcess("p")
                .poisonQueue("no-such-poison-q")
                .build()));
        try {
            assertThatThrownBy(() -> configuration("queue-life-3", plugin).buildProcessEngine())
                    .hasMessageContaining("HTTP 404 QueueNotFound");
        } finally {
            plugin.close();
        }
    }

    @Test
    void aBatchSizeAboveTheConnectionsMaximumStopsTheStart() {
        QueueConnectionConfig config = AzuriteSupport.config();
        config.setMaxReceiveMessages(5);
        AzureStorageQueueConnectorPlugin plugin = new AzureStorageQueueConnectorPlugin();
        plugin.setConnections(Map.of("azure", config));
        plugin.setSubscriptions(List.of(InboundSubscription.builder("s")
                .queue(AzuriteSupport.newQueue())
                .startProcess("p")
                .poisonQueue("x-poison")
                .batchSize(6)
                .build()));
        try {
            assertThatThrownBy(() -> configuration("queue-life-4", plugin).buildProcessEngine())
                    .hasMessageContaining("batch-size 6")
                    .hasMessageContaining("max-receive-messages (5)");
        } finally {
            plugin.close();
        }
    }

    @Test
    void shutdownTimeoutIsChecked() {
        AzureStorageQueueConnectorPlugin plugin = new AzureStorageQueueConnectorPlugin();
        assertThatThrownBy(() -> plugin.setShutdownTimeout(Duration.ZERO)).hasMessageContaining("shutdown-timeout");
        assertThatThrownBy(
                        () -> plugin.setShutdownTimeout(Duration.ofMinutes(10).plusMillis(1)))
                .hasMessageContaining("shutdown-timeout");
        plugin.setShutdownTimeout(Duration.ofMinutes(10));
        plugin.setShutdownTimeoutMillis(1);
        assertThatThrownBy(() -> plugin.setShutdownTimeoutMillis(0)).hasMessageContaining("shutdown-timeout");
        plugin.close();
    }

    @Test
    void stringVariableLimitIsChecked() {
        for (int bad : new int[] {0, 4001, -1}) {
            AzureStorageQueueConnectorPlugin plugin = EngineSupport.plugin();
            plugin.setStringVariableLimit(bad);
            assertThatThrownBy(plugin::getRegistry).hasMessageContaining("string-variable-limit");
            plugin.close();
        }
        for (int ok : new int[] {1, 4000}) {
            AzureStorageQueueConnectorPlugin plugin = EngineSupport.plugin();
            plugin.setStringVariableLimit(ok);
            assertThat(plugin.getRegistry().stringVariableLimit()).isEqualTo(ok);
            plugin.close();
        }
    }
}
