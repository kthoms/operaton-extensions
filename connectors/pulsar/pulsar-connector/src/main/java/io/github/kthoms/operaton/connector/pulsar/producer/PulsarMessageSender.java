/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar.producer;

import io.github.kthoms.operaton.connector.pulsar.internal.ClientSettings;
import io.github.kthoms.operaton.connector.pulsar.internal.Values;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.pulsar.client.api.MessageId;
import org.apache.pulsar.client.api.Producer;
import org.apache.pulsar.client.api.PulsarClient;
import org.apache.pulsar.client.api.PulsarClientException;
import org.apache.pulsar.client.api.Schema;
import org.apache.pulsar.client.api.TypedMessageBuilder;
import org.apache.pulsar.client.impl.conf.ProducerConfigurationData;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sends messages to Pulsar. Owns one {@link Producer} per topic (created on first use) and, when created with
 * {@link #create}, the {@link PulsarClient} they use.
 *
 * <p>Thread-safe: a single instance is shared by every thread of the engine (job executor, API callers), as the Pulsar
 * client and its producers are thread-safe. Keys are text, payloads are raw bytes; the schema cannot be configured.
 *
 * <p><b>Delivery semantics.</b> {@link #sendAfterCommit(OutboundMessage)} registers the send as a transaction
 * listener on {@code COMMITTED}: nothing is sent when the transaction rolls back, and a message is only sent for a
 * state that is durable in the engine database. The listener only queues the send on the sender's own bounded
 * {@link AfterCommitDispatcher} threads and returns: the engine fires {@code COMMITTED} before it closes the
 * command's database connection, so a blocking send in the listener would hold the job thread and a pooled connection
 * for as long as the broker needs (or its outage lasts). On a sender thread the send is synchronous and waits for the
 * broker's acknowledgement up to the timeout. The commit and the send are not atomic: if the JVM dies between them, or the broker is unavailable,
 * the message is lost (reported to the {@link DeliveryFailureHandler}); if the acknowledgement times out the message
 * may still have been persisted. Use an outbox table when that is not acceptable.
 */
public final class PulsarMessageSender implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(PulsarMessageSender.class);

    /** Default wait for the broker's acknowledgement. */
    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(30);

    private final PulsarClient client;
    private final boolean ownsClient;
    private final Map<String, Object> producerConfig;
    private final Duration defaultTimeout;
    private final DeliveryFailureHandler failureHandler;
    private final AfterCommitDispatcher dispatcher;
    private final ConcurrentMap<String, Producer<byte[]>> producers = new ConcurrentHashMap<>();
    // One lock per topic: creating a producer is a network call, and it must not hold up sends to other topics.
    private final ConcurrentMap<String, Object> creationLocks = new ConcurrentHashMap<>();
    private volatile boolean closed;

    /**
     * Creates the sender with its own client.
     *
     * @param serviceUrl the broker's service URL, required
     * @param authToken a JWT for token authentication, may be {@code null}
     * @param clientProperties further Pulsar client configuration (field names of the client configuration)
     * @param producerProperties Pulsar producer configuration applied to every producer (field names of the producer
     *     configuration); defaults: {@code batchingEnabled=false}, {@code blockIfQueueFull=true} and a send timeout
     *     of {@code defaultTimeout}
     * @param defaultTimeout the acknowledgement timeout for messages without their own
     * @param failureHandler called when an after-commit send fails or cannot be queued
     * @throws IllegalArgumentException for a missing service URL or an unknown property
     * @throws PulsarDeliveryException when the client cannot be created
     */
    public static PulsarMessageSender create(
            String serviceUrl,
            String authToken,
            Map<String, ?> clientProperties,
            Map<String, ?> producerProperties,
            Duration defaultTimeout,
            DeliveryFailureHandler failureHandler) {
        return create(
                serviceUrl,
                authToken,
                clientProperties,
                producerProperties,
                defaultTimeout,
                failureHandler,
                new AfterCommitDispatcher());
    }

    /**
     * As {@link #create(String, String, Map, Map, Duration, DeliveryFailureHandler)} with the sender threads of
     * after-commit sends given. The sender owns the dispatcher from now on and closes it with itself (also when the
     * arguments are rejected).
     *
     * @param dispatcher the sender threads of after-commit sends
     */
    public static PulsarMessageSender create(
            String serviceUrl,
            String authToken,
            Map<String, ?> clientProperties,
            Map<String, ?> producerProperties,
            Duration defaultTimeout,
            DeliveryFailureHandler failureHandler,
            AfterCommitDispatcher dispatcher) {
        Objects.requireNonNull(dispatcher, "dispatcher");
        try {
            return createOwning(
                    serviceUrl,
                    authToken,
                    clientProperties,
                    producerProperties,
                    defaultTimeout,
                    failureHandler,
                    dispatcher);
        } catch (RuntimeException e) {
            dispatcher.close();
            throw e;
        }
    }

    private static PulsarMessageSender createOwning(
            String serviceUrl,
            String authToken,
            Map<String, ?> clientProperties,
            Map<String, ?> producerProperties,
            Duration defaultTimeout,
            DeliveryFailureHandler failureHandler,
            AfterCommitDispatcher dispatcher) {
        Objects.requireNonNull(defaultTimeout, "defaultTimeout");
        PulsarClient client;
        try {
            client = ClientSettings.createClient(serviceUrl, authToken, clientProperties, defaultTimeout.toMillis());
        } catch (PulsarClientException e) {
            throw new PulsarDeliveryException("Cannot create the Pulsar client for " + Values.redactUrl(serviceUrl), e);
        }
        return new PulsarMessageSender(client, true, producerProperties, defaultTimeout, failureHandler, dispatcher);
    }

    /**
     * Creates the sender on an existing client, which stays open when the sender is closed, with sender threads of its
     * own for after-commit sends.
     *
     * @throws IllegalArgumentException for an unknown producer property
     */
    public PulsarMessageSender(
            PulsarClient client,
            Map<String, ?> producerProperties,
            Duration defaultTimeout,
            DeliveryFailureHandler failureHandler) {
        this(client, producerProperties, defaultTimeout, failureHandler, new AfterCommitDispatcher());
    }

    /**
     * As {@link #PulsarMessageSender(PulsarClient, Map, Duration, DeliveryFailureHandler)} with the sender threads of
     * after-commit sends given; the sender owns the dispatcher from now on and closes it with itself (also when the
     * arguments are rejected).
     */
    public PulsarMessageSender(
            PulsarClient client,
            Map<String, ?> producerProperties,
            Duration defaultTimeout,
            DeliveryFailureHandler failureHandler,
            AfterCommitDispatcher dispatcher) {
        this(client, false, producerProperties, defaultTimeout, failureHandler, dispatcher);
    }

    private PulsarMessageSender(
            PulsarClient client,
            boolean ownsClient,
            Map<String, ?> producerProperties,
            Duration defaultTimeout,
            DeliveryFailureHandler failureHandler,
            AfterCommitDispatcher dispatcher) {
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher");
        this.client = Objects.requireNonNull(client, "client");
        this.ownsClient = ownsClient;
        this.defaultTimeout = Objects.requireNonNull(defaultTimeout, "defaultTimeout");
        this.failureHandler = Objects.requireNonNull(failureHandler, "failureHandler");
        Objects.requireNonNull(producerProperties, "producerProperties");
        try {
            ClientSettings.requireKnown(ProducerConfigurationData.class, producerProperties.keySet(), "producer");
            if (producerProperties.containsKey("topicName")) {
                throw new IllegalArgumentException("Pulsar producer property 'topicName' is set per message");
            }
        } catch (IllegalArgumentException e) {
            dispatcher.close();
            if (ownsClient) {
                closeQuietly(client);
            }
            throw e;
        }
        Map<String, Object> config = new HashMap<>(producerProperties);
        config.putIfAbsent("batchingEnabled", false);
        config.putIfAbsent("blockIfQueueFull", true);
        config.putIfAbsent("sendTimeoutMs", defaultTimeout.toMillis());
        this.producerConfig = Map.copyOf(config);
    }

    /** The sender threads of after-commit sends, owned by this sender. */
    public AfterCommitDispatcher dispatcher() {
        return dispatcher;
    }

    /** The default wait for the broker's acknowledgement. */
    public Duration defaultTimeout() {
        return defaultTimeout;
    }

    /** The client the producers use, to share it with consumers. Owned by the sender or its creator: do not close it. */
    public PulsarClient client() {
        return client;
    }

    /**
     * Registers the send to run after the current engine transaction committed. Must be called from within an engine
     * command (a delegate, listener, connector).
     *
     * @throws IllegalStateException when there is no current engine command
     */
    public void sendAfterCommit(OutboundMessage message) {
        Objects.requireNonNull(message, "message");
        // Operaton 2.2 throws when there is no command, older versions return null
        CommandContext commandContext;
        try {
            commandContext = Context.getCommandContext();
        } catch (IllegalStateException e) {
            throw noCommand(message, e);
        }
        if (commandContext == null) {
            throw noCommand(message, null);
        }
        if (dispatcher.isClosed()) {
            throw new IllegalStateException(
                    "Cannot send to topic '%s' after commit: the Pulsar sender is closed".formatted(message.topic()));
        }
        // The engine fires COMMITTED before it closes the command's database connection: a blocking send in here would
        // hold that connection (and the job thread) for as long as the broker takes. Only hand the send over, and for
        // all messages of the command from one listener.
        AfterCommitBuffer.add(commandContext, this, message);
    }

    /** Hands one message to the sender threads; called by the command's single COMMITTED listener. */
    void queue(OutboundMessage message) {
        try {
            dispatcher.submit(new AfterCommitSend(message));
        } catch (RejectedExecutionException e) {
            failureHandler.onRejected(
                    message,
                    new PulsarDeliveryException(
                            "Sending a message to topic '%s' was not queued: the after-commit queue is full or closed"
                                    .formatted(message.topic()),
                            e));
        }
    }

    /** Reports a message that will never be queued because another commit listener failed first. */
    void reportUndelivered(OutboundMessage message, String why, Throwable cause) {
        try {
            failureHandler.onFailure(
                    message,
                    new PulsarDeliveryException(
                            "Sending a message to topic '%s' was not queued: %s".formatted(message.topic(), why),
                            cause));
        } catch (RuntimeException handlerFailure) {
            LOG.error(
                    "The Pulsar failure handler failed for the undelivered message to topic '{}'",
                    message.topic(),
                    handlerFailure);
        }
    }

    /** One queued after-commit send; reports itself to the failure handler when it cannot be sent. */
    private final class AfterCommitSend implements AfterCommitDispatcher.Task {
        private final OutboundMessage message;

        AfterCommitSend(OutboundMessage message) {
            this.message = message;
        }

        @Override
        public void run() {
            try {
                sendNow(message);
            } catch (PulsarDeliveryException e) {
                report(e);
            } catch (RuntimeException e) {
                report(new PulsarDeliveryException(
                        "Sending a message to topic '%s' failed unexpectedly: %s"
                                .formatted(message.topic(), e.getMessage()),
                        e));
            }
        }

        @Override
        public String description() {
            return "message for topic '%s'".formatted(message.topic());
        }

        @Override
        public void onAbandoned(RuntimeException reason) {
            report(new PulsarDeliveryException(reason.getMessage(), reason));
        }

        private void report(PulsarDeliveryException failure) {
            try {
                failureHandler.onFailure(message, failure);
            } catch (RuntimeException | Error handlerFailure) {
                // nobody is waiting on a sender thread: the failure of the handler itself must still be visible
                handlerFailure.addSuppressed(failure);
                LOG.error("The Pulsar failure handler failed for the {}", description(), handlerFailure);
                // a VirtualMachineError goes to the sender thread's uncaught-exception handler (the thread ends and the
                // pool
                // replaces it); it is already logged above
                if (handlerFailure instanceof VirtualMachineError fatal) {
                    throw fatal;
                }
            }
        }
    }

    private static IllegalStateException noCommand(OutboundMessage message, Throwable cause) {
        return new IllegalStateException(
                "Cannot send to topic '%s' after commit: no engine command is active".formatted(message.topic()),
                cause);
    }

    /**
     * Sends the message now and waits for the acknowledgement. Not transactional: a rollback of the current engine
     * transaction does not recall the message.
     *
     * @throws PulsarDeliveryException on a send error, interruption or timeout
     */
    public SendResult sendNow(OutboundMessage message) {
        Objects.requireNonNull(message, "message");
        Duration timeout = message.timeout() != null ? message.timeout() : defaultTimeout;
        try {
            Producer<byte[]> producer = producer(message.topic());
            TypedMessageBuilder<byte[]> builder = producer.newMessage().value(message.value());
            if (message.key() != null) {
                builder.key(message.key());
            }
            if (!message.properties().isEmpty()) {
                builder.properties(message.properties());
            }
            if (message.eventTime() != null) {
                builder.eventTime(message.eventTime().toEpochMilli());
            }
            if (message.deliverAfter() != null) {
                builder.deliverAfter(message.deliverAfter().toMillis(), TimeUnit.MILLISECONDS);
            } else if (message.deliverAt() != null) {
                builder.deliverAt(message.deliverAt().toEpochMilli());
            }
            MessageId id = builder.sendAsync().get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            LOG.debug("Sent message to {} as {}", message.topic(), id);
            return new SendResult(message.topic(), id.toString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PulsarDeliveryException(
                    "Interrupted while sending a message to topic '%s'".formatted(message.topic()), e);
        } catch (TimeoutException e) {
            throw new PulsarDeliveryException(
                    "No acknowledgement for a message to topic '%s' within %s ms (it may still be persisted)"
                            .formatted(message.topic(), timeout.toMillis()),
                    e);
        } catch (ExecutionException e) {
            throw new PulsarDeliveryException(
                    "Sending a message to topic '%s' failed: %s"
                            .formatted(message.topic(), e.getCause().getMessage()),
                    e.getCause());
        } catch (PulsarClientException | RuntimeException e) {
            throw new PulsarDeliveryException(
                    "Sending a message to topic '%s' failed: %s".formatted(message.topic(), e.getMessage()), e);
        }
    }

    private Producer<byte[]> producer(String topic) throws PulsarClientException {
        Producer<byte[]> existing = producers.get(topic);
        if (existing != null) {
            return existing;
        }
        if (closed) {
            throw new PulsarClientException.AlreadyClosedException("The Pulsar sender is closed");
        }
        synchronized (creationLocks.computeIfAbsent(topic, t -> new Object())) {
            existing = producers.get(topic);
            if (existing == null) {
                existing = client.newProducer(Schema.BYTES)
                        .loadConf(producerConfig)
                        .topic(topic)
                        .create();
                producers.put(topic, existing);
                if (closed) {
                    // close() ran while this producer was being created and may have missed it
                    producers.remove(topic, existing);
                    existing.close();
                    throw new PulsarClientException.AlreadyClosedException("The Pulsar sender is closed");
                }
            }
            return existing;
        }
    }

    /**
     * Drains the after-commit sender threads (bounded by their shutdown timeout; a message still unsent after that is
     * reported to the failure handler), then closes the producers and, if the sender created it, the client.
     */
    @Override
    public void close() {
        try {
            // first: the queued sends still need the producers and the client
            dispatcher.close();
        } finally {
            closeProducersAndClient();
        }
    }

    private void closeProducersAndClient() {
        closed = true;
        producers.values().forEach(producer -> {
            try {
                producer.close();
            } catch (PulsarClientException e) {
                LOG.warn("Closing a Pulsar producer failed", e);
            }
        });
        producers.clear();
        if (ownsClient) {
            closeQuietly(client);
        }
    }

    private static void closeQuietly(PulsarClient client) {
        try {
            client.close();
        } catch (PulsarClientException e) {
            LOG.warn("Closing the Pulsar client failed", e);
        }
    }
}
