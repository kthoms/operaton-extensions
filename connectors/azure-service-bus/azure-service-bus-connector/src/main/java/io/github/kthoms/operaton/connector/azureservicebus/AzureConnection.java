/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus;

import com.azure.core.amqp.AmqpRetryMode;
import com.azure.core.amqp.AmqpRetryOptions;
import com.azure.core.amqp.AmqpTransportType;
import com.azure.identity.DefaultAzureCredentialBuilder;
import com.azure.messaging.servicebus.ServiceBusClientBuilder;
import com.azure.messaging.servicebus.ServiceBusReceiverAsyncClient;
import com.azure.messaging.servicebus.ServiceBusSenderAsyncClient;
import com.azure.messaging.servicebus.models.ServiceBusReceiveMode;
import io.github.kthoms.operaton.connector.azureservicebus.internal.Failures;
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
 * One configured Azure Service Bus connection: the namespace, the credentials and the client settings from which
 * senders and receivers are created. Instances are created by {@link AzureConnectionRegistry}.
 *
 * <p>All clients of a connection are built from one {@link ServiceBusClientBuilder}, so they share one AMQP connection
 * to the namespace. Senders are cached per destination (queue or topic) and closed by {@link #close()}; processors are
 * created by the caller, which owns them. The sender cache is not bounded: each distinct destination keeps one AMQP
 * link open until the connection closes, so destinations should be a fixed set, not derived from process data.
 *
 * <p><b>Closing</b> first waits, up to {@code send-timeout}, for the after-commit sends still in flight (the messages
 * of a commit are sent one after another, so the later ones of a commit still go out); a send not confirmed by then is
 * reported as failed to the {@code DeliveryFailureHandler} (it may still arrive). The senders are then closed, each
 * close bounded to {@value #SENDER_CLOSE_SECONDS} seconds.
 *
 * <p>Thread-safe: senders live in a concurrent map and are created atomically; everything else is immutable.
 */
public final class AzureConnection implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(AzureConnection.class);

    /** The longest {@link #close()} waits for the senders to close, in seconds. */
    static final int SENDER_CLOSE_SECONDS = 10;

    /** Where a message is sent: a queue, or a topic whose subscriptions receive it. */
    public record Destination(boolean topic, String name) {
        public Destination {
            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException("a queue or topic name is required");
            }
        }

        public static Destination queue(String name) {
            return new Destination(false, name);
        }

        public static Destination topic(String name) {
            return new Destination(true, name);
        }

        @Override
        public String toString() {
            return (topic ? "topic '" : "queue '") + name + "'";
        }
    }

    private final String name;
    private final AzureConnectionConfig config;
    private final ServiceBusClientBuilder clientBuilder;
    private final ConcurrentMap<Destination, ServiceBusSenderAsyncClient> senders = new ConcurrentHashMap<>();
    private volatile boolean closed;
    private final AtomicBoolean closeStarted = new AtomicBoolean();
    /** After-commit sends in flight, with the failure each is completed with when closing cuts it off. */
    private final Map<CompletableFuture<?>, Supplier<? extends Throwable>> pending = new ConcurrentHashMap<>();

    AzureConnection(String name, AzureConnectionConfig config) {
        this.name = name;
        this.config = config;
        this.clientBuilder = builderOf(name, config);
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

    private static ServiceBusClientBuilder builderOf(String name, AzureConnectionConfig config) {
        AmqpRetryOptions retry = new AmqpRetryOptions()
                .setMode(AmqpRetryMode.EXPONENTIAL)
                .setMaxRetries(config.getMaxRetries())
                .setDelay(config.getRetryDelay())
                .setMaxDelay(config.getSendTimeout())
                .setTryTimeout(config.getSendTimeout());
        ServiceBusClientBuilder builder = new ServiceBusClientBuilder()
                .retryOptions(retry)
                .transportType(
                        config.getTransport() == AzureConnectionConfig.Transport.AMQP_WEB_SOCKETS
                                ? AmqpTransportType.AMQP_WEB_SOCKETS
                                : AmqpTransportType.AMQP)
                .clientOptions(new com.azure.core.util.ClientOptions().setApplicationId("operaton-azure-service-bus"));
        try {
            if (config.getConnectionString() != null) {
                builder.connectionString(config.getConnectionString());
            } else {
                builder.fullyQualifiedNamespace(config.getFullyQualifiedNamespace())
                        .credential(new DefaultAzureCredentialBuilder().build());
            }
        } catch (RuntimeException e) {
            // the exception of the client may quote the connection string, which holds the key: describe it only
            throw new AzureServiceBusException("Azure Service Bus connection '" + name
                    + "': the connection settings are not valid (" + Failures.reason(e) + ")");
        }
        return builder;
    }

    /**
     * The sender of a destination, created on first use and shared afterwards.
     *
     * @throws AzureServiceBusException when the connection is closed or the sender cannot be created
     */
    public ServiceBusSenderAsyncClient sender(Destination destination) {
        if (closed) {
            throw new AzureServiceBusException("Azure Service Bus connection '" + name + "' is closed");
        }
        ServiceBusSenderAsyncClient sender = senders.computeIfAbsent(destination, this::createSender);
        if (closed) {
            // close() ran between the check and the insert and may have missed this sender: close it here; the
            // remove decides who closes it, so it is never closed twice
            if (senders.remove(destination, sender)) {
                closeSender(sender);
            }
            throw new AzureServiceBusException("Azure Service Bus connection '" + name + "' is closed");
        }
        return sender;
    }

    private ServiceBusSenderAsyncClient createSender(Destination destination) {
        try {
            ServiceBusClientBuilder.ServiceBusSenderClientBuilder builder = clientBuilder.sender();
            if (destination.topic()) {
                builder.topicName(destination.name());
            } else {
                builder.queueName(destination.name());
            }
            return builder.buildAsyncClient();
        } catch (RuntimeException e) {
            throw new AzureServiceBusException(
                    "Cannot create the sender for " + destination + " (Azure Service Bus connection '" + name + "'): "
                            + Failures.reason(e),
                    e);
        }
    }

    /**
     * The builder from which the inbound consumers create their processors; they share this connection's AMQP
     * connection. Not API.
     */
    public ServiceBusClientBuilder clientBuilder() {
        if (closed) {
            throw new AzureServiceBusException("Azure Service Bus connection '" + name + "' is closed");
        }
        return clientBuilder;
    }

    /**
     * Checks that a queue or a topic subscription exists and can be read, to fail at startup and not when the first
     * message should arrive. Peeks one message (the message stays where it is).
     *
     * @param topic the topic name, {@code null} for a queue
     * @param entity the queue name, or the subscription name of the topic
     * @param timeout how long to wait for the answer
     * @throws AzureServiceBusException when the entity does not exist, access is denied or the namespace is unreachable
     */
    public void requireReadable(String topic, String entity, Duration timeout) {
        String what =
                topic == null ? "queue '" + entity + "'" : "subscription '" + entity + "' of topic '" + topic + "'";
        ServiceBusClientBuilder.ServiceBusReceiverClientBuilder builder = clientBuilder()
                .receiver()
                .receiveMode(ServiceBusReceiveMode.PEEK_LOCK)
                .disableAutoComplete();
        if (topic == null) {
            builder.queueName(entity);
        } else {
            builder.topicName(topic).subscriptionName(entity);
        }
        ServiceBusReceiverAsyncClient receiver = builder.buildAsyncClient();
        try {
            receiver.peekMessage().timeout(timeout).blockOptional();
        } catch (RuntimeException e) {
            throw new AzureServiceBusException(
                    "Cannot read " + what + " (Azure Service Bus connection '" + name + "'): " + Failures.reason(e), e);
        } finally {
            receiver.close();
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

    private void closeSender(ServiceBusSenderAsyncClient sender) {
        try {
            sender.close();
        } catch (RuntimeException e) {
            LOG.warn("Cannot close a sender of Azure Service Bus connection '{}': {}", name, Failures.reason(e), e);
        }
    }

    @Override
    public void close() {
        if (!closeStarted.compareAndSet(false, true)) {
            return;
        }
        // the senders stay open while waiting, so that the later messages of a commit still go out
        drain(config.getSendTimeout());
        closed = true;
        failPending();
        // a sender is closed by whoever removes it from the map, so a second close() or a sender() call that races
        // this one never closes the same sender again
        List<Thread> closers = new ArrayList<>();
        for (Destination destination : List.copyOf(senders.keySet())) {
            ServiceBusSenderAsyncClient sender = senders.remove(destination);
            if (sender != null) {
                Thread closer = new Thread(() -> closeSender(sender), "operaton-servicebus-close-" + name);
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
                LOG.warn("Interrupted while closing the senders of Azure Service Bus connection '{}'", name);
                return;
            }
            if (closer.isAlive()) {
                LOG.warn(
                        "A sender of Azure Service Bus connection '{}' did not close within {} seconds; it goes on"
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
                LOG.debug("An after-commit send of Azure Service Bus connection '{}' failed while closing", name);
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
                "Azure Service Bus connection '{}' closes with {} after-commit message(s) that Service Bus did not"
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
