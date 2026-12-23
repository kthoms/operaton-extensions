/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs;

import com.azure.core.amqp.AmqpRetryMode;
import com.azure.core.amqp.AmqpRetryOptions;
import com.azure.core.amqp.AmqpTransportType;
import com.azure.core.credential.TokenCredential;
import com.azure.core.util.ClientOptions;
import com.azure.identity.DefaultAzureCredentialBuilder;
import com.azure.messaging.eventhubs.EventHubClientBuilder;
import com.azure.messaging.eventhubs.EventHubConsumerAsyncClient;
import com.azure.messaging.eventhubs.EventHubProducerAsyncClient;
import com.azure.messaging.eventhubs.EventHubProperties;
import com.azure.messaging.eventhubs.EventProcessorClientBuilder;
import com.azure.messaging.eventhubs.models.EventPosition;
import com.azure.storage.blob.BlobContainerAsyncClient;
import com.azure.storage.blob.BlobContainerClientBuilder;
import io.github.kthoms.operaton.connector.azureeventhubs.internal.EventHubNames;
import io.github.kthoms.operaton.connector.azureeventhubs.internal.Failures;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One configured Azure Event Hubs connection: the namespace, the credentials and the client settings from which
 * producers and consumers are created. Instances are created by {@link AzureConnectionRegistry}.
 *
 * <p>Producers are cached per event hub and closed by {@link #close()}; processors are created by the caller, which
 * owns them. The Event Hubs client binds its AMQP connection to one event hub, so each event hub a connection sends to
 * or consumes from has its own AMQP connection. The producer cache is bounded by {@code max-event-hubs}: a send to one
 * more event hub fails loudly. A producer whose send failed because the event hub or the connection cannot be used
 * (the hub does not exist or is disabled, access was revoked, the service closed the connection) is closed and leaves
 * the cache, so a mistyped event hub name does not keep a connection open or hold a place in the cache.
 *
 * <p><b>Closing</b> first waits, up to {@code send-timeout}, for the after-commit sends still in flight (the events of
 * a commit are sent one after another, so the later ones of a commit still go out); a send not confirmed by then is
 * reported as failed to the {@code DeliveryFailureHandler} (it may still arrive). The producers are then closed, each
 * close bounded to {@value #SENDER_CLOSE_SECONDS} seconds.
 *
 * <p>Thread-safe: producers live in a concurrent map and are created atomically; everything else is immutable.
 */
public final class AzureConnection implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(AzureConnection.class);

    /** The longest {@link #close()} waits for the producers to close, in seconds. */
    static final int SENDER_CLOSE_SECONDS = 10;

    /** How long the start check listens on a partition, in seconds; see {@link #requireReadable}. */
    static final int CONSUMER_GROUP_PROBE_SECONDS = 3;

    /** How long the start check listens on a partition: a missing consumer group fails the link within that time. */
    static final Duration CONSUMER_GROUP_PROBE = Duration.ofSeconds(CONSUMER_GROUP_PROBE_SECONDS);

    private final String name;
    private final AzureConnectionConfig config;
    private final AmqpRetryOptions retryOptions;
    private final ConcurrentMap<String, EventHubProducerAsyncClient> producers = new ConcurrentHashMap<>();
    /** Serialises the creation of producers, so that the cache never grows past {@code max-event-hubs}. */
    private final Object producerLock = new Object();

    private final Object credentialLock = new Object();
    private final Supplier<TokenCredential> credentialFactory;
    private TokenCredential credential;
    private volatile boolean closed;
    private final AtomicBoolean closeStarted = new AtomicBoolean();
    /** After-commit sends in flight, with the failure each is completed with when closing cuts it off. */
    private final Map<CompletableFuture<?>, Supplier<? extends Throwable>> pending = new ConcurrentHashMap<>();

    AzureConnection(String name, AzureConnectionConfig config) {
        this(name, config, () -> new DefaultAzureCredentialBuilder().build());
    }

    /**
     * @param credentialFactory creates the Entra ID credential on first use (the namespace and checkpoint endpoint
     *     settings); the SDK's {@code DefaultAzureCredential} outside tests
     */
    AzureConnection(String name, AzureConnectionConfig config, Supplier<TokenCredential> credentialFactory) {
        this.name = name;
        this.config = config;
        this.credentialFactory = credentialFactory;
        this.retryOptions = new AmqpRetryOptions()
                .setMode(AmqpRetryMode.EXPONENTIAL)
                .setMaxRetries(config.getMaxRetries())
                .setDelay(config.getRetryDelay())
                .setMaxDelay(config.getSendTimeout())
                .setTryTimeout(config.getSendTimeout());
    }

    /** The name this connection is configured under. */
    public String name() {
        return name;
    }

    /**
     * A copy of the validated configuration: changing it does not change this connection, so a caller can never
     * bypass validation through it.
     */
    public AzureConnectionConfig config() {
        return config.copy();
    }

    private TokenCredential credential() {
        synchronized (credentialLock) {
            if (credential == null) {
                credential = credentialFactory.get();
            }
            return credential;
        }
    }

    private static AmqpTransportType transportOf(AzureConnectionConfig config) {
        return config.getTransport() == AzureConnectionConfig.Transport.AMQP_WEB_SOCKETS
                ? AmqpTransportType.AMQP_WEB_SOCKETS
                : AmqpTransportType.AMQP;
    }

    private static final ClientOptions CLIENT_OPTIONS =
            new ClientOptions().setApplicationId("operaton-azure-eventhubs");

    /**
     * A new client builder for one event hub, with the connection's credentials, transport and retry options. Each
     * call returns a builder of its own (the builders are mutable and not thread-safe). Not API.
     *
     * @throws AzureEventHubsException when the connection is closed or the connection settings are not valid
     */
    public EventHubClientBuilder clientBuilder(String eventHub) {
        requireOpen();
        EventHubClientBuilder builder = new EventHubClientBuilder()
                .retryOptions(retryOptions)
                .transportType(transportOf(config))
                .clientOptions(CLIENT_OPTIONS);
        return authenticate(
                eventHub,
                () -> builder.connectionString(config.getConnectionString(), eventHub),
                () -> builder.fullyQualifiedNamespace(config.getFullyQualifiedNamespace())
                        .eventHubName(eventHub)
                        .credential(credential()),
                builder);
    }

    /**
     * A new processor builder for one event hub and consumer group, with the connection's credentials, transport and
     * retry options. Not API.
     *
     * @throws AzureEventHubsException when the connection is closed or the connection settings are not valid
     */
    public EventProcessorClientBuilder processorBuilder(String eventHub, String consumerGroup) {
        requireOpen();
        EventProcessorClientBuilder builder = new EventProcessorClientBuilder()
                .retryOptions(retryOptions)
                .transportType(transportOf(config))
                .clientOptions(CLIENT_OPTIONS)
                .consumerGroup(consumerGroup);
        return authenticate(
                eventHub,
                () -> builder.connectionString(config.getConnectionString(), eventHub),
                () -> builder.fullyQualifiedNamespace(config.getFullyQualifiedNamespace())
                        .eventHubName(eventHub)
                        .credential(credential()),
                builder);
    }

    /**
     * Applies the credentials to a builder: the connection string, or the namespace with the Entra ID credential.
     * Parsing the connection string is the step whose failure may quote it (and with it the key), so the cause is
     * chained only as a copy without messages ({@link Failures#withoutMessages}).
     */
    private <B> B authenticate(String eventHub, Runnable withConnectionString, Runnable withCredential, B builder) {
        try {
            if (config.getConnectionString() != null) {
                withConnectionString.run();
            } else {
                withCredential.run();
            }
            return builder;
        } catch (RuntimeException e) {
            throw new AzureEventHubsException(
                    "Azure Event Hubs connection '" + name + "': the connection settings are not valid for event hub '"
                            + eventHub + "' (" + Failures.reason(e) + ")",
                    Failures.withoutMessages(e));
        }
    }

    private void requireOpen() {
        if (closed) {
            throw new AzureEventHubsException("Azure Event Hubs connection '" + name + "' is closed");
        }
    }

    /**
     * The producer of an event hub, created on first use and shared afterwards.
     *
     * @throws IllegalArgumentException when the event hub name breaks the Event Hubs naming rules
     * @throws AzureEventHubsException when the connection is closed, already has producers for {@code max-event-hubs}
     *     other event hubs, or the producer cannot be created
     */
    public EventHubProducerAsyncClient producer(String eventHub) {
        EventHubNames.check(eventHub);
        requireOpen();
        EventHubProducerAsyncClient producer = producers.get(eventHub);
        if (producer == null) {
            synchronized (producerLock) {
                requireOpen();
                producer = producers.get(eventHub);
                if (producer == null) {
                    if (producers.size() >= config.getMaxEventHubs()) {
                        throw new AzureEventHubsException("Azure Event Hubs connection '" + name + "' already sends to "
                                + producers.size() + " event hubs, the most max-event-hubs allows: event hub '"
                                + eventHub + "' would be one more (event hubs should be a fixed set, not derived from"
                                + " process data; raise max-event-hubs for a namespace with more hubs)");
                    }
                    producer = createProducer(eventHub);
                    producers.put(eventHub, producer);
                }
            }
        }
        if (closed) {
            // close() ran between the check and the insert and may have missed this producer: close it here; the
            // remove decides who closes it, so it is never closed twice
            if (producers.remove(eventHub, producer)) {
                closeProducer(producer);
            }
            throw new AzureEventHubsException("Azure Event Hubs connection '" + name + "' is closed");
        }
        return producer;
    }

    /**
     * Closes a producer after a send through it failed because the event hub or the connection cannot be used ({@link
     * Failures#isEntityOrConnectionFailure}), and takes it out of the cache, so that the next send builds a new one and
     * a mistyped event hub keeps no connection and no place in the cache. Does nothing when the producer was replaced
     * or removed already. The close runs on a thread of its own (it waits for the link) and is logged. Not API.
     *
     * @return whether this call removed the producer
     */
    public boolean discardProducer(String eventHub, EventHubProducerAsyncClient producer) {
        if (!producers.remove(eventHub, producer)) {
            return false;
        }
        LOG.warn(
                "Azure Event Hubs connection '{}' closes its producer for event hub '{}' after a send failed because the"
                        + " event hub or the connection cannot be used; the next send opens a new one",
                name,
                eventHub);
        Thread closer = new Thread(() -> closeProducer(producer), "operaton-eventhubs-discard-" + name);
        closer.setDaemon(true);
        closer.start();
        return true;
    }

    /** The event hubs this connection holds a producer for, for tests. */
    java.util.Set<String> producerEventHubs() {
        return java.util.Set.copyOf(producers.keySet());
    }

    private EventHubProducerAsyncClient createProducer(String eventHub) {
        try {
            return clientBuilder(eventHub).buildAsyncProducerClient();
        } catch (AzureEventHubsException e) {
            throw e;
        } catch (RuntimeException e) {
            // the connection string was parsed by clientBuilder already, so a failure of the build step cannot quote
            // it; still, only a copy without messages is chained, as for every client failure of this class
            throw new AzureEventHubsException(
                    "Cannot create the producer for event hub '" + eventHub + "' (Azure Event Hubs connection '" + name
                            + "'): " + Failures.reason(e),
                    Failures.withoutMessages(e));
        }
    }

    /**
     * The blob container that holds the checkpoints: the client for the configured container, not yet created in the
     * storage account.
     *
     * @param container the container name; {@code null} for the connection's {@code checkpoint-container}
     * @throws AzureEventHubsException when the connection has no checkpoint store or its settings are not valid
     */
    public BlobContainerAsyncClient checkpointContainer(String container) {
        requireOpen();
        if (!config.hasCheckpointStore()) {
            throw new AzureEventHubsException("Azure Event Hubs connection '" + name + "' has no checkpoint store: set"
                    + " checkpoint-connection-string or checkpoint-blob-endpoint (Entra ID) for the inbound consumers");
        }
        String containerName = container != null ? container : config.getCheckpointContainer();
        try {
            BlobContainerClientBuilder builder = new BlobContainerClientBuilder().containerName(containerName);
            if (config.getCheckpointConnectionString() != null) {
                builder.connectionString(config.getCheckpointConnectionString());
            } else {
                builder.endpoint(config.getCheckpointBlobEndpoint()).credential(credential());
            }
            return builder.buildAsyncClient();
        } catch (RuntimeException e) {
            // parsing the storage connection string may quote it, with the account key: chain a copy without messages
            throw new AzureEventHubsException(
                    "Azure Event Hubs connection '" + name + "': the checkpoint store settings are not valid ("
                            + Failures.reason(e) + ")",
                    Failures.withoutMessages(e));
        }
    }

    /**
     * Checks at startup that an event hub exists and that the consumer group can be read, to fail at startup and not
     * when the first event should arrive.
     *
     * <p>What it detects, and how: the event hub's properties are read ({@code getEventHubProperties}, a management
     * request answered by the service), so an unreachable namespace, a refused credential and a missing event hub fail
     * deterministically, within {@code timeout}. The Event Hubs data-plane API has no request that names a consumer
     * group, so the consumer group is checked by listening on the event hub's first partition for {@value
     * #CONSUMER_GROUP_PROBE_SECONDS} seconds from the latest event (nothing is consumed or checkpointed): the service
     * refuses the receive link of a missing consumer group, which fails the check. That part is timed, not
     * deterministic: when the refusal takes longer than the probe (a slow link), a missing consumer group passes the
     * check and is reported by the running consumer instead (logged at ERROR, {@code lastError()}). The probe holds one
     * of the five readers Event Hubs allows per partition and consumer group while it listens. When another processor of
     * the group already reads that partition (another instance of the application), the service refuses the probe's
     * link with {@code LINK_STOLEN}, as it refuses a reader without owner level next to one with it: that refusal names
     * an existing consumer group, so the check passes.
     *
     * @param eventHub the event hub name
     * @param consumerGroup the consumer group
     * @param timeout how long to wait for the answer
     * @throws AzureEventHubsException when the event hub does not exist, the consumer group is refused within the probe,
     *     access is denied or the namespace is unreachable
     */
    public void requireReadable(String eventHub, String consumerGroup, Duration timeout) {
        String what = "event hub '" + eventHub + "', consumer group '" + consumerGroup + "'";
        EventHubConsumerAsyncClient consumer =
                clientBuilder(eventHub).consumerGroup(consumerGroup).buildAsyncConsumerClient();
        try {
            EventHubProperties properties =
                    consumer.getEventHubProperties().timeout(timeout).block(timeout.plusSeconds(1));
            if (properties == null) {
                // an empty answer is no answer: never assume the event hub exists
                throw new AzureEventHubsException("Cannot read " + what + " (Azure Event Hubs connection '" + name
                        + "'): the service returned no event hub properties");
            }
            String partition = properties.getPartitionIds().stream()
                    .findFirst()
                    .orElseThrow(() -> new AzureEventHubsException("event hub '" + eventHub + "' has no partition"));
            try {
                consumer.receiveFromPartition(partition, EventPosition.latest())
                        .take(CONSUMER_GROUP_PROBE)
                        .timeout(timeout)
                        .blockLast(timeout.plus(CONSUMER_GROUP_PROBE));
            } catch (RuntimeException e) {
                if (!Failures.isLinkStolen(e)) {
                    throw e;
                }
                LOG.info(
                        "The consumer group check of {} (Azure Event Hubs connection '{}') found partition {} read by"
                                + " another processor of the group: the consumer group exists",
                        what,
                        name,
                        partition);
            }
        } catch (AzureEventHubsException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new AzureEventHubsException(
                    "Cannot read " + what + " (Azure Event Hubs connection '" + name + "'): " + Failures.reason(e), e);
        } finally {
            consumer.close();
        }
    }

    /**
     * Registers an after-commit send in flight, so that {@link #close()} waits for it and, when the wait runs out,
     * completes it with the given failure (which reports it). Not API.
     */
    public void track(CompletableFuture<?> send, Supplier<? extends Throwable> failureOnClose) {
        pending.put(send, failureOnClose);
        send.whenComplete((result, failure) -> pending.remove(send));
    }

    /** The number of after-commit sends in flight, for tests. */
    int pendingSends() {
        return pending.size();
    }

    private void closeProducer(EventHubProducerAsyncClient producer) {
        try {
            producer.close();
        } catch (RuntimeException e) {
            LOG.warn("Cannot close a producer of Azure Event Hubs connection '{}': {}", name, Failures.reason(e), e);
        }
    }

    @Override
    public void close() {
        if (!closeStarted.compareAndSet(false, true)) {
            return;
        }
        // the producers stay open while waiting, so that the later messages of a commit still go out
        drain(config.getSendTimeout());
        closed = true;
        failPending();
        // a producer is closed by whoever removes it from the map, so a second close() or a producer() call that races
        // this one never closes the same producer again
        List<Thread> closers = new ArrayList<>();
        for (String eventHub : List.copyOf(producers.keySet())) {
            EventHubProducerAsyncClient producer = producers.remove(eventHub);
            if (producer != null) {
                Thread closer = new Thread(() -> closeProducer(producer), "operaton-eventhubs-close-" + name);
                closer.setDaemon(true);
                closer.start();
                closers.add(closer);
            }
        }
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(SENDER_CLOSE_SECONDS);
        for (Thread closer : closers) {
            try {
                closer.join(Math.max(1, (deadline - System.nanoTime()) / 1_000_000));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                LOG.warn("Interrupted while closing the producers of Azure Event Hubs connection '{}'", name);
                return;
            }
            if (closer.isAlive()) {
                LOG.warn(
                        "A producer of Azure Event Hubs connection '{}' did not close within {} seconds; it goes on"
                                + " closing in the background",
                        name,
                        SENDER_CLOSE_SECONDS);
            }
        }
    }

    /** Waits until no after-commit send is in flight, at most {@code bound}. */
    private void drain(Duration bound) {
        long deadline = System.nanoTime() + bound.toNanos();
        while (!pending.isEmpty()) {
            long left = deadline - System.nanoTime();
            if (left <= 0) {
                return;
            }
            CompletableFuture<?>[] waiting = pending.keySet().toArray(new CompletableFuture<?>[0]);
            try {
                CompletableFuture.allOf(waiting).get(left, TimeUnit.NANOSECONDS);
            } catch (ExecutionException e) {
                // a failed send was reported by its own listener; keep waiting for the others
                LOG.debug("An after-commit send of Azure Event Hubs connection '{}' failed while closing", name);
            } catch (TimeoutException e) {
                return;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /** Completes the sends that are still in flight with their failure, which reports each of them. */
    private void failPending() {
        List<Map.Entry<CompletableFuture<?>, Supplier<? extends Throwable>>> left = List.copyOf(pending.entrySet());
        if (left.isEmpty()) {
            return;
        }
        LOG.error(
                "Azure Event Hubs connection '{}' closes with {} after-commit message(s) that Event Hubs did not"
                        + " confirm within {}; each is reported as failed to the delivery failure handler and may"
                        + " still arrive or be lost",
                name,
                left.size(),
                config.getSendTimeout());
        for (Map.Entry<CompletableFuture<?>, Supplier<? extends Throwable>> entry : left) {
            entry.getKey().completeExceptionally(entry.getValue().get());
        }
    }
}
