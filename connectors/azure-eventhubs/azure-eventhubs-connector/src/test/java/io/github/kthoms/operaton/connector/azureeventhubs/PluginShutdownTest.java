/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.azureeventhubs.inbound.EventHubsProcessConsumer;
import io.github.kthoms.operaton.connector.azureeventhubs.inbound.InboundSubscription;
import io.github.kthoms.operaton.connector.azureeventhubs.inbound.StartPosition;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * Closing the plugin while a handler thread is inside an engine call that sends: the send needs the connection
 * registry, so closing must not hold a lock that the registry lookup needs, the registry must outlive the handlers, and
 * the round of the handler is finished and checkpointed instead of being cut off.
 */
class PluginShutdownTest {

    static final AzureEventHubsConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @Test
    @Deployment(resources = "bpmn/blocked-send.bpmn")
    void closeWhileAHandlerSendsWaitsForItsRoundAndReleasesTheRegistryOnlyAfterwards() throws Exception {
        BlockingDelegate.reset();
        String token = "tok-" + UUID.randomUUID().toString().substring(0, 8);
        String hub = EmulatorSupport.hub("shutdown");
        PLUGIN.setSubscriptions(List.of(InboundSubscription.builder("shutdown")
                .connection("azure")
                .eventHub(hub)
                .consumerGroup("start")
                .checkpointContainer("cp-shutdown")
                .startPosition(StartPosition.EARLIEST)
                .maxWaitTime(Duration.ofMillis(500))
                .startProcess("blocked-send")
                .variable("target", "const:" + EmulatorSupport.OUT)
                .variable("payload", "body")
                .build()));
        PLUGIN.startConsumers(engine.getProcessEngine());
        EventHubsProcessConsumer consumer = PLUGIN.getConsumers().get(0);

        EmulatorSupport.send(hub, null, "{\"token\":\"" + token + "\"}");
        assertThat(BlockingDelegate.entered.await(90, TimeUnit.SECONDS)).isTrue();

        // the shutdown timeout is the default 30 s: a close that waits for it fails the bound below
        Thread closer = new Thread(PLUGIN::close, "test-closer");
        long start = System.nanoTime();
        closer.start();
        await().atMost(Duration.ofSeconds(10)).until(() -> !consumer.isRunning());
        // the registry is still open while the handler is in the engine: its send below needs it
        assertThat(closer.isAlive()).isTrue();
        BlockingDelegate.release.countDown();
        closer.join(25_000);

        assertThat(closer.isAlive()).as("close() still waiting after 25 s").isFalse();
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(28));
        // a closed plugin never builds a new registry
        assertThatThrownBy(PLUGIN::getRegistry)
                .isInstanceOf(AzureEventHubsException.class)
                .hasMessageContaining("closed");
        // the handler finished its engine call and its send went out; its round was checkpointed
        assertThat(EmulatorSupport.awaitEvents(EmulatorSupport.OUT, token, 1))
                .singleElement()
                .satisfies(e -> assertThat(e.body()).contains(token));
        assertThat(consumer.handledCount()).isEqualTo(1);
        assertThat(consumer.lastError()).isNull();
        assertThat(EmulatorSupport.checkpointBlobs("cp-shutdown")).isGreaterThanOrEqualTo(1);
    }
}
