/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.azure.storage.blob.models.BlobItem;
import com.azure.storage.blob.models.BlobListDetails;
import com.azure.storage.blob.models.ListBlobsOptions;
import io.github.kthoms.operaton.connector.azureeventhubs.AzureEventHubsConnectorPlugin;
import io.github.kthoms.operaton.connector.azureeventhubs.EmulatorSupport;
import io.github.kthoms.operaton.connector.azureeventhubs.EngineSupport;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * Two consumers of one consumer group and checkpoint container, as two instances of an application run them, against
 * the emulator: the Event Hubs client balances the two partitions between them, every event is handled once, and when
 * one consumer stops the other takes its partition over at the last checkpoint (the at-least-once hand-over of {@link
 * EventHubsProcessConsumer}).
 */
class RebalanceTest {

    static final AzureEventHubsConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private static EventHubsProcessConsumer consumer() {
        // other tests' events are in this hub too: they start an instance without business key, or are skipped
        InboundSubscription subscription = InboundSubscription.builder("rebalance")
                .connection("azure")
                .eventHub(EmulatorSupport.IN2)
                .consumerGroup("rebalance")
                .checkpointContainer("cp-rebalance")
                .startPosition(StartPosition.EARLIEST)
                .startProcess("start-route")
                .businessKey("$.orderId?")
                .variable("payload", "body")
                .onFailure(FailureHandling.SKIP)
                .maxAttempts(1)
                .maxWaitTime(Duration.ofMillis(500))
                .loadBalancingInterval(Duration.ofSeconds(2))
                .ownershipExpiration(Duration.ofSeconds(10))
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

    /** Partition id to owner id, from the ownership blobs of the subscription's checkpoint container. */
    private static Map<String, String> owners() {
        Map<String, String> owners = new TreeMap<>();
        ListBlobsOptions options = new ListBlobsOptions().setDetails(new BlobListDetails().setRetrieveMetadata(true));
        for (BlobItem blob : EmulatorSupport.checkpointContainer("cp-rebalance").listBlobs(options, null)) {
            String name = blob.getName();
            if (name.contains("/ownership/") && blob.getMetadata() != null) {
                String owner = blob.getMetadata().get("ownerid");
                owners.put(name.substring(name.lastIndexOf('/') + 1), owner == null ? "" : owner);
            }
        }
        return owners;
    }

    /**
     * Waits until the two partitions have two different owners and that assignment stayed the same for three
     * load-balancing intervals: the consumer that handed a partition over has noticed it at its next ownership check
     * and finished its round, so no event is handled by both any more.
     */
    private static void awaitSettledOwnership() {
        long[] stableSince = {System.nanoTime()};
        AtomicReference<Map<String, String>> last = new AtomicReference<>(Map.of());
        await().atMost(Duration.ofSeconds(90))
                .pollInterval(Duration.ofSeconds(1))
                .until(() -> {
                    Map<String, String> now = owners();
                    boolean split = now.size() == 2
                            && now.values().stream().noneMatch(String::isEmpty)
                            && now.values().stream().distinct().count() == 2;
                    if (!split || !now.equals(last.get())) {
                        last.set(now);
                        stableSince[0] = System.nanoTime();
                        return false;
                    }
                    return System.nanoTime() - stableSince[0]
                            >= Duration.ofSeconds(6).toNanos();
                });
    }

    private long instances(String businessKey) {
        return engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processDefinitionKey("start-route")
                .processInstanceBusinessKey(businessKey)
                .count();
    }

    private static String send(String token, int n) {
        String key = token + "-" + n;
        // a partition key per event: the events spread over both partitions
        EmulatorSupport.send(EmulatorSupport.IN2, "pk-" + n, "{\"orderId\":\"" + key + "\"}");
        return key;
    }

    @Test
    @Deployment(resources = "bpmn/recording-start.bpmn")
    void twoConsumersShareThePartitionsHandleSettledEventsOnceAndOneTakesOverWhenTheOtherStops() {
        String token = "reb-" + UUID.randomUUID().toString().substring(0, 8);
        EventHubsProcessConsumer first = consumer();
        EventHubsProcessConsumer second = consumer();
        List<String> keys = new ArrayList<>();
        first.start();
        second.start();
        try {
            // keep sending until the balancing gave each consumer a partition and each handled one of our events
            long deadline = System.nanoTime() + Duration.ofSeconds(150).toNanos();
            int n = 0;
            while ((first.handledCount() == 0 || second.handledCount() == 0) && System.nanoTime() < deadline) {
                keys.add(send(token, n++));
                keys.add(send(token, n++));
                await().pollDelay(Duration.ofSeconds(1))
                        .atMost(Duration.ofSeconds(2))
                        .until(() -> true);
            }
            assertThat(first.handledCount())
                    .as("events handled by the first consumer")
                    .isPositive();
            assertThat(second.handledCount())
                    .as("events handled by the second consumer")
                    .isPositive();
            await().atMost(Duration.ofSeconds(90)).until(() -> keys.stream().allMatch(k -> instances(k) >= 1));
            // While the balancing hands a partition from one consumer to the other, both can handle the same event at
            // the same time: the duplicate check of each does not see the other's uncommitted instance (README,
            // "Duplicates": racing instances are not covered). So these events only arrive at least once.

            // A handover starts at most one duplicate per event, never a replay of the partition.
            assertThat(keys).allSatisfy(k -> assertThat(instances(k)).as(k).isBetween(1L, 2L));

            // Settled (each consumer owns one partition, unchanged for three cycles): every event is handled once.
            awaitSettledOwnership();
            List<String> settled = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                settled.add(send(token, 500 + i));
            }
            await().atMost(Duration.ofSeconds(90)).until(() -> settled.stream().allMatch(k -> instances(k) >= 1));
            assertThat(settled).allSatisfy(k -> assertThat(instances(k)).as(k).isEqualTo(1));

            // the first one stops: the second takes over its partition at the last checkpoint
            first.close();
            List<String> later = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                later.add(send(token, 1000 + i));
            }
            await().atMost(Duration.ofSeconds(120)).until(() -> later.stream().allMatch(k -> instances(k) >= 1));
            assertThat(later).allSatisfy(k -> assertThat(instances(k)).as(k).isEqualTo(1));
            // the takeover starts at the last checkpoint: what the first consumer handled is not started again
            assertThat(settled).allSatisfy(k -> assertThat(instances(k)).as(k).isEqualTo(1));
        } finally {
            first.close();
            second.close();
        }
    }
}
