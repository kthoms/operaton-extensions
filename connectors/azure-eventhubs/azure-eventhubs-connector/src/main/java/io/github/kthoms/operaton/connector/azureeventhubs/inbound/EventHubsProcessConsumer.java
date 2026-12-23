/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs.inbound;

import com.azure.messaging.eventhubs.EventData;
import com.azure.messaging.eventhubs.EventProcessorClient;
import com.azure.messaging.eventhubs.EventProcessorClientBuilder;
import com.azure.messaging.eventhubs.checkpointstore.blob.BlobCheckpointStore;
import com.azure.messaging.eventhubs.models.ErrorContext;
import com.azure.messaging.eventhubs.models.EventBatchContext;
import com.azure.messaging.eventhubs.models.EventPosition;
import com.azure.storage.blob.BlobContainerAsyncClient;
import io.github.kthoms.operaton.connector.azureeventhubs.AzureConnection;
import io.github.kthoms.operaton.connector.azureeventhubs.AzureEventHubsException;
import io.github.kthoms.operaton.connector.azureeventhubs.internal.Failures;
import io.github.kthoms.operaton.connector.azureeventhubs.internal.Values;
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
 * <p>{@link #start()} fails loudly: the correlation of the engine, the event hub and consumer group and the checkpoint
 * container are checked first. {@link #close()} stops the handling gracefully: events in the engine finish, and no
 * event after them is read. Thread-safe.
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
    /** Released by {@link #close()}: ends every retry backoff at once. */
    private final CountDownLatch stopSignal = new CountDownLatch(1);

    private boolean started;
    private boolean closed;
    private volatile EventProcessorClient processor;
    private volatile Throwable lastError;
    private final AtomicLong handled = new AtomicLong();
    private final AtomicLong skipped = new AtomicLong();
    private final AtomicLong errors = new AtomicLong();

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
        EventProcessorClientBuilder builder = connection
                .processorBuilder(subscription.eventHub(), subscription.consumerGroup())
                .checkpointStore(new BlobCheckpointStore(container))
                .processEventBatch(this::onBatch, subscription.maxBatchSize(), subscription.maxWaitTime())
                .processError(this::onError)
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

    /** One round of events of a partition, called by the client on the thread of the partition. */
    private void onBatch(EventBatchContext context) {
        handleEvents(context.getPartitionContext().getPartitionId(), context.getEvents(), context::updateCheckpoint);
    }

    /**
     * Handles the events of one round of a partition as the client delivers them; see {@link #handleBatch}.
     *
     * @param checkpoint stores the checkpoint at the last event of the round
     */
    void handleEvents(String partitionId, List<EventData> events, Runnable checkpoint) {
        if (events.isEmpty()) {
            return;
        }
        List<Pending> round = new ArrayList<>(events.size());
        for (EventData event : events) {
            long sequenceNumber = event.getSequenceNumber() == null ? -1 : event.getSequenceNumber();
            round.add(new Pending(
                    subscription.eventHub(), partitionId, sequenceNumber, () -> toMessage(partitionId, event)));
        }
        handleRound(round, checkpoint);
    }

    /**
     * Handles the events one after the other and checkpoints after the last one; abandons the round (without
     * checkpoint) when the consumer stops.
     *
     * @param checkpoint stores the checkpoint at the last event of the round
     */
    void handleBatch(List<InboundMessage> messages, Runnable checkpoint) {
        List<Pending> round = new ArrayList<>(messages.size());
        for (InboundMessage message : messages) {
            round.add(new Pending(message.eventHub(), message.partitionId(), message.sequenceNumber(), () -> message));
        }
        handleRound(round, checkpoint);
    }

    private void handleRound(List<Pending> round, Runnable checkpoint) {
        synchronized (lock) {
            if (stopping) {
                throw new StoppingException();
            }
            inFlight++;
        }
        HANDLING.set(this);
        try {
            for (Pending event : round) {
                handleWithRetry(event);
            }
            if (abandoned) {
                // close() stopped waiting: another owner may have checkpointed further, an older position must not
                // overwrite it; the round is delivered again (duplicates are dropped by the start routes)
                LOG.warn(
                        "Subscription '{}': a round finished after the shutdown timeout; its checkpoint is skipped",
                        subscription.name());
            } else {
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

    private void handleWithRetry(Pending event) {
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
            backoff = backoff.multipliedBy(2).compareTo(subscription.maxRetryBackoff()) > 0
                    ? subscription.maxRetryBackoff()
                    : backoff.multipliedBy(2);
        }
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
        String body = bodyBytes > subscription.maxBodyBytes() ? "" : event.getBodyAsString();
        return new InboundMessage(
                subscription.eventHub(),
                subscription.consumerGroup(),
                partitionId,
                event.getSequenceNumber() == null ? -1 : event.getSequenceNumber(),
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

    private void onError(ErrorContext context) {
        Throwable failure = context.getThrowable();
        if (failure instanceof StoppingException) {
            LOG.debug("Subscription '{}' abandoned a round while stopping", subscription.name());
            return;
        }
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

    /** The failed attempts and the errors the client reported. */
    public long errorCount() {
        return errors.get();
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
