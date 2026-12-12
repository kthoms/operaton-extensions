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
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.pulsar.client.api.MessageId;
import org.apache.pulsar.client.api.Producer;
import org.apache.pulsar.client.api.PulsarClient;
import org.apache.pulsar.client.api.PulsarClientException;
import org.apache.pulsar.client.api.Schema;
import org.apache.pulsar.client.api.TypedMessageBuilder;
import org.apache.pulsar.client.impl.conf.ProducerConfigurationData;
import org.operaton.bpm.engine.impl.cfg.TransactionState;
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
 * state that is durable in the engine database. The send is synchronous and waits for the broker's acknowledgement up
 * to the timeout. The commit and the send are not atomic: if the JVM dies between them, or the broker is unavailable,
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
     * @param failureHandler called when an after-commit send fails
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
        Objects.requireNonNull(defaultTimeout, "defaultTimeout");
        PulsarClient client;
        try {
            client = ClientSettings.createClient(serviceUrl, authToken, clientProperties, defaultTimeout.toMillis());
        } catch (PulsarClientException e) {
            throw new PulsarDeliveryException("Cannot create the Pulsar client for " + Values.redactUrl(serviceUrl), e);
        }
        return new PulsarMessageSender(client, true, producerProperties, defaultTimeout, failureHandler);
    }

    /**
     * Creates the sender on an existing client, which stays open when the sender is closed.
     *
     * @throws IllegalArgumentException for an unknown producer property
     */
    public PulsarMessageSender(
            PulsarClient client,
            Map<String, ?> producerProperties,
            Duration defaultTimeout,
            DeliveryFailureHandler failureHandler) {
        this(client, false, producerProperties, defaultTimeout, failureHandler);
    }

    private PulsarMessageSender(
            PulsarClient client,
            boolean ownsClient,
            Map<String, ?> producerProperties,
            Duration defaultTimeout,
            DeliveryFailureHandler failureHandler) {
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
        commandContext.getTransactionContext().addTransactionListener(TransactionState.COMMITTED, ctx -> {
            try {
                sendNow(message);
            } catch (PulsarDeliveryException e) {
                failureHandler.onFailure(message, e);
            }
        });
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

    /** Closes the producers and, if the sender created it, the client. */
    @Override
    public void close() {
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
