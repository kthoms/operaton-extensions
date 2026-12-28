/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.azureeventhubs.AzureEventHubsConnectorPlugin;
import io.github.kthoms.operaton.connector.azureeventhubs.EmulatorSupport;
import io.github.kthoms.operaton.connector.azureeventhubs.EngineSupport;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * Two real processors of one consumer group and checkpoint container on the emulator: processor A is stuck in a {@code
 * BLOCK} retry on both partitions when processor B starts and takes one of them over. The Event Hubs client tells A of
 * the loss only after A's round returned, so A must find it out itself: the ownership read before its next retry stops
 * the round, and when A's engine call would work again (the process is deployed), A does not write its older position
 * over B's newer checkpoint.
 */
class OwnershipLossTest {

    static final AzureEventHubsConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private static final String CONTAINER =
            "cp-ownership-" + UUID.randomUUID().toString().substring(0, 8);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    /**
     * A subscription of the group {@code ownership} of the two-partition hub {@code out}: A starts {@code gated-start}, which is not deployed, so every event
     * fails in the engine and is retried in place (BLOCK), one event per round; B starts {@code start-route} and reads the outbound tests' events of the hub in large rounds.
     */
    private static EventHubsProcessConsumer consumer(
            String name, String processKey, FailureHandling onFailure, int maxBatchSize) {
        InboundSubscription subscription = InboundSubscription.builder(name)
                .connection("azure")
                .eventHub(EmulatorSupport.OUT)
                .consumerGroup("ownership")
                .checkpointContainer(CONTAINER)
                .startPosition(StartPosition.EARLIEST)
                .startProcess(processKey)
                // the outbound tests' events in this hub are of any shape: read as text, only the position is mapped,
                // so
                // no event is poison and A fails only in the engine, until gated-start is deployed
                .bodyFormat(BodyFormat.TEXT)
                .variable("sequence", "sequenceNumber")
                .onFailure(onFailure)
                .maxAttempts(1)
                .maxBatchSize(maxBatchSize)
                .maxWaitTime(Duration.ofMillis(500))
                .retryBackoff(Duration.ofMillis(200))
                .maxRetryBackoff(Duration.ofMillis(500))
                .loadBalancingInterval(Duration.ofSeconds(2))
                .ownershipExpiration(Duration.ofSeconds(10))
                .checkpointTimeout(Duration.ofSeconds(10))
                .build();
        return EventHubsProcessConsumer.create(
                subscription,
                PLUGIN.getRegistry().connection("azure"),
                engine.getRuntimeService(),
                engine.getHistoryService(),
                PLUGIN.getRegistry().stringVariableLimit(),
                (ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration(),
                Duration.ofSeconds(20));
    }

    private static Map<String, String> owners() {
        return EmulatorSupport.blobMetadata(CONTAINER, "ownership", "ownerid");
    }

    private static long checkpoint(String partitionId) {
        String value = EmulatorSupport.blobMetadata(CONTAINER, "checkpoint", "sequencenumber")
                .get(partitionId);
        return value == null ? -1 : Long.parseLong(value);
    }

    @Test
    @org.operaton.bpm.engine.test.Deployment(resources = "bpmn/recording-start.bpmn")
    void aProcessorThatLostItsPartitionDuringABlockRetryStopsAndNeverMovesTheNewOwnersCheckpointBack() {
        String token = "own-" + UUID.randomUUID().toString().substring(0, 8);
        // an event A cannot handle in each partition before A starts: A is stuck on both, whichever B takes
        for (String partition : List.of("0", "1")) {
            EmulatorSupport.sendToPartition(
                    EmulatorSupport.OUT, partition, "{\"orderId\":\"" + token + "-a" + partition + "\"}");
        }
        EventHubsProcessConsumer a = consumer("owner-a", "gated-start", FailureHandling.BLOCK, 1);
        EventHubsProcessConsumer b = consumer("owner-b", "start-route", FailureHandling.SKIP, 100);
        Deployment gated = null;
        try {
            a.start();
            await().atMost(Duration.ofSeconds(90))
                    .until(() ->
                            owners().size() == 2 && owners().values().stream().allMatch(a.ownerId()::equals));
            // A is stuck in BLOCK retries (on both partitions: the hub's first events fail there too)
            await().atMost(Duration.ofSeconds(60)).until(() -> a.errorCount() >= 6);
            assertThat(EmulatorSupport.lastSequenceNumber(EmulatorSupport.OUT, "0"))
                    .isNotNegative();
            assertThat(EmulatorSupport.lastSequenceNumber(EmulatorSupport.OUT, "1"))
                    .isNotNegative();
            assertThat(a.handledCount()).isZero();

            b.start();
            // B steals one partition from A; A finds out before its next retry
            await().atMost(Duration.ofSeconds(120)).until(() -> a.lostRoundCount() >= 1);
            // B's balancer may claim both partitions on its way in (its next iteration starts before the first claim
            // is listed) and A then steals one back: the partition B owns at a single read can be A's again two
            // seconds later, with A stuck on it and B's checkpoint never coming. Only an assignment of one partition
            // each that outlasts two balancing intervals of both processors is final: neither balancer steals from a
            // balanced split, and both renew their claim each interval (A's balancer runs beside its blocked round).
            AtomicReference<Map<String, String>> split = new AtomicReference<>(Map.of());
            await().during(Duration.ofSeconds(5)).atMost(Duration.ofSeconds(90)).until(() -> {
                Map<String, String> now = owners();
                boolean oneEach = now.size() == 2 && now.containsValue(a.ownerId()) && now.containsValue(b.ownerId());
                return oneEach && now.equals(split.getAndSet(now));
            });
            String taken = split.get().entrySet().stream()
                    .filter(e -> e.getValue().equals(b.ownerId()))
                    .map(Map.Entry::getKey)
                    .findFirst()
                    .orElseThrow();
            assertThat(taken).as("partition ids of %s", split.get()).isIn("0", "1");

            // B reads the partition from its start (A never checkpointed it) and checkpoints past the event A was stuck
            // on there: the partition's first event, sequence number 0
            for (int i = 0; i < 3; i++) {
                EmulatorSupport.sendToPartition(
                        EmulatorSupport.OUT, taken, "{\"orderId\":\"" + token + "-b" + i + "\"}");
            }
            long last = EmulatorSupport.lastSequenceNumber(EmulatorSupport.OUT, taken);
            assertThat(last)
                    .as("the taken partition holds more than the event A is stuck on")
                    .isPositive();
            await().atMost(Duration.ofSeconds(120)).until(() -> checkpoint(taken) >= last);

            // A's engine call would now work: a round of A still retrying on the taken partition would succeed and
            // write its older position over B's
            gated = engine.getRepositoryService()
                    .createDeployment()
                    .addClasspathResource("bpmn/gated-start.bpmn")
                    .deploy();
            // A retries every 500 ms at most: a round of A still retrying on the taken partition would succeed within
            // these seconds and write sequence number 0 over B's checkpoint. Ownership may move again meanwhile (the
            // client balances on), but a new owner starts at the last checkpoint, so it never goes back legitimately.
            await().during(Duration.ofSeconds(5)).atMost(Duration.ofSeconds(10)).until(() -> checkpoint(taken) >= last);
        } finally {
            a.close();
            b.close();
            if (gated != null) {
                engine.getRepositoryService().deleteDeployment(gated.getId(), true);
            }
        }
    }
}
