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
import com.azure.messaging.eventhubs.EventProcessorClientBuilder;
import com.azure.messaging.eventhubs.models.EventPosition;
import com.azure.storage.blob.BlobContainerAsyncClient;
import com.azure.storage.blob.BlobContainerClientBuilder;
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
 * or consumes from has its own AMQP connection, and the producer cache is not bounded: event hubs should be a fixed
 * set, not derived from process data.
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

    /** How long the start check listens on a partition: a missing consumer group fails the link within that time. */
    static final Duration CONSUMER_GROUP_PROBE = Duration.ofSeconds(3);

    private final String name;
    private final AzureConnectionConfig config;
    private final AmqpRetryOptions retryOptions;
    private final ConcurrentMap<String, EventHubProducerAsyncClient> producers = new ConcurrentHashMap<>();
    private final Object credentialLock = new Object();
    private TokenCredential credential;
    private volatile boolean closed;
    private final AtomicBoolean closeStarted = new AtomicBoolean();
    /** After-commit sends in flight, with the failure each is completed with when closing cuts it off. */
    private final Map<CompletableFuture<?>, Supplier<? extends Throwable>> pending = new ConcurrentHashMap<>();

    AzureConnection(String name, AzureConnectionConfig config) {
        this.name = name;
        this.config = config;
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
                credential = new DefaultAzureCredentialBuilder().build();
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
        try {
            EventHubClientBuilder builder = new EventHubClientBuilder()
                    .retryOptions(retryOptions)
                    .transportType(transportOf(config))
                    .clientOptions(CLIENT_OPTIONS);
            if (config.getConnectionString() != null) {
                builder.connectionString(config.getConnectionString(), eventHub);
            } else {
                builder.fullyQualifiedNamespace(config.getFullyQualifiedNamespace())
                        .eventHubName(eventHub)
                        .credential(credential());
            }
            return builder;
        } catch (RuntimeException e) {
            // the exception of the client may quote the connection string, which holds the key: describe it only
            throw new AzureEventHubsException("Azure Event Hubs connection '" + name + "': the connection settings are"
                    + " not valid for event hub '" + eventHub + "' (" + Failures.reason(e) + ")");
        }
    }

    /**
     * A new processor builder for one event hub and consumer group, with the connection's credentials, transport and
     * retry options. Not API.
     */
    public EventProcessorClientBuilder processorBuilder(String eventHub, String consumerGroup) {
        requireOpen();
        try {
            EventProcessorClientBuilder builder = new EventProcessorClientBuilder()
                    .retryOptions(retryOptions)
                    .transportType(transportOf(config))
                    .clientOptions(CLIENT_OPTIONS)
                    .consumerGroup(consumerGroup);
            if (config.getConnectionString() != null) {
                builder.connectionString(config.getConnectionString(), eventHub);
            } else {
                builder.fullyQualifiedNamespace(config.getFullyQualifiedNamespace())
                        .eventHubName(eventHub)
                        .credential(credential());
            }
            return builder;
        } catch (RuntimeException e) {
            throw new AzureEventHubsException("Azure Event Hubs connection '" + name + "': the connection settings are"
                    + " not valid for event hub '" + eventHub + "' (" + Failures.reason(e) + ")");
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
     * @throws AzureEventHubsException when the connection is closed or the producer cannot be created
     */
    public EventHubProducerAsyncClient producer(String eventHub) {
        requireOpen();
        EventHubProducerAsyncClient producer = producers.computeIfAbsent(eventHub, this::createProducer);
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

    private EventHubProducerAsyncClient createProducer(String eventHub) {
        try {
            return clientBuilder(eventHub).buildAsyncProducerClient();
        } catch (AzureEventHubsException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new AzureEventHubsException(
                    "Cannot create the producer for event hub '" + eventHub + "' (Azure Event Hubs connection '" + name
                            + "'): " + Failures.reason(e),
                    e);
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
            throw new AzureEventHubsException("Azure Event Hubs connection '" + name
                    + "': the checkpoint store settings are not valid (" + Failures.reason(e) + ")");
        }
    }

    /**
     * Checks that an event hub exists and that the consumer group can be read, to fail at startup and not when the first
     * event should arrive. Reads the event hub's properties and listens on its first partition for a few seconds (no
     * event is consumed: nothing is checkpointed).
     *
     * @param eventHub the event hub name
     * @param consumerGroup the consumer group
     * @param timeout how long to wait for the answer
     * @throws AzureEventHubsException when the event hub or the consumer group does not exist, access is denied or the
     *     namespace is unreachable
     */
    public void requireReadable(String eventHub, String consumerGroup, Duration timeout) {
        String what = "event hub '" + eventHub + "', consumer group '" + consumerGroup + "'";
        EventHubConsumerAsyncClient consumer =
                clientBuilder(eventHub).consumerGroup(consumerGroup).buildAsyncConsumerClient();
        try {
            String partition =
                    consumer
                            .getEventHubProperties()
                            .timeout(timeout)
                            .block(timeout.plusSeconds(1))
                            .getPartitionIds()
                            .stream()
                            .findFirst()
                            .orElseThrow(
                                    () -> new AzureEventHubsException("event hub '" + eventHub + "' has no partition"));
            consumer.receiveFromPartition(partition, EventPosition.latest())
                    .take(CONSUMER_GROUP_PROBE)
                    .timeout(timeout)
                    .blockLast(timeout.plus(CONSUMER_GROUP_PROBE));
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
