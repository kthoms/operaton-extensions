/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kafka.producer;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sends records to Kafka. Owns one {@link KafkaProducer}.
 *
 * <p>Thread-safe: a single instance is shared by every thread of the engine (job executor, API callers), as the
 * Kafka producer itself is thread-safe. Keys and values are sent as raw bytes; the serializers cannot be configured.
 *
 * <p><b>Delivery semantics.</b> {@link #sendAfterCommit(OutboundMessage)} registers the send as a transaction
 * listener on {@code COMMITTED}: nothing is sent when the transaction rolls back, and a record is only sent for a
 * state that is durable in the engine database. The listener only queues the send on the bounded sender threads of
 * an {@link AfterCommitDispatcher} and returns: the engine fires {@code COMMITTED} before it closes the command's
 * database connection, so a send inside the listener (it waits for the acknowledgement up to the timeout) would hold
 * that connection and the job thread for as long as the broker is down. The commit and the send are not atomic: if
 * the JVM dies between them, or the broker is unavailable, the record is lost (reported to the {@link
 * DeliveryFailureHandler}); if the acknowledgement times out the record may still arrive. Records of one transaction
 * are queued in order, and sent in order when the dispatcher has a single thread; with several threads the order of
 * the sends is not defined. Use an outbox table when that is not acceptable.
 *
 * <p>{@link #close()} drains the queued sends (bounded by the dispatcher's shutdown timeout) before it closes the
 * producer.
 */
public final class KafkaRecordSender implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(KafkaRecordSender.class);

    /** Default wait for the broker's acknowledgement. */
    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(30);

    private final Producer<byte[], byte[]> producer;
    private final Duration defaultTimeout;
    private final DeliveryFailureHandler failureHandler;
    private final AfterCommitDispatcher dispatcher;

    /**
     * Creates the producer, with an {@link AfterCommitDispatcher} with the defaults.
     *
     * @param producerProperties Kafka producer properties ({@code bootstrap.servers} is required); serializers are
     *     forced to byte arrays
     * @param defaultTimeout the acknowledgement timeout for messages without their own
     * @param failureHandler called when an after-commit send fails
     * @throws IllegalArgumentException when {@code bootstrap.servers} is missing
     * @throws org.apache.kafka.common.KafkaException when the producer configuration is invalid
     */
    public KafkaRecordSender(
            Map<String, ?> producerProperties, Duration defaultTimeout, DeliveryFailureHandler failureHandler) {
        this(producerProperties, defaultTimeout, failureHandler, new AfterCommitDispatcher());
    }

    /**
     * Creates the producer.
     *
     * @param dispatcher the sender threads of after-commit sends; owned by this sender from now on (closed by {@link
     *     #close()}, also when the producer cannot be created)
     * @see #KafkaRecordSender(Map, Duration, DeliveryFailureHandler)
     */
    public KafkaRecordSender(
            Map<String, ?> producerProperties,
            Duration defaultTimeout,
            DeliveryFailureHandler failureHandler,
            AfterCommitDispatcher dispatcher) {
        this(
                createProducer(producerProperties, defaultTimeout, dispatcher),
                defaultTimeout,
                failureHandler,
                dispatcher);
    }

    /** For tests and custom producers; with an {@link AfterCommitDispatcher} with the defaults. */
    public KafkaRecordSender(
            Producer<byte[], byte[]> producer, Duration defaultTimeout, DeliveryFailureHandler failureHandler) {
        this(producer, defaultTimeout, failureHandler, new AfterCommitDispatcher());
    }

    /**
     * For tests and custom producers.
     *
     * @param dispatcher the sender threads of after-commit sends; owned by this sender from now on
     */
    public KafkaRecordSender(
            Producer<byte[], byte[]> producer,
            Duration defaultTimeout,
            DeliveryFailureHandler failureHandler,
            AfterCommitDispatcher dispatcher) {
        this.producer = Objects.requireNonNull(producer, "producer");
        this.defaultTimeout = Objects.requireNonNull(defaultTimeout, "defaultTimeout");
        this.failureHandler = Objects.requireNonNull(failureHandler, "failureHandler");
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher");
    }

    private static Producer<byte[], byte[]> createProducer(
            Map<String, ?> properties, Duration timeout, AfterCommitDispatcher dispatcher) {
        Objects.requireNonNull(dispatcher, "dispatcher");
        try {
            Objects.requireNonNull(properties, "producerProperties");
            Object bootstrap = properties.get(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG);
            if (bootstrap == null || bootstrap.toString().isBlank()) {
                throw new IllegalArgumentException(
                        "Kafka producer property '%s' is required".formatted(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG));
            }
            Map<String, Object> config = new HashMap<>(properties);
            config.putIfAbsent(ProducerConfig.CLIENT_ID_CONFIG, "operaton-kafka-producer");
            config.putIfAbsent(ProducerConfig.ACKS_CONFIG, "all");
            config.putIfAbsent(ProducerConfig.MAX_BLOCK_MS_CONFIG, timeout.toMillis());
            config.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, ByteArraySerializer.class.getName());
            config.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, ByteArraySerializer.class.getName());
            return new KafkaProducer<>(config);
        } catch (RuntimeException e) {
            // the dispatcher is owned by the sender that is not going to exist
            dispatcher.close();
            throw e;
        }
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
        // The engine fires COMMITTED before it closes the command's database connection: a send that waits for the
        // broker in here would hold that connection (and the job thread) for as long as the broker is down. Only hand
        // the send over to the bounded sender threads and return.
        AfterCommitBatch.add(
                commandContext,
                new AfterCommitSend(message).description(),
                () -> {
                    try {
                        dispatcher.submit(new AfterCommitSend(message));
                    } catch (RejectedExecutionException e) {
                        failureHandler.onRejected(
                                message,
                                new KafkaDeliveryException(
                                        "A record for topic '%s' was not queued for sending: the after-commit queue is full or closed"
                                                .formatted(message.topic()),
                                        e));
                    }
                },
                reason -> failureHandler.onRejected(message, new KafkaDeliveryException(reason.getMessage(), reason)));
    }

    /** One queued after-commit send; carries what is needed to report it when it cannot be sent. */
    private final class AfterCommitSend implements AfterCommitDispatcher.Task {
        private final OutboundMessage message;

        AfterCommitSend(OutboundMessage message) {
            this.message = message;
        }

        @Override
        public void run() {
            try {
                sendNow(message);
            } catch (KafkaDeliveryException e) {
                report(e);
            }
        }

        @Override
        public String description() {
            return "Record for topic '%s' (partition %s)"
                    .formatted(message.topic(), message.partition() == null ? "any" : message.partition());
        }

        @Override
        public void onAbandoned(RuntimeException reason) {
            report(new KafkaDeliveryException(reason.getMessage(), reason));
        }

        private void report(KafkaDeliveryException failure) {
            try {
                failureHandler.onFailure(message, failure);
            } catch (RuntimeException | Error handlerFailure) {
                if (handlerFailure instanceof VirtualMachineError vme) {
                    // rethrown, not swallowed: on the abandon path the dispatcher logs it and close() rethrows it
                    // after the last abandoned message; on a sender thread the uncaught-exception handler prints it
                    throw vme;
                }
                // nobody is waiting on a sender thread: the failure of the handler itself must still be visible
                handlerFailure.addSuppressed(failure);
                LOG.error(
                        "The Kafka failure handler failed for the record to topic '{}'",
                        message.topic(),
                        handlerFailure);
            }
        }
    }

    private static IllegalStateException noCommand(OutboundMessage message, Throwable cause) {
        return new IllegalStateException(
                "Cannot send to topic '%s' after commit: no engine command is active".formatted(message.topic()),
                cause);
    }

    /**
     * Sends the record now and waits for the acknowledgement. Not transactional: a rollback of the current engine
     * transaction does not recall the record.
     *
     * @throws KafkaDeliveryException on a send error, interruption or timeout
     */
    public SendResult sendNow(OutboundMessage message) {
        Objects.requireNonNull(message, "message");
        Duration timeout = message.timeout() != null ? message.timeout() : defaultTimeout;
        List<Header> headers = new ArrayList<>(message.headers().size());
        for (MessageHeader header : message.headers()) {
            headers.add(new RecordHeader(header.name(), header.value()));
        }
        ProducerRecord<byte[], byte[]> record = new ProducerRecord<>(
                message.topic(), message.partition(), null, message.key(), message.value(), headers);
        try {
            RecordMetadata metadata = producer.send(record).get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            LOG.debug("Sent record to {}-{} at offset {}", metadata.topic(), metadata.partition(), metadata.offset());
            return new SendResult(metadata.topic(), metadata.partition(), metadata.offset(), metadata.timestamp());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new KafkaDeliveryException(
                    "Interrupted while sending a record to topic '%s'".formatted(message.topic()), e);
        } catch (TimeoutException e) {
            throw new KafkaDeliveryException(
                    "No acknowledgement for a record to topic '%s' within %s ms (it may still be delivered)"
                            .formatted(message.topic(), timeout.toMillis()),
                    e);
        } catch (ExecutionException e) {
            throw new KafkaDeliveryException(
                    "Sending a record to topic '%s' failed: %s"
                            .formatted(message.topic(), e.getCause().getMessage()),
                    e.getCause());
        } catch (RuntimeException e) {
            throw new KafkaDeliveryException(
                    "Sending a record to topic '%s' failed: %s".formatted(message.topic(), e.getMessage()), e);
        }
    }

    /** The sender threads of after-commit sends: for status and tests. */
    public AfterCommitDispatcher dispatcher() {
        return dispatcher;
    }

    /**
     * Sends the queued after-commit records (at most the dispatcher's shutdown timeout; the rest is reported to the
     * failure handler), then flushes outstanding records and closes the producer.
     */
    @Override
    public void close() {
        try {
            dispatcher.close();
        } catch (RuntimeException | Error primary) {
            // the resources are released whatever the drain threw; a failure of that does not hide the first one
            try {
                producer.close(Duration.ofSeconds(10));
            } catch (RuntimeException | Error secondary) {
                primary.addSuppressed(secondary);
            }
            throw primary;
        }
        producer.close(Duration.ofSeconds(10));
    }
}
