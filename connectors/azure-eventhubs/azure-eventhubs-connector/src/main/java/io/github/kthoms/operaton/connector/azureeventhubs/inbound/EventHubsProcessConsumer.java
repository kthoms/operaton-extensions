/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs.inbound;

import com.azure.messaging.eventhubs.CheckpointStore;
import com.azure.messaging.eventhubs.EventData;
import com.azure.messaging.eventhubs.EventProcessorClient;
import com.azure.messaging.eventhubs.EventProcessorClientBuilder;
import com.azure.messaging.eventhubs.checkpointstore.blob.BlobCheckpointStore;
import com.azure.messaging.eventhubs.models.CloseContext;
import com.azure.messaging.eventhubs.models.CloseReason;
import com.azure.messaging.eventhubs.models.ErrorContext;
import com.azure.messaging.eventhubs.models.EventBatchContext;
import com.azure.messaging.eventhubs.models.EventPosition;
import com.azure.messaging.eventhubs.models.PartitionContext;
import com.azure.messaging.eventhubs.models.PartitionOwnership;
import com.azure.storage.blob.BlobContainerAsyncClient;
import io.github.kthoms.operaton.connector.azureeventhubs.AzureConnection;
import io.github.kthoms.operaton.connector.azureeventhubs.AzureEventHubsException;
import io.github.kthoms.operaton.connector.azureeventhubs.internal.Failures;
import io.github.kthoms.operaton.connector.azureeventhubs.internal.Values;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Consumes one event hub and consumer group and hands each event to the engine according to an {@link
 * InboundSubscription}: it starts a process or correlates a message. The partitions of the group are balanced between
 * the consumers of the group (all instances of the application) by the Azure client, which keeps the ownership and the
 * checkpoints in a Blob storage container.
 *
 * <p><b>At-least-once.</b> The events of a partition are handled one after the other, in order. A round of up to {@code
 * maxBatchSize} events is checkpointed only after every event of it was handled, i.e. after the engine command of each
 * returned (the engine committed). A crash between the commit and the checkpoint, or a rebalance that hands the
 * partition to another instance, delivers the events after the last checkpoint again: duplicates. Start routes drop
 * them (see {@link InboundSubscription#deduplicate()}); a correlating route cannot tell them from a new event.
 *
 * <p><b>Failures.</b> A failed event is tried again after a growing backoff, in place: the events behind it wait. With
 * {@link FailureHandling#BLOCK} that goes on until it works or the consumer stops; with {@link FailureHandling#SKIP}
 * the event is logged at ERROR and skipped after {@code maxAttempts} (at once when it does not fit the mapping).
 *
 * <p><b>Lost partitions.</b> The client runs the rounds of a partition on one thread and reports a lost ownership only
 * after the round in progress returned, so a round cannot learn of the loss from the client. Before each retry of a
 * failed event and before the checkpoint, the round reads the ownership of its partition from the checkpoint store
 * (bounded by {@code checkpointTimeout}); when another processor owns it, or this processor's ownership expired, the
 * round stops without a checkpoint ({@link PartitionLostException}): an older position must not overwrite the
 * checkpoint of the new owner. The store writes the checkpoint without a condition on the ownership, so a takeover
 * between that read and the write is not detected (see the README, Known limitations).
 *
 * <p>{@link #start()} fails loudly: the correlation of the engine, the event hub and consumer group and the checkpoint
 * container are checked first. {@link #close()} stops the handling gracefully: events in the engine finish, and no
 * event after them is read; when it gives up after the shutdown timeout (or is interrupted), the rest of the round
 * does not reach the engine and is not checkpointed. Thread-safe.
 */
public final class EventHubsProcessConsumer implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(EventHubsProcessConsumer.class);

    /** The consumer whose handler runs on the current thread, so that {@link #close()} can refuse to wait for itself. */
    private static final ThreadLocal<EventHubsProcessConsumer> HANDLING = new ThreadLocal<>();

    /** Default time {@link #close()} waits for the event in progress. */
    public static final Duration DEFAULT_SHUTDOWN_TIMEOUT = Duration.ofSeconds(30);

    /** How long the client's own stop may take after the handlers returned, in seconds. */
    private static final int CLIENT_STOP_SECONDS = 10;

    /** Thrown out of a handling round that the consumer abandons because it stops; the round is not checkpointed. */
    static final class StoppingException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        StoppingException() {
            super("the consumer is stopping", null, false, false);
        }
    }

    /**
     * Thrown out of a handling round whose partition this instance lost to another owner; the round is not
     * checkpointed.
     */
    static final class PartitionLostException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        PartitionLostException(String message) {
            super(message, null, false, false);
        }
    }

    private final InboundSubscription subscription;
    private final AzureConnection connection;
    private final MessageHandler handler;
    private final Duration shutdownTimeout;

    private final Object lock = new Object();
    /** Handling rounds inside {@link #handleBatch}. */
    private int inFlight;

    private volatile boolean stopping;
    /** Set when close() gave up waiting for a round: that round must not checkpoint any more. */
    private volatile boolean abandoned;
    /** The store that holds the ownership of the partitions, and this processor's owner id; set by {@link #start()}. */
    private volatile CheckpointStore ownershipStore;

    private volatile String ownerId;

    /** For tests: runs at the start of each round and may throw to fail it. */
    @FunctionalInterface
    interface RoundFault {
        void beforeRound(String partitionId, List<EventData> events);
    }

    private volatile RoundFault roundFault;
    /** Released by {@link #close()}: ends every retry backoff at once. */
    private final CountDownLatch stopSignal = new CountDownLatch(1);

    private boolean started;
    private boolean closed;
    private volatile EventProcessorClient processor;
    private volatile Throwable lastError;
    private final AtomicLong handled = new AtomicLong();
    private final AtomicLong skipped = new AtomicLong();
    private final AtomicLong errors = new AtomicLong();
    private final AtomicLong failedRounds = new AtomicLong();
    private final AtomicLong lostRounds = new AtomicLong();

    private EventHubsProcessConsumer(
            InboundSubscription subscription,
            AzureConnection connection,
            MessageHandler handler,
            Duration shutdownTimeout) {
        this.subscription = subscription;
        this.connection = connection;
        this.handler = handler;
        this.shutdownTimeout = shutdownTimeout;
    }

    /**
     * Creates a consumer (it does not read before {@link #start()}) with the default shutdown timeout.
     *
     * @param subscription the route
     * @param connection the connection the event hub is read through
     * @param runtimeService the engine's runtime service
     * @param historyService the engine's history service (deduplication of start routes)
     * @param stringVariableLimit the longest text stored as a string variable
     * @param engineConfiguration the engine's configuration (whether a JSON object value can be stored)
     */
    public static EventHubsProcessConsumer create(
            InboundSubscription subscription,
            AzureConnection connection,
            RuntimeService runtimeService,
            HistoryService historyService,
            int stringVariableLimit,
            ProcessEngineConfigurationImpl engineConfiguration) {
        return create(
                subscription,
                connection,
                runtimeService,
                historyService,
                stringVariableLimit,
                engineConfiguration,
                DEFAULT_SHUTDOWN_TIMEOUT);
    }

    /**
     * @param shutdownTimeout how long {@link #close()} waits for the event in progress
     * @see #create(InboundSubscription, AzureConnection, RuntimeService, HistoryService, int,
     *     ProcessEngineConfigurationImpl)
     */
    public static EventHubsProcessConsumer create(
            InboundSubscription subscription,
            AzureConnection connection,
            RuntimeService runtimeService,
            HistoryService historyService,
            int stringVariableLimit,
            ProcessEngineConfigurationImpl engineConfiguration,
            Duration shutdownTimeout) {
        Objects.requireNonNull(subscription, "subscription");
        Objects.requireNonNull(connection, "connection");
        Objects.requireNonNull(runtimeService, "runtimeService");
        Objects.requireNonNull(historyService, "historyService");
        Objects.requireNonNull(shutdownTimeout, "shutdownTimeout");
        return create(
                subscription,
                connection,
                new MessageHandler(
                        subscription, runtimeService, historyService, stringVariableLimit, engineConfiguration),
                shutdownTimeout);
    }

    /** For tests: a consumer around a handler, without a connection (it can handle rounds but not {@link #start()}). */
    static EventHubsProcessConsumer create(
            InboundSubscription subscription,
            AzureConnection connection,
            MessageHandler handler,
            Duration shutdownTimeout) {
        return new EventHubsProcessConsumer(subscription, connection, handler, shutdownTimeout);
    }

    public InboundSubscription subscription() {
        return subscription;
    }

    /**
     * Checks the engine, the event hub, the consumer group and the checkpoint container and starts reading.
     *
     * @throws AzureEventHubsException when the event hub, the consumer group or the checkpoint store cannot be used
     * @throws IllegalStateException when the engine cannot correlate as the route needs, or the consumer was closed or
     *     started before
     */
    public void start() {
        synchronized (lock) {
            if (closed) {
                throw new IllegalStateException("The consumer '" + subscription.name() + "' is closed");
            }
            if (started) {
                throw new IllegalStateException("The consumer '" + subscription.name() + "' is already started");
            }
            started = true;
        }
        if (connection == null) {
            throw new IllegalStateException("The consumer '" + subscription.name() + "' has no connection");
        }
        handler.verifyEngine();
        Duration startup = connection.config().getStartupTimeout();
        connection.requireReadable(subscription.eventHub(), subscription.consumerGroup(), startup);
        BlobContainerAsyncClient container = connection.checkpointContainer(subscription.checkpointContainer());
        ensureContainer(container, connection.config().isCreateCheckpointContainer(), startup);
        BlobCheckpointStore store = new BlobCheckpointStore(container);
        EventProcessorClientBuilder builder = connection
                .processorBuilder(subscription.eventHub(), subscription.consumerGroup())
                .checkpointStore(store)
                .processEventBatch(this::onBatch, subscription.maxBatchSize(), subscription.maxWaitTime())
                .processError(this::onError)
                .processPartitionClose(this::onPartitionClose)
                .initialPartitionEventPosition(partition -> subscription.startPosition() == StartPosition.EARLIEST
                        ? EventPosition.earliest()
                        : EventPosition.latest());
        if (subscription.prefetchCount() > 0) {
            builder.prefetchCount(subscription.prefetchCount());
        }
        if (subscription.loadBalancingInterval() != null) {
            builder.loadBalancingUpdateInterval(subscription.loadBalancingInterval());
        }
        if (subscription.ownershipExpiration() != null) {
            builder.partitionOwnershipExpirationInterval(subscription.ownershipExpiration());
        }
        EventProcessorClient client;
        try {
            client = builder.buildEventProcessorClient();
            useOwnership(store, client.getIdentifier());
            processor = client;
            client.start();
        } catch (RuntimeException e) {
            // the cause is chained: the connection string was parsed by AzureConnection#processorBuilder already, so
            // building and starting the client cannot quote it
            throw new AzureEventHubsException(
                    "Cannot start consuming event hub '" + subscription.eventHub() + "' (subscription '"
                            + subscription.name() + "'): " + Failures.reason(e),
                    e);
        }
        LOG.info(
                "Subscription '{}' consumes event hub '{}', consumer group '{}' ({} {})",
                subscription.name(),
                subscription.eventHub(),
                subscription.consumerGroup(),
                subscription.action(),
                subscription.processDefinitionKey() != null
                        ? subscription.processDefinitionKey()
                        : subscription.messageName());
    }

    private void ensureContainer(BlobContainerAsyncClient container, boolean create, Duration timeout) {
        try {
            Boolean exists = container.exists().block(timeout);
            if (Boolean.TRUE.equals(exists)) {
                return;
            }
            if (!create) {
                throw new AzureEventHubsException("The checkpoint container for subscription '" + subscription.name()
                        + "' does not exist and create-checkpoint-container is false");
            }
            container.createIfNotExists().block(timeout);
        } catch (AzureEventHubsException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new AzureEventHubsException(
                    "Cannot use the checkpoint container for subscription '" + subscription.name() + "': "
                            + Failures.reason(e),
                    e);
        }
    }

    /**
     * One event of a round, converted to an {@link InboundMessage} only when it is handled: a conversion that fails (an
     * application property that cannot be written as text) is a failure of that event, under the on-failure policy,
     * and never a failure of the round outside it.
     */
    private record Pending(String eventHub, String partitionId, long sequenceNumber, Supplier<InboundMessage> convert) {

        String coordinates() {
            return eventHub + "/" + partitionId + "/" + sequenceNumber;
        }
    }

    /** The ownership records this consumer checks its partitions against: set by {@link #start()}, and by tests. */
    void useOwnership(CheckpointStore store, String owner) {
        this.ownershipStore = Objects.requireNonNull(store, "store");
        this.ownerId = Objects.requireNonNull(owner, "owner");
    }

    /** For tests: fails rounds the way a failure inside a round does, {@code null} to stop. */
    void roundFault(RoundFault fault) {
        this.roundFault = fault;
    }

    /** This processor's owner id in the ownership records, {@code null} before {@link #start()}. */
    String ownerId() {
        return ownerId;
    }

    /**
     * One round of events of a partition, called by the client on the thread of the partition. A round that fails is
     * counted and logged here and thrown on: the client then closes the partition (it reports that as {@code
     * LOST_PARTITION_OWNERSHIP}, see {@link #onPartitionClose}) without calling {@code processError}; {@link
     * #onPartitionClose} releases the ownership, so the partition is read again from its last checkpoint within one
     * {@code load-balancing-interval} (at the latest after {@code ownership-expiration} plus one interval when the
     * release fails).
     */
    void onBatch(EventBatchContext context) {
        PartitionContext partition = context.getPartitionContext();
        String partitionId = partition.getPartitionId();
        try {
            RoundFault fault = roundFault;
            if (fault != null) {
                fault.beforeRound(partitionId, context.getEvents());
            }
            handleEvents(
                    partitionId,
                    context.getEvents(),
                    () -> requireOwned(partition),
                    () -> checkpoint(context, partitionId));
        } catch (StoppingException e) {
            LOG.debug(
                    "Subscription '{}' abandoned a round of partition {} while stopping",
                    subscription.name(),
                    partitionId);
            throw e;
        } catch (PartitionLostException e) {
            lostRounds.incrementAndGet();
            LOG.warn("{}", e.getMessage());
            throw e;
        } catch (RuntimeException e) {
            failedRounds.incrementAndGet();
            errors.incrementAndGet();
            lastError = e;
            LOG.error(
                    "Subscription '{}' (event hub '{}', consumer group '{}', partition {}): the round failed and is not"
                            + " checkpointed: {}; the partition pauses until it is read again from its last checkpoint"
                            + " (within load-balancing-interval {} once its ownership is released, at the latest after"
                            + " ownership-expiration {} plus that interval)",
                    subscription.name(),
                    subscription.eventHub(),
                    subscription.consumerGroup(),
                    partitionId,
                    Failures.reason(e),
                    loadBalancingInterval(),
                    ownershipExpiration(),
                    e);
            throw e;
        }
    }

    /**
     * Confirms that this processor still owns the partition, reading its ownership record from the checkpoint store
     * within {@link InboundSubscription#checkpointTimeout()}.
     *
     * @throws PartitionLostException when another processor owns it, nobody does, or this processor's ownership
     *     expired
     * @throws AzureEventHubsException when the ownership cannot be read in time
     */
    private void requireOwned(PartitionContext partition) {
        CheckpointStore store = ownershipStore;
        String owner = ownerId;
        if (store == null || owner == null) {
            throw new IllegalStateException(
                    "Subscription '" + subscription.name() + "' has no ownership store: the consumer is not started");
        }
        String partitionId = partition.getPartitionId();
        List<PartitionOwnership> records;
        try {
            records = store.listOwnership(
                            partition.getFullyQualifiedNamespace(),
                            partition.getEventHubName(),
                            partition.getConsumerGroup())
                    .filter(record -> partitionId.equals(record.getPartitionId()))
                    .collectList()
                    .block(subscription.checkpointTimeout());
        } catch (RuntimeException e) {
            throw new AzureEventHubsException(
                    "Subscription '" + subscription.name() + "' cannot read the ownership of partition " + partitionId
                            + " of event hub '" + subscription.eventHub() + "' within checkpoint-timeout "
                            + subscription.checkpointTimeout() + ": " + Failures.reason(e)
                            + "; the round is not checkpointed and is delivered again",
                    e);
        }
        String loss = ownershipLoss(
                records == null || records.isEmpty() ? null : records.get(0),
                owner,
                ownershipExpiration(),
                System.currentTimeMillis());
        if (loss != null) {
            throw new PartitionLostException("Subscription '" + subscription.name() + "' no longer owns partition "
                    + partitionId + " of event hub '" + subscription.eventHub() + "' (" + loss
                    + "): the round stops without a checkpoint, its events are delivered again to the owner");
        }
    }

    private Duration ownershipExpiration() {
        return subscription.ownershipExpiration() != null
                ? subscription.ownershipExpiration()
                : EventProcessorClientBuilder.DEFAULT_OWNERSHIP_EXPIRATION_INTERVAL;
    }

    /**
     * Why an ownership record does not make {@code owner} the owner, or {@code null} when it does. Expired as the
     * client's load balancer judges it: a record not renewed for {@code expiration} may be claimed by anyone.
     */
    static String ownershipLoss(PartitionOwnership record, String owner, Duration expiration, long nowMillis) {
        if (record == null) {
            return "the partition has no ownership record";
        }
        if (!owner.equals(record.getOwnerId())) {
            return record.getOwnerId() == null || record.getOwnerId().isEmpty()
                    ? "its ownership was released"
                    : "another processor owns it";
        }
        Long modified = record.getLastModifiedTime();
        if (modified != null && nowMillis - modified >= expiration.toMillis()) {
            return "this processor's ownership expired";
        }
        return null;
    }

    /**
     * Stores the checkpoint of the round, waiting at most {@link InboundSubscription#checkpointTimeout()}: the SDK's
     * {@code updateCheckpoint()} blocks without a bound, and a Blob storage that does not answer would hold the
     * partition (and {@link #close()}) for ever. A checkpoint that fails or times out fails the round: it is not
     * checkpointed, so its events are delivered again.
     *
     * @throws AzureEventHubsException naming the subscription, the partition and the reason
     */
    private void checkpoint(EventBatchContext context, String partitionId) {
        try {
            context.updateCheckpointAsync().block(subscription.checkpointTimeout());
        } catch (RuntimeException e) {
            throw new AzureEventHubsException(
                    "Subscription '" + subscription.name() + "' cannot store the checkpoint of partition " + partitionId
                            + " of event hub '" + subscription.eventHub() + "' within checkpoint-timeout "
                            + subscription.checkpointTimeout() + ": " + Failures.reason(e)
                            + "; the round is delivered again",
                    e);
        }
    }

    /**
     * The longest a release blocks the close callback, for both of its requests and the one retry together (or {@code
     * checkpoint-timeout} when that is shorter): far below the client's stop timeout, so a close never holds the
     * partition's thread (and with it the removal of its pump) for long.
     */
    static final Duration RELEASE_TIMEOUT = Duration.ofSeconds(5);

    /** When a closed partition is read again, as far as its ownership record decides it. */
    enum Recovery {
        /** The record has no owner (or there is none): the next balancing cycle claims the partition. */
        NEXT_CYCLE,
        /** Another processor owns the partition and reads it; this instance does not wait for it. */
        OTHER_OWNER,
        /** The record is still this processor's: the partition waits until the record expires. */
        AFTER_EXPIRATION
    }

    /**
     * What {@link #releaseOwnership} did: {@code released}, or why the ownership record was left as it was, and when
     * the partition is read again because of that.
     */
    record Release(boolean released, String detail, Recovery recovery) {
        static Release done() {
            return new Release(true, "released", Recovery.NEXT_CYCLE);
        }

        static Release notReleased(String detail, Recovery recovery) {
            return new Release(false, detail, recovery);
        }
    }

    /**
     * The client closed the processing of a partition: after a failed round or an error of the receive link ({@code
     * LOST_PARTITION_OWNERSHIP}), or because the link completed ({@code EVENT_PROCESSOR_SHUTDOWN}, which the client
     * also reports when it stops). In every case the client then drops the partition's reader and no longer renews its
     * ownership (it renews only partitions with a reader), so without help the partition would stay unread until its
     * ownership record expired ({@code ownership-expiration}, default 2 minutes) and the next balancing cycle claimed
     * it. While this consumer is not stopping, this method releases the record when it is still this processor's (see
     * {@link #releaseOwnership}): the client's balancer treats a record without owner as free and claims it in its next
     * cycle, so the partition is read again within one {@code load-balancing-interval} by this or another instance.
     * Every outcome is logged at WARN with what now applies ({@link Recovery}): a free record (released now, released
     * already, or none) is claimed in the next balancing cycle; a record another processor holds is read by it; a
     * record still this processor's (the release failed, timed out or lost twice) waits for its expiry. While the consumer stops ({@link #close()} sets
     * the flag before it stops the client) nothing is released: the client releases the partitions itself.
     */
    void onPartitionClose(CloseContext context) {
        String partitionId = context.getPartitionContext().getPartitionId();
        if (stopping) {
            LOG.debug(
                    "Subscription '{}' closed partition {} ({}) while stopping",
                    subscription.name(),
                    partitionId,
                    context.getCloseReason());
            return;
        }
        Release release = releaseOwnership(context.getPartitionContext());
        if (release.recovery() == Recovery.NEXT_CYCLE) {
            LOG.warn(
                    "Subscription '{}' closed partition {} of event hub '{}' ({}); its ownership is free ({}): it is"
                            + " read again from its last checkpoint after the next balancing cycle (load-balancing-interval"
                            + " {}) by this or another instance",
                    subscription.name(),
                    partitionId,
                    subscription.eventHub(),
                    closeDescription(context.getCloseReason()),
                    release.detail(),
                    loadBalancingInterval());
        } else if (release.recovery() == Recovery.OTHER_OWNER) {
            LOG.warn(
                    "Subscription '{}' closed partition {} of event hub '{}' ({}); {}: that processor reads it",
                    subscription.name(),
                    partitionId,
                    subscription.eventHub(),
                    closeDescription(context.getCloseReason()),
                    release.detail());
        } else {
            LOG.warn(
                    "Subscription '{}' closed partition {} of event hub '{}' ({}); its ownership was not released ({}):"
                            + " it is read again from its last checkpoint after ownership-expiration ({}) and the next"
                            + " balancing cycle",
                    subscription.name(),
                    partitionId,
                    subscription.eventHub(),
                    closeDescription(context.getCloseReason()),
                    release.detail(),
                    ownershipExpiration());
        }
    }

    private static String closeDescription(CloseReason reason) {
        return reason == CloseReason.LOST_PARTITION_OWNERSHIP
                ? "after a failed round, an error of the receive link or a lost ownership"
                : "reason " + reason;
    }

    /**
     * Releases this processor's ownership record of the partition, as the client does for the partitions it owns when
     * it stops: the record is rewritten without an owner, conditionally on the ETag that was read, so a record that
     * another processor claimed meanwhile is left alone. When the write loses because the record changed and the
     * fresh record is still this processor's (the client's balancer renewed it), it is tried once more. Public API only
     * ({@link CheckpointStore}). Blocks at most {@link #RELEASE_TIMEOUT} (or {@code checkpoint-timeout} when shorter) in
     * all. Never throws: whatever prevented the release is in the result.
     */
    Release releaseOwnership(PartitionContext partition) {
        CheckpointStore store = ownershipStore;
        String owner = ownerId;
        String partitionId = partition.getPartitionId();
        if (store == null || owner == null) {
            return Release.notReleased("the consumer is not started", Recovery.AFTER_EXPIRATION);
        }
        Duration budget = subscription.checkpointTimeout().compareTo(RELEASE_TIMEOUT) < 0
                ? subscription.checkpointTimeout()
                : RELEASE_TIMEOUT;
        long deadline = System.nanoTime() + budget.toNanos();
        try {
            for (int attempt = 1; attempt <= 2; attempt++) {
                List<PartitionOwnership> records = store.listOwnership(
                                partition.getFullyQualifiedNamespace(),
                                partition.getEventHubName(),
                                partition.getConsumerGroup())
                        .filter(record -> partitionId.equals(record.getPartitionId()))
                        .collectList()
                        .block(remaining(deadline));
                if (records == null || records.isEmpty()) {
                    return Release.notReleased("the partition has no ownership record", Recovery.NEXT_CYCLE);
                }
                PartitionOwnership current = records.get(0);
                if (!owner.equals(current.getOwnerId())) {
                    return current.getOwnerId() == null || current.getOwnerId().isEmpty()
                            ? Release.notReleased("its ownership is released already", Recovery.NEXT_CYCLE)
                            : Release.notReleased("another processor holds it", Recovery.OTHER_OWNER);
                }
                PartitionOwnership release = new PartitionOwnership()
                        .setFullyQualifiedNamespace(current.getFullyQualifiedNamespace())
                        .setEventHubName(current.getEventHubName())
                        .setConsumerGroup(current.getConsumerGroup())
                        .setPartitionId(partitionId)
                        .setOwnerId("")
                        .setETag(current.getETag());
                List<PartitionOwnership> claimed =
                        store.claimOwnership(List.of(release)).collectList().block(remaining(deadline));
                if (claimed != null && !claimed.isEmpty()) {
                    return Release.done();
                }
            }
            return Release.notReleased("the record changed during the release, twice", Recovery.AFTER_EXPIRATION);
        } catch (RuntimeException e) {
            return Release.notReleased("the release failed: " + Failures.reason(e), Recovery.AFTER_EXPIRATION);
        }
    }

    /** The time left until {@code deadline}, at least a millisecond (a block with zero or less would not wait). */
    private static Duration remaining(long deadline) {
        long left = deadline - System.nanoTime();
        return Duration.ofNanos(Math.max(left, TimeUnit.MILLISECONDS.toNanos(1)));
    }

    private Duration loadBalancingInterval() {
        return subscription.loadBalancingInterval() != null
                ? subscription.loadBalancingInterval()
                : EventProcessorClientBuilder.DEFAULT_LOAD_BALANCING_UPDATE_INTERVAL;
    }

    /**
     * Handles the events of one round of a partition as the client delivers them; see {@link #handleBatch}.
     *
     * @param requireOwned throws {@link PartitionLostException} when this processor no longer owns the partition
     * @param checkpoint stores the checkpoint at the last event of the round
     */
    void handleEvents(String partitionId, List<EventData> events, Runnable requireOwned, Runnable checkpoint) {
        if (events.isEmpty()) {
            return;
        }
        List<Pending> round = new ArrayList<>(events.size());
        for (EventData event : events) {
            long sequenceNumber = sequenceNumber(partitionId, event);
            round.add(new Pending(
                    subscription.eventHub(), partitionId, sequenceNumber, () -> toMessage(partitionId, event)));
        }
        handleRound(round, requireOwned, checkpoint);
    }

    /**
     * For tests: {@link #handleEvents(String, List, Runnable, Runnable)} of a partition this processor keeps owning.
     */
    void handleEvents(String partitionId, List<EventData> events, Runnable checkpoint) {
        handleEvents(partitionId, events, () -> {}, checkpoint);
    }

    /** For tests: {@link #handleBatch(List, Runnable, Runnable)} of a partition this processor keeps owning. */
    void handleBatch(List<InboundMessage> messages, Runnable checkpoint) {
        handleBatch(messages, () -> {}, checkpoint);
    }

    /**
     * Handles the events one after the other and checkpoints after the last one; abandons the round (without
     * checkpoint) when the consumer stops, or when the partition is lost before a retry or before the checkpoint.
     *
     * @param requireOwned throws {@link PartitionLostException} when this processor no longer owns the partition
     * @param checkpoint stores the checkpoint at the last event of the round
     */
    void handleBatch(List<InboundMessage> messages, Runnable requireOwned, Runnable checkpoint) {
        List<Pending> round = new ArrayList<>(messages.size());
        for (InboundMessage message : messages) {
            round.add(new Pending(message.eventHub(), message.partitionId(), message.sequenceNumber(), () -> message));
        }
        handleRound(round, requireOwned, checkpoint);
    }

    /**
     * The sequence number of a received event. The service sets it on every event it delivers; an event without one
     * cannot be identified (deduplication, logs) and fails the round loudly instead of being handled under a made-up
     * number.
     *
     * @throws IllegalStateException naming the partition and the subscription
     */
    private long sequenceNumber(String partitionId, EventData event) {
        Long sequenceNumber = event.getSequenceNumber();
        if (sequenceNumber == null) {
            throw new IllegalStateException("event without sequence number in partition " + partitionId
                    + " of subscription '" + subscription.name() + "'");
        }
        return sequenceNumber;
    }

    private void handleRound(List<Pending> round, Runnable requireOwned, Runnable checkpoint) {
        synchronized (lock) {
            if (stopping) {
                throw new StoppingException();
            }
            inFlight++;
        }
        HANDLING.set(this);
        try {
            for (Pending event : round) {
                if (abandoned) {
                    // close() stopped waiting: whatever this round hands to the engine now can never be checkpointed,
                    // so every further event would be a certain duplicate
                    throw new StoppingException();
                }
                handleWithRetry(event, requireOwned);
            }
            if (abandoned) {
                // close() stopped waiting: another owner may have checkpointed further, an older position must not
                // overwrite it; the round is delivered again (duplicates are dropped by the start routes)
                LOG.warn(
                        "Subscription '{}': a round finished after the shutdown timeout; its checkpoint is skipped",
                        subscription.name());
            } else {
                // a newer owner may have checkpointed further: this read narrows, but cannot close, the window in which
                // an older position overwrites it (the store writes the checkpoint without an ownership condition)
                requireOwned.run();
                checkpoint.run();
            }
        } finally {
            HANDLING.remove();
            synchronized (lock) {
                inFlight--;
                lock.notifyAll();
            }
        }
    }

    /** Converts the event; a failure makes it poison (a conversion fails the same way every time). */
    private static InboundMessage convert(Pending event) {
        try {
            return event.convert().get();
        } catch (MappingException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new MappingException(
                    "event %s: cannot be converted (%s)".formatted(event.coordinates(), Failures.reason(e)), e);
        }
    }

    private void handleWithRetry(Pending event, Runnable requireOwned) {
        int attempt = 0;
        Duration backoff = subscription.retryBackoff();
        while (true) {
            attempt++;
            RuntimeException failure;
            boolean poison;
            try {
                InboundMessage message = convert(event);
                if (message.bodyBytes() > subscription.maxBodyBytes()) {
                    throw new MappingException("event %s: the body is larger than max-body-bytes (%d)"
                            .formatted(message.coordinates(), subscription.maxBodyBytes()));
                }
                handler.handle(message);
                handled.incrementAndGet();
                return;
            } catch (MappingException e) {
                failure = e;
                poison = true;
            } catch (RuntimeException e) {
                failure = e;
                poison = false;
            }
            errors.incrementAndGet();
            lastError = failure;
            if (subscription.onFailure() == FailureHandling.SKIP && (poison || attempt >= subscription.maxAttempts())) {
                LOG.error(
                        "Subscription '{}' SKIPS event {} (event hub '{}', consumer group '{}', partition {}): {} after"
                                + " {} attempt(s); the event is lost",
                        subscription.name(),
                        event.sequenceNumber(),
                        event.eventHub(),
                        subscription.consumerGroup(),
                        event.partitionId(),
                        poison ? "it does not fit the mapping" : "the engine keeps failing",
                        attempt,
                        failure);
                skipped.incrementAndGet();
                return;
            }
            LOG.error(
                    "Subscription '{}' cannot handle event {} (attempt {}, {}): trying again in {}; the events behind"
                            + " it in partition {} wait ({})",
                    subscription.name(),
                    event.coordinates(),
                    attempt,
                    poison
                            ? "it does not fit the mapping, so trying again cannot help: it needs an operator (fix"
                                    + " the mapping or the event's producer, or switch to on-failure SKIP)"
                            : "the engine call failed",
                    backoff,
                    event.partitionId(),
                    subscription.onFailure() == FailureHandling.BLOCK
                            ? "on-failure BLOCK: no event is lost, the partition stalls until this one works"
                            : "on-failure SKIP after " + subscription.maxAttempts() + " attempts",
                    failure);
            if (!pause(backoff)) {
                throw new StoppingException();
            }
            // the partition may have gone to another owner during the backoff: its events are its now
            requireOwned.run();
            backoff = nextBackoff(backoff, subscription.maxRetryBackoff());
        }
    }

    /**
     * The wait after {@code backoff}: its double, at most {@code max}. {@code backoff <= max <=
     * InboundSubscription.MAX_RETRY_BACKOFF} (1 h, checked when the subscription is built), so the double is at most
     * 2 h, far from an overflow of {@link Duration} or of {@link Duration#toMillis()}.
     */
    static Duration nextBackoff(Duration backoff, Duration max) {
        Duration doubled = backoff.multipliedBy(2);
        return doubled.compareTo(max) > 0 ? max : doubled;
    }

    /** Waits for the backoff; {@code false} when the consumer stopped meanwhile. */
    private boolean pause(Duration backoff) {
        try {
            return !stopSignal.await(backoff.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private InboundMessage toMessage(String partitionId, EventData event) {
        Map<String, String> properties = new LinkedHashMap<>();
        event.getProperties().forEach((name, value) -> {
            String text = value == null ? null : Values.toText(value);
            if (text != null) {
                properties.put(name, text);
            }
        });
        int bodyBytes = event.getBody().length;
        // an event over the limit is refused as poison without decoding it
        String body = bodyBytes > subscription.maxBodyBytes() ? "" : decodeBody(event.getBody(), partitionId);
        return new InboundMessage(
                subscription.eventHub(),
                subscription.consumerGroup(),
                partitionId,
                sequenceNumber(partitionId, event),
                event.getOffsetString(),
                body,
                bodyBytes,
                properties,
                event.getMessageId(),
                event.getContentType(),
                event.getCorrelationId(),
                event.getPartitionKey(),
                event.getEnqueuedTime());
    }

    /**
     * Decodes the body as UTF-8, strictly: {@code EventData#getBodyAsString()} replaces bytes that are not UTF-8 with
     * U+FFFD, which would hand altered text to the process without a trace. A body that is not UTF-8 text (a binary
     * body) is poison instead, so {@code on-failure} applies and the ERROR log says why.
     *
     * @throws MappingException naming the partition and the byte offset, never the content
     */
    static String decodeBody(byte[] body, String partitionId) {
        CharsetDecoder decoder = StandardCharsets.UTF_8
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        ByteBuffer bytes = ByteBuffer.wrap(body);
        try {
            return decoder.decode(bytes).toString();
        } catch (CharacterCodingException e) {
            throw new MappingException(
                    "an event of partition %s: the body (%d bytes) is not UTF-8 text (invalid at byte %d); the connector reads text bodies only, send binary data as Base64 text"
                            .formatted(partitionId, body.length, bytes.position()),
                    e);
        }
    }

    private void onError(ErrorContext context) {
        // the client reports here the errors of receiving and load balancing, never an exception of a round: those
        // are counted and logged by onBatch
        Throwable failure = context.getThrowable();
        if (stopping && rejectedByStoppingClient(failure)) {
            // the client shut its own scheduler down while it stops and reports the round it could not hand over any
            // more: expected on every stop, so not an error of the consumer; the round was not checkpointed
            LOG.warn(
                    "Subscription '{}' (partition {}): the Event Hubs client rejected a round while stopping ({}); its"
                            + " events were not checkpointed and are delivered again after the restart",
                    subscription.name(),
                    context.getPartitionContext() == null
                            ? "-"
                            : context.getPartitionContext().getPartitionId(),
                    Failures.reason(failure));
            return;
        }
        errors.incrementAndGet();
        lastError = failure;
        LOG.error(
                "Subscription '{}' (event hub '{}', consumer group '{}', partition {}) reports: {}",
                subscription.name(),
                subscription.eventHub(),
                subscription.consumerGroup(),
                context.getPartitionContext() == null
                        ? "-"
                        : context.getPartitionContext().getPartitionId(),
                Failures.reason(failure),
                failure);
    }

    private static boolean rejectedByStoppingClient(Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof java.util.concurrent.RejectedExecutionException) {
                return true;
            }
            if (current.getCause() == current) {
                return false;
            }
        }
        return false;
    }

    /** Whether the client is running. */
    public boolean isRunning() {
        EventProcessorClient client = processor;
        return client != null && client.isRunning() && !stopping;
    }

    /** The last failure of an event or of the client, {@code null} when there was none. For status and tests. */
    public Throwable lastError() {
        return lastError;
    }

    /** The events handed to the engine successfully by this consumer. */
    public long handledCount() {
        return handled.get();
    }

    /** The events skipped with {@link FailureHandling#SKIP}. */
    public long skippedCount() {
        return skipped.get();
    }

    /** The failed attempts, the failed rounds (a checkpoint or ownership read that failed) and the client's errors. */
    public long errorCount() {
        return errors.get();
    }

    /** The rounds that failed outside an event (checkpoint, ownership read, sequence number). For tests. */
    long failedRoundCount() {
        return failedRounds.get();
    }

    /** The rounds stopped because this processor no longer owned their partition. For tests. */
    long lostRoundCount() {
        return lostRounds.get();
    }

    /**
     * Stops reading, lets the event in progress finish (up to the shutdown timeout) and releases the partitions, so that
     * another instance takes over at the last checkpoint. Idempotent. Called from a handler of this consumer it does not
     * wait for the handler.
     */
    @Override
    public void close() {
        synchronized (lock) {
            if (closed) {
                return;
            }
            closed = true;
            stopping = true;
        }
        stopSignal.countDown();
        boolean selfCall = HANDLING.get() == this;
        long deadline = System.nanoTime() + shutdownTimeout.toNanos();
        synchronized (lock) {
            while (inFlight > (selfCall ? 1 : 0)) {
                long left = deadline - System.nanoTime();
                if (left <= 0) {
                    abandoned = true;
                    LOG.warn(
                            "Subscription '{}': the event in progress did not finish within {}; stopping anyway (it"
                                    + " is delivered again after the restart)",
                            subscription.name(),
                            shutdownTimeout);
                    break;
                }
                try {
                    TimeUnit.NANOSECONDS.timedWait(lock, left);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    // close() stops waiting without the round: as after the timeout, the round must not checkpoint
                    abandoned = true;
                    LOG.warn(
                            "Subscription '{}': interrupted while waiting for the event in progress; stopping anyway"
                                    + " (it is delivered again after the restart)",
                            subscription.name());
                    break;
                }
            }
        }
        EventProcessorClient client = processor;
        if (client == null) {
            return;
        }
        Thread stopper = new Thread(
                () -> {
                    try {
                        client.stop();
                    } catch (RuntimeException e) {
                        LOG.warn(
                                "Subscription '{}': cannot stop the Event Hubs client cleanly: {}",
                                subscription.name(),
                                Failures.reason(e),
                                e);
                    }
                },
                "operaton-eventhubs-stop-" + subscription.name());
        stopper.setDaemon(true);
        stopper.start();
        try {
            stopper.join(TimeUnit.SECONDS.toMillis(CLIENT_STOP_SECONDS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        if (stopper.isAlive()) {
            LOG.warn(
                    "Subscription '{}': the Event Hubs client did not stop within {} seconds; it goes on stopping in"
                            + " the background",
                    subscription.name(),
                    CLIENT_STOP_SECONDS);
        }
    }
}
