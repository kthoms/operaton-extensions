/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Level;
import io.github.kthoms.operaton.connector.azurestoragequeue.AzureStorageQueueConnectorPlugin;
import io.github.kthoms.operaton.connector.azurestoragequeue.AzuriteSupport;
import io.github.kthoms.operaton.connector.azurestoragequeue.LogCapture;
import io.github.kthoms.operaton.connector.azurestoragequeue.QueueConnectionConfig;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.testcontainers.azure.AzuriteContainer;

/** The service goes away while a consumer polls, and the service is not there at all when the engine starts. */
class ConsumerOutageTest {

    private static ProcessEngine engine(String name, AzureStorageQueueConnectorPlugin plugin) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1");
        configuration.setJobExecutorActivate(false);
        configuration.setDatabaseSchemaUpdate("true");
        configuration.getProcessEnginePlugins().add(new org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin());
        configuration.getProcessEnginePlugins().add(plugin);
        return configuration.buildProcessEngine();
    }

    @Test
    void aPausedServiceIsWarnedAboutAndTheConsumerRecoversWhenItComesBack() {
        try (AzuriteContainer azurite = AzuriteSupport.newContainer()) {
            azurite.start();
            QueueConnectionConfig config = AzuriteSupport.config();
            config.setEndpoint(
                    "http://" + azurite.getHost() + ":" + azurite.getMappedPort(10001) + "/" + AzuriteSupport.ACCOUNT);
            config.setCallTimeout(Duration.ofSeconds(2));
            config.setConnectTimeout(Duration.ofSeconds(1));
            var queue = new com.azure.storage.queue.QueueClientBuilder()
                    .connectionString("DefaultEndpointsProtocol=http;AccountName=" + AzuriteSupport.ACCOUNT
                            + ";AccountKey=" + AzuriteSupport.KEY + ";QueueEndpoint=" + config.getEndpoint() + ";")
                    .queueName("outage-queue")
                    .buildClient();
            queue.create();
            AzureStorageQueueConnectorPlugin plugin = new AzureStorageQueueConnectorPlugin();
            plugin.setConnections(Map.of("a", config));
            plugin.setSubscriptions(List.of(InboundSubscription.builder("outage")
                    .queue("outage-queue")
                    .startProcess("none")
                    .onPoison(PoisonHandling.DROP)
                    .pollInterval(Duration.ofMillis(100))
                    .build()));
            ProcessEngine engine = engine("queue-outage", plugin);
            try (LogCapture log = LogCapture.ofConnector()) {
                var docker = azurite.getDockerClient();
                docker.pauseContainerCmd(azurite.getContainerId()).exec();
                try {
                    await().atMost(Duration.ofSeconds(30)).until(() -> log.has(Level.WARN, "Receiving from queue"));
                    assertThat(plugin.getConsumers()).hasSize(1);
                    assertThat(log.text()).doesNotContain(AzuriteSupport.KEY);
                } finally {
                    docker.unpauseContainerCmd(azurite.getContainerId()).exec();
                }
                // back again: a message that cannot be mapped (not JSON, no process "none") is handled, i.e. consumed
                queue.sendMessage("not json");
                await().atMost(Duration.ofSeconds(60))
                        .until(() -> queue.peekMessages(1, null, null).stream()
                                .findAny()
                                .isEmpty());
            } finally {
                plugin.close();
                engine.close();
            }
        }
    }

    @Test
    void anUnreachableServiceStopsTheEngineStartWithinTheStartupTimeout() {
        QueueConnectionConfig config = AzuriteSupport.config();
        config.setEndpoint("http://127.0.0.1:1/" + AzuriteSupport.ACCOUNT);
        config.setCallTimeout(Duration.ofSeconds(2));
        config.setConnectTimeout(Duration.ofSeconds(1));
        config.setStartupTimeout(Duration.ofSeconds(2));
        AzureStorageQueueConnectorPlugin plugin = new AzureStorageQueueConnectorPlugin();
        plugin.setConnections(Map.of("a", config));
        plugin.setAutoStartConsumers(true);
        plugin.setSubscriptions(List.of(InboundSubscription.builder("s")
                .queue("some-queue")
                .startProcess("p")
                .onPoison(PoisonHandling.DROP)
                .build()));
        long start = System.nanoTime();
        try {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> engine("queue-unreachable", plugin))
                    .hasMessageContaining("subscription 's'")
                    .hasMessageContaining("check the queue failed");
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(20));
            assertThat(plugin.getConsumers()).isEmpty();
        } finally {
            plugin.close();
        }
    }
}
