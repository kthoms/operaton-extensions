/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.azure.messaging.eventhubs.CheckpointStore;
import com.azure.messaging.eventhubs.checkpointstore.blob.BlobCheckpointStore;
import com.azure.messaging.eventhubs.models.Checkpoint;
import com.azure.messaging.eventhubs.models.CloseContext;
import com.azure.messaging.eventhubs.models.CloseReason;
import com.azure.messaging.eventhubs.models.PartitionContext;
import com.azure.messaging.eventhubs.models.PartitionOwnership;
import com.azure.storage.blob.BlobContainerClientBuilder;
import io.github.kthoms.operaton.connector.azureeventhubs.AzureEventHubsConnectorPlugin;
import io.github.kthoms.operaton.connector.azureeventhubs.EmulatorSupport;
import io.github.kthoms.operaton.connector.azureeventhubs.EngineSupport;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * A partition whose round failed (or whose receive link the service ended) is closed by the Event Hubs client, which
 * then no longer renews its ownership (it renews only partitions with a running reader, {@code
 * PartitionBasedLoadBalancer#renewOwnership} of 5.22.1), so it stayed unread until the ownership expired: 2 minutes by
 * default. The consumer releases the ownership record when the partition closes, and the balancer claims a released
 * partition in its next cycle. Against the emulator and Azurite (a real {@link BlobCheckpointStore}; wrappers only
 * inject the failures a store has): rounds that fail twice on one partition while the other one keeps flowing, the
 * failed event handled once the fault is over, long before {@code ownership-expiration}, with the checkpoint never
 * past it; and every outcome of a release.
 */
class PartitionRecoveryTest {

    static final AzureEventHubsConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    /**
     * Long on purpose: a partition that waits for the expiration is not read again within the 30 seconds the test
     * waits for each recovery, so the test fails without the release.
     */
    private static final Duration EXPIRATION = Duration.ofSeconds(60);

    private static final Duration INTERVAL = Duration.ofSeconds(2);

    private static final String NS = "ns.test";

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private static String container(String prefix) {
        return prefix + UUID.randomUUID().toString().substring(0, 8);
    }

    private static EventHubsProcessConsumer consumer(String name, String container, Duration checkpointTimeout) {
        InboundSubscription subscription = InboundSubscription.builder(name)
                .connection("azure")
                .eventHub(EmulatorSupport.OUT)
                .consumerGroup("recovery")
                .checkpointContainer(container)
                .startPosition(StartPosition.EARLIEST)
                .startProcess("start-route")
                .businessKey("$.orderId?")
                .variable("payload", "body")
                .onFailure(FailureHandling.SKIP)
                .maxAttempts(1)
                .maxBatchSize(100)
                .maxWaitTime(Duration.ofMillis(500))
                .loadBalancingInterval(INTERVAL)
                .ownershipExpiration(EXPIRATION)
                .checkpointTimeout(checkpointTimeout)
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

    private static long instances(String businessKey) {
        return engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processDefinitionKey("start-route")
                .processInstanceBusinessKey(businessKey)
                .count();
    }

    private static long checkpoint(String container, String partitionId) {
        String value = EmulatorSupport.blobMetadata(container, "checkpoint", "sequencenumber")
                .get(partitionId);
        return value == null ? -1 : Long.parseLong(value);
    }

    private static BlobCheckpointStore blobStore(String container) {
        EmulatorSupport.checkpointContainer(container).createIfNotExists();
        return new BlobCheckpointStore(new BlobContainerClientBuilder()
                .connectionString(EmulatorSupport.storageConnectionString())
                .containerName(container)
                .buildAsyncClient());
    }

    /** A real store whose ownership list can be changed, and that records the releases that were written. */
    private static final class HookedStore implements CheckpointStore {
        final CheckpointStore delegate;
        final List<String> released = new CopyOnWriteArrayList<>();
        volatile UnaryOperator<Flux<PartitionOwnership>> onList = UnaryOperator.identity();

        HookedStore(CheckpointStore delegate) {
            this.delegate = delegate;
        }

        @Override
        public Flux<PartitionOwnership> listOwnership(String ns, String hub, String group) {
            return onList.apply(delegate.listOwnership(ns, hub, group));
        }

        @Override
        public Flux<PartitionOwnership> claimOwnership(List<PartitionOwnership> requested) {
            return delegate.claimOwnership(requested).doOnNext(claimed -> {
                if (claimed.getOwnerId() == null || claimed.getOwnerId().isEmpty()) {
                    released.add(claimed.getPartitionId());
                }
            });
        }

        @Override
        public Flux<Checkpoint> listCheckpoints(String ns, String hub, String group) {
            return delegate.listCheckpoints(ns, hub, group);
        }

        @Override
        public Mono<Void> updateCheckpoint(Checkpoint checkpoint) {
            return delegate.updateCheckpoint(checkpoint);
        }

        /** Once, after the listing was read: another processor writes the record, so the listed ETag is stale. */
        void changeRecordOnceAfterListing(String owner) {
            AtomicBoolean done = new AtomicBoolean();
            onList = flux -> flux.collectList().flatMapMany(list -> {
                if (list.isEmpty() || !done.compareAndSet(false, true)) {
                    return Flux.fromIterable(list);
                }
                PartitionOwnership listed = list.get(0);
                PartitionOwnership competing = new PartitionOwnership()
                        .setFullyQualifiedNamespace(listed.getFullyQualifiedNamespace())
                        .setEventHubName(listed.getEventHubName())
                        .setConsumerGroup(listed.getConsumerGroup())
                        .setPartitionId(listed.getPartitionId())
                        .setOwnerId(owner)
                        .setETag(listed.getETag());
                return delegate.claimOwnership(List.of(competing))
                        .then(Mono.just(list))
                        .flatMapMany(Flux::fromIterable);
            });
        }
    }

    private static void seed(CheckpointStore store, String partition, String owner) {
        PartitionOwnership claim = new PartitionOwnership()
                .setFullyQualifiedNamespace(NS)
                .setEventHubName("hub")
                .setConsumerGroup("g")
                .setPartitionId(partition)
                .setOwnerId(owner);
        assertThat(store.claimOwnership(List.of(claim)).collectList().block(Duration.ofSeconds(30)))
                .hasSize(1);
    }

    private static PartitionOwnership record(CheckpointStore store, String partition) {
        return store.listOwnership(NS, "hub", "g")
                .filter(r -> partition.equals(r.getPartitionId()))
                .blockFirst(Duration.ofSeconds(30));
    }

    private static PartitionContext context(String partition) {
        return new PartitionContext(NS, "hub", "g", partition);
    }

    /** An unstarted consumer that owns {@code store} as processor "me". */
    private static EventHubsProcessConsumer consumerOn(CheckpointStore store, Duration checkpointTimeout) {
        EventHubsProcessConsumer consumer = consumer("release", container("cp-unused-"), checkpointTimeout);
        consumer.useOwnership(store, "me");
        return consumer;
    }

    private static ListAppender<ILoggingEvent> capture() {
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        ((Logger) org.slf4j.LoggerFactory.getLogger(EventHubsProcessConsumer.class)).addAppender(appender);
        return appender;
    }

    private static void release(ListAppender<ILoggingEvent> appender) {
        ((Logger) org.slf4j.LoggerFactory.getLogger(EventHubsProcessConsumer.class)).detachAppender(appender);
    }

    @Test
    @Deployment(resources = "bpmn/recording-start.bpmn")
    void aPartitionWhoseRoundsFailedIsReadAgainWithinTheBalancingIntervalNotAfterTheOwnershipExpiration() {
        String token = "rec-" + UUID.randomUUID().toString().substring(0, 8);
        String container = container("cp-recovery-");
        EventHubsProcessConsumer consumer = consumer("recovery", container, Duration.ofSeconds(10));
        try {
            consumer.start();
            HookedStore store = new HookedStore(blobStore(container));
            consumer.useOwnership(store, consumer.ownerId());
            EmulatorSupport.sendToPartition(EmulatorSupport.OUT, "0", "{\"orderId\":\"" + token + "-a0\"}");
            EmulatorSupport.sendToPartition(EmulatorSupport.OUT, "1", "{\"orderId\":\"" + token + "-a1\"}");
            long drained = EmulatorSupport.lastSequenceNumber(EmulatorSupport.OUT, "1");
            await().atMost(Duration.ofSeconds(120))
                    .until(() -> instances(token + "-a0") == 1 && instances(token + "-a1") == 1);
            // the foreign events of the hub were replayed and checkpointed too: nothing of partition 1 is left
            await().atMost(Duration.ofSeconds(60)).until(() -> checkpoint(container, "1") >= drained);

            // rounds of partition 1 that carry b1 fail before the engine is called, until the test lets them through
            AtomicBoolean held = new AtomicBoolean(true);
            AtomicInteger failures = new AtomicInteger();
            consumer.roundFault((partitionId, events) -> {
                boolean carries =
                        events.stream().anyMatch(e -> e.getBodyAsString().contains(token + "-b1"));
                if ("1".equals(partitionId) && carries && held.get()) {
                    throw new IllegalStateException("injected failure " + failures.incrementAndGet());
                }
            });
            EmulatorSupport.sendToPartition(EmulatorSupport.OUT, "1", "{\"orderId\":\"" + token + "-b1\"}");
            long last = EmulatorSupport.lastSequenceNumber(EmulatorSupport.OUT, "1");
            await().atMost(Duration.ofSeconds(60)).until(() -> failures.get() >= 1);
            long before = checkpoint(container, "1");
            assertThat(before).as("checkpoint after the drain").isGreaterThanOrEqualTo(drained);

            // the close released the record (written by the consumer, observed on its store)
            await().atMost(Duration.ofSeconds(10)).until(() -> store.released.contains("1"));

            // partition 0 keeps flowing while partition 1 is down
            EmulatorSupport.sendToPartition(EmulatorSupport.OUT, "0", "{\"orderId\":\"" + token + "-b0\"}");
            await().atMost(Duration.ofSeconds(20)).until(() -> instances(token + "-b0") == 1);

            // the partition is read again, long before the expiration, and fails again: a second release
            await().atMost(Duration.ofSeconds(30)).until(() -> failures.get() >= 2);
            await().atMost(Duration.ofSeconds(10)).until(() -> store.released.size() >= 2);
            // held fault: b1 never reached the engine and the checkpoint did not move past it
            assertThat(instances(token + "-b1")).isZero();
            assertThat(checkpoint(container, "1")).isLessThan(last);

            // the fault is over: b1 is handled once and checkpointed
            held.set(false);
            await().atMost(Duration.ofSeconds(30)).until(() -> instances(token + "-b1") == 1);
            await().atMost(Duration.ofSeconds(30)).until(() -> checkpoint(container, "1") >= last);
            assertThat(instances(token + "-b1")).isEqualTo(1);
            assertThat(instances(token + "-a1")).isEqualTo(1);
            assertThat(consumer.failedRoundCount()).isGreaterThanOrEqualTo(2);
        } finally {
            consumer.close();
        }
    }

    @Test
    void theOwnershipOfAPartitionIsReleasedOnlyWhenItIsStillThisProcessors() {
        CheckpointStore store = blobStore(container("cp-release-"));
        seed(store, "0", "me");
        seed(store, "1", "someone-else");
        EventHubsProcessConsumer consumer = consumerOn(store, Duration.ofSeconds(10));
        String etagBefore = record(store, "0").getETag();

        assertThat(consumer.releaseOwnership(context("0")).released())
                .as("own record")
                .isTrue();
        PartitionOwnership released = record(store, "0");
        assertThat(released).as("the record is still there").isNotNull();
        assertThat(released.getOwnerId()).as("empty owner").isNullOrEmpty();
        assertThat(released.getETag()).as("it was written").isNotEqualTo(etagBefore);

        EventHubsProcessConsumer.Release foreign = consumer.releaseOwnership(context("1"));
        assertThat(foreign.released()).isFalse();
        assertThat(foreign.recovery()).isEqualTo(EventHubsProcessConsumer.Recovery.OTHER_OWNER);
        assertThat(foreign.detail()).contains("another processor holds it");
        assertThat(record(store, "1").getOwnerId()).isEqualTo("someone-else");

        EventHubsProcessConsumer.Release none = consumer.releaseOwnership(context("7"));
        assertThat(none.released()).isFalse();
        assertThat(none.recovery()).isEqualTo(EventHubsProcessConsumer.Recovery.NEXT_CYCLE);
        assertThat(none.detail()).contains("no ownership record");

        EventHubsProcessConsumer unstarted = consumer("unstarted", container("cp-unused-"), Duration.ofSeconds(10));
        assertThat(unstarted.releaseOwnership(context("0")).detail()).contains("not started");
    }

    @Test
    void aRecordThatAnotherProcessorClaimedAfterTheListingIsNotOverwritten() {
        HookedStore store = new HookedStore(blobStore(container("cp-etag-")));
        seed(store, "0", "me");
        store.changeRecordOnceAfterListing("someone-else");
        EventHubsProcessConsumer consumer = consumerOn(store, Duration.ofSeconds(10));

        EventHubsProcessConsumer.Release result = consumer.releaseOwnership(context("0"));

        assertThat(result.released()).isFalse();
        assertThat(result.recovery()).isEqualTo(EventHubsProcessConsumer.Recovery.OTHER_OWNER);
        assertThat(result.detail()).contains("another processor holds it");
        assertThat(record(store, "0").getOwnerId())
                .as("the other processor's claim stands")
                .isEqualTo("someone-else");
        assertThat(store.released).isEmpty();
    }

    @Test
    void aRecordThatChangedButIsStillThisProcessorsIsReleasedOnTheSecondTry() {
        HookedStore store = new HookedStore(blobStore(container("cp-retry-")));
        seed(store, "0", "me");
        // the client's balancer renewed the record between the listing and the claim
        store.changeRecordOnceAfterListing("me");
        EventHubsProcessConsumer consumer = consumerOn(store, Duration.ofSeconds(10));

        assertThat(consumer.releaseOwnership(context("0")).released()).isTrue();
        assertThat(record(store, "0").getOwnerId()).isNullOrEmpty();
        assertThat(store.released).containsExactly("0");
    }

    @Test
    void aReleaseThatFailsOrTimesOutIsLoggedWithItsBoundAndDoesNotThrow() {
        HookedStore store = new HookedStore(blobStore(container("cp-failing-")));
        seed(store, "0", "me");
        // checkpoint-timeout 1 s is shorter than the release's own bound: the release gives up after it
        EventHubsProcessConsumer consumer = consumerOn(store, Duration.ofSeconds(1));
        ListAppender<ILoggingEvent> log = capture();
        try {
            store.onList = flux -> Flux.error(new IllegalStateException("boom"));
            consumer.onPartitionClose(new CloseContext(context("0"), CloseReason.LOST_PARTITION_OWNERSHIP));

            store.onList = flux -> Flux.never();
            long start = System.nanoTime();
            consumer.onPartitionClose(new CloseContext(context("0"), CloseReason.LOST_PARTITION_OWNERSHIP));
            assertThat(Duration.ofNanos(System.nanoTime() - start))
                    .as(
                            "bounded by checkpoint-timeout, not by the release bound of %s",
                            EventHubsProcessConsumer.RELEASE_TIMEOUT)
                    .isLessThan(Duration.ofSeconds(4));

            List<ILoggingEvent> warnings =
                    log.list.stream().filter(e -> e.getLevel() == Level.WARN).toList();
            assertThat(warnings).hasSize(2);
            assertThat(warnings)
                    .allSatisfy(e -> assertThat(e.getFormattedMessage())
                            .contains("its ownership was not released")
                            .contains("the release failed")
                            .contains("after ownership-expiration (" + EXPIRATION + ")"));
            assertThat(warnings.get(0).getFormattedMessage()).contains("IllegalStateException");
            assertThat(record(store.delegate, "0").getOwnerId()).as("untouched").isEqualTo("me");
        } finally {
            release(log);
        }
    }

    @Test
    void everyCloseReasonReleasesWhileRunningAndNothingIsReleasedWhileStopping() {
        CheckpointStore store = blobStore(container("cp-reasons-"));
        for (String partition : List.of("0", "1", "2")) {
            seed(store, partition, "me");
        }
        EventHubsProcessConsumer consumer = consumerOn(store, Duration.ofSeconds(10));
        ListAppender<ILoggingEvent> log = capture();
        try {
            // the link completed: the client reports EVENT_PROCESSOR_SHUTDOWN, and drops the reader all the same
            consumer.onPartitionClose(new CloseContext(context("0"), CloseReason.EVENT_PROCESSOR_SHUTDOWN));
            consumer.onPartitionClose(new CloseContext(context("1"), CloseReason.LOST_PARTITION_OWNERSHIP));
            assertThat(record(store, "0").getOwnerId()).isNullOrEmpty();
            assertThat(record(store, "1").getOwnerId()).isNullOrEmpty();
            assertThat(log.list.stream()
                            .filter(e -> e.getLevel() == Level.WARN)
                            .map(ILoggingEvent::getFormattedMessage))
                    .hasSize(2)
                    .allSatisfy(m -> assertThat(m)
                            .contains("its ownership is free (released)")
                            .contains("after the next balancing cycle (load-balancing-interval " + INTERVAL + ")"));

            // close() sets the flag before it stops the client; the client releases the partitions itself then
            consumer.close();
            consumer.onPartitionClose(new CloseContext(context("2"), CloseReason.EVENT_PROCESSOR_SHUTDOWN));
            consumer.onPartitionClose(new CloseContext(context("2"), CloseReason.LOST_PARTITION_OWNERSHIP));
            assertThat(record(store, "2").getOwnerId()).isEqualTo("me");
        } finally {
            release(log);
        }
    }
}
