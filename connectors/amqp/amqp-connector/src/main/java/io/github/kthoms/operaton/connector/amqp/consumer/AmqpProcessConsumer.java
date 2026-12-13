/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp.consumer;

import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Delivery;
import com.rabbitmq.client.ShutdownSignalException;
import io.github.kthoms.operaton.connector.amqp.broker.AmqpBroker;
import io.github.kthoms.operaton.connector.amqp.internal.LongText;
import io.github.kthoms.operaton.connector.amqp.internal.Values;
import io.github.kthoms.operaton.connector.amqp.publisher.AmqpDeliveryException;
import io.github.kthoms.operaton.connector.amqp.publisher.OutboundMessage;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Consumes the queue of one {@link AmqpSubscription} and applies each message to the engine (start a process,
 * correlate a message).
 *
 * <p>Threading: {@code concurrency} channels, each with one consumer; the broker's client delivers the messages of a
 * channel one at a time and in order, so a message is handled by exactly one thread. The instance is thread-safe for
 * {@link #start()}, {@link #close()} and the status methods.
 *
 * <p>Messages are acknowledged manually after the engine call: {@code basic.ack} only when the engine call succeeded
 * (or the message was dead-lettered as poison). An engine failure is retried in place with exponential back-off
 * while the message stays unacknowledged; after {@code maxAttempts} the message is poison: published to the
 * dead-letter exchange with {@code x-dlt-*} headers and then acknowledged, or rejected without requeue. When the
 * dead-letter publish fails the message is requeued. A lost connection redelivers every unacknowledged message, so
 * processing is at-least-once: make starts idempotent (business key) and correlation tolerant. The connection and the
 * consumers recover automatically.
 *
 * <p>Shutdown ({@link #close()}): the consumers are cancelled, messages in progress finish and are acknowledged,
 * prefetched messages that were not started are requeued, the channels are closed.
 */
public final class AmqpProcessConsumer implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(AmqpProcessConsumer.class);

    /** Default time {@link #close()} waits for the messages in progress. */
    public static final Duration DEFAULT_SHUTDOWN_TIMEOUT = Duration.ofSeconds(15);

    /** Header names added to a dead-lettered message. */
    public static final String DLT_REASON = "x-dlt-reason";

    public static final String DLT_SUBSCRIPTION = "x-dlt-subscription";
    public static final String DLT_ORIGINAL_QUEUE = "x-dlt-original-queue";
    public static final String DLT_ORIGINAL_EXCHANGE = "x-dlt-original-exchange";
    public static final String DLT_ORIGINAL_ROUTING_KEY = "x-dlt-original-routing-key";

    private final AmqpSubscription subscription;
    private final AmqpBroker broker;
    private final MessageHandler handler;
    private final Duration shutdownTimeout;
    private final List<Worker> workers = new CopyOnWriteArrayList<>();
    private boolean started;
    private boolean closed;

    private AmqpProcessConsumer(
            AmqpSubscription subscription,
            AmqpBroker broker,
            RuntimeService runtimeService,
            int stringVariableLimit,
            ProcessEngineConfigurationImpl engineConfiguration,
            Duration shutdownTimeout) {
        this.subscription = subscription;
        this.broker = broker;
        this.handler = new MessageHandler(subscription, runtimeService, stringVariableLimit, engineConfiguration);
        this.shutdownTimeout = shutdownTimeout;
    }

    /**
     * Creates the consumer with the default {@code string-variable-limit} (2000) and no engine configuration: a mapped
     * text over the limit is poison, because without the configuration the consumer cannot tell that the engine can
     * store a JSON object value. Use the overload with the limit and the configuration for that.
     */
    public static AmqpProcessConsumer create(
            AmqpSubscription subscription, AmqpBroker broker, RuntimeService runtimeService, Duration shutdownTimeout) {
        return create(
                subscription, broker, runtimeService, LongText.DEFAULT_STRING_VARIABLE_LIMIT, null, shutdownTimeout);
    }

    /**
     * Creates the consumer; nothing is started yet.
     *
     * @param subscription the subscription
     * @param broker the broker the subscription consumes from; also used to publish dead letters
     * @param runtimeService the engine's runtime service
     * @param stringVariableLimit the longest mapped text stored as a string variable, 1 to 4000; a longer one is stored
     *     as a JSON object value (needs Spin JSON in the engine)
     * @param engineConfiguration the configuration of that engine, which says whether it can store a JSON object value
     * @param shutdownTimeout how long {@link #close()} waits for the messages in progress
     */
    public static AmqpProcessConsumer create(
            AmqpSubscription subscription,
            AmqpBroker broker,
            RuntimeService runtimeService,
            int stringVariableLimit,
            ProcessEngineConfigurationImpl engineConfiguration,
            Duration shutdownTimeout) {
        Objects.requireNonNull(subscription, "subscription");
        Objects.requireNonNull(broker, "broker");
        Objects.requireNonNull(runtimeService, "runtimeService");
        Objects.requireNonNull(shutdownTimeout, "shutdownTimeout");
        return new AmqpProcessConsumer(
                subscription, broker, runtimeService, stringVariableLimit, engineConfiguration, shutdownTimeout);
    }

    public AmqpSubscription subscription() {
        return subscription;
    }

    /**
     * Declares or verifies the topology and starts the consumers.
     *
     * @throws IllegalStateException when already started or closed, or when the queue does not exist (and is not
     *     declared) or the declaration conflicts with the broker
     * @throws io.github.kthoms.operaton.connector.amqp.broker.AmqpConnectionException when the broker is unreachable
     */
    public synchronized void start() {
        if (started || closed) {
            throw new IllegalStateException(
                    "AMQP subscription '%s' is already started or closed".formatted(subscription.name()));
        }
        // a correlating subscription needs a non-public engine method: an engine without it fails here, not per message
        handler.verifyEngine();
        try {
            for (int i = 0; i < subscription.concurrency(); i++) {
                Worker worker = new Worker(i);
                workers.add(worker);
                worker.open();
                if (i == 0) {
                    // declared on a channel that stays open: the client replays the declarations on recovery
                    declareTopology(worker.channel);
                }
                worker.consume();
            }
        } catch (IOException | RuntimeException e) {
            workers.forEach(Worker::abort);
            workers.clear();
            if (e instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new IllegalStateException(
                    "AMQP subscription '%s': cannot start consuming queue '%s': %s"
                            .formatted(subscription.name(), subscription.queue(), e.getMessage()),
                    e);
        }
        started = true;
        LOG.info(
                "AMQP subscription '{}' started: queue '{}' on broker {}, {} consumer(s), prefetch {}",
                subscription.name(),
                subscription.queue(),
                broker.config().describe(),
                workers.size(),
                subscription.prefetch());
    }

    private void declareTopology(Channel channel) {
        try {
            if (subscription.declareQueue()) {
                channel.queueDeclare(subscription.queue(), true, false, false, subscription.queueArguments());
                if (subscription.onPoison() == PoisonHandling.DEAD_LETTER
                        && subscription.deadLetterExchange().isEmpty()) {
                    channel.queueDeclare(subscription.deadLetterRoutingKey(), true, false, false, null);
                }
            } else {
                channel.queueDeclarePassive(subscription.queue());
            }
            for (AmqpSubscription.Binding binding : subscription.bindings()) {
                if (binding.exchangeType() != null) {
                    channel.exchangeDeclare(binding.exchange(), binding.exchangeType(), true);
                }
                channel.queueBind(subscription.queue(), binding.exchange(), binding.routingKey());
            }
        } catch (IOException e) {
            throw new IllegalStateException(
                    "AMQP subscription '%s': cannot %s queue '%s' on broker %s: %s"
                            .formatted(
                                    subscription.name(),
                                    subscription.declareQueue() ? "declare or bind" : "find or bind",
                                    subscription.queue(),
                                    broker.config().describe(),
                                    rootMessage(e)),
                    e);
        }
    }

    private static String rootMessage(Throwable e) {
        Throwable cause = e;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause.getMessage();
    }

    /** Whether at least one consumer channel is open (it reopens by itself while the connection recovers). */
    public boolean isRunning() {
        return workers.stream().anyMatch(Worker::isOpen);
    }

    /** The unrecoverable errors that stopped consumers (also logged at ERROR). */
    public List<Throwable> failures() {
        List<Throwable> failures = new ArrayList<>();
        for (Worker worker : workers) {
            if (worker.failure != null) {
                failures.add(worker.failure);
            }
        }
        return failures;
    }

    /** Stops the consumers gracefully, see the class documentation. Idempotent. */
    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        workers.forEach(Worker::requestStop);
        long deadline = System.nanoTime() + shutdownTimeout.toNanos();
        for (Worker worker : workers) {
            if (!worker.awaitIdle(deadline)) {
                LOG.warn(
                        "AMQP subscription '{}': consumer {} still processes a message after {}; closing its channel,"
                                + " the message is redelivered",
                        subscription.name(),
                        worker.index,
                        shutdownTimeout);
            }
            worker.closeChannel();
        }
        if (started) {
            LOG.info("AMQP subscription '{}' stopped", subscription.name());
        }
    }

    private static void closeQuietly(Channel channel) {
        try {
            if (channel.isOpen()) {
                channel.close();
            }
        } catch (IOException | TimeoutException | ShutdownSignalException e) {
            LOG.debug("Closing an AMQP channel failed: {}", e.toString());
        }
    }

    private enum Settlement {
        ACK,
        REQUEUE,
        REJECT
    }

    /** One consumer channel. */
    private final class Worker {
        final int index;
        final Object lock = new Object();
        final CountDownLatch stopSignal = new CountDownLatch(1);
        Channel channel;
        String consumerTag;
        int inFlight;
        boolean stopping;
        volatile Throwable failure;
        volatile boolean consuming;

        Worker(int index) {
            this.index = index;
        }

        void open() {
            channel = broker.openChannel();
            channel.addShutdownListener(cause -> {
                if (consuming && !cause.isInitiatedByApplication()) {
                    LOG.warn(
                            "AMQP subscription '{}': consumer {} channel closed: {}",
                            subscription.name(),
                            index,
                            cause.getMessage());
                    if (cause.getReason() instanceof AMQP.Channel.Close) {
                        failure = cause;
                        LOG.error(
                                "AMQP subscription '{}': consumer {} stopped, the broker closed its channel with an error",
                                subscription.name(),
                                index,
                                cause);
                    }
                }
            });
        }

        void consume() throws IOException {
            channel.basicQos(subscription.prefetch());
            consumerTag = channel.basicConsume(
                    subscription.queue(),
                    false,
                    subscription.name() + "-" + index,
                    (tag, delivery) -> onDelivery(delivery),
                    tag -> {
                        failure = new IllegalStateException(
                                "the broker cancelled the consumer of queue '%s' (queue deleted?)"
                                        .formatted(subscription.queue()));
                        LOG.error(
                                "AMQP subscription '{}': consumer {} cancelled by the broker, queue '{}' was deleted or became unavailable",
                                subscription.name(),
                                index,
                                subscription.queue());
                    });
            consuming = true;
        }

        boolean isOpen() {
            return channel != null && channel.isOpen();
        }

        void abort() {
            if (channel != null) {
                closeQuietly(channel);
            }
        }

        void requestStop() {
            synchronized (lock) {
                stopping = true;
            }
            stopSignal.countDown();
            if (channel != null && channel.isOpen()) {
                try {
                    channel.basicCancel(consumerTag);
                } catch (IOException | ShutdownSignalException e) {
                    LOG.warn(
                            "AMQP subscription '{}': cancelling consumer {} failed: {}",
                            subscription.name(),
                            index,
                            e.toString());
                }
            }
        }

        boolean awaitIdle(long deadlineNanos) {
            synchronized (lock) {
                while (inFlight > 0) {
                    long remaining = deadlineNanos - System.nanoTime();
                    if (remaining <= 0) {
                        return false;
                    }
                    try {
                        TimeUnit.NANOSECONDS.timedWait(lock, remaining);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return false;
                    }
                }
                return true;
            }
        }

        void closeChannel() {
            if (channel != null) {
                closeQuietly(channel);
            }
        }

        private void onDelivery(Delivery delivery) {
            boolean accepted;
            synchronized (lock) {
                accepted = !stopping;
                if (accepted) {
                    inFlight++;
                }
            }
            if (!accepted) {
                settle(delivery, Settlement.REQUEUE);
                return;
            }
            try {
                Settlement settlement;
                try {
                    settlement = process(delivery);
                } catch (RuntimeException e) {
                    LOG.error(
                            "AMQP subscription '{}': unexpected error handling a message from queue '{}'; requeued",
                            subscription.name(),
                            subscription.queue(),
                            e);
                    waitBackoff(subscription.initialBackoff());
                    settlement = Settlement.REQUEUE;
                }
                settle(delivery, settlement);
            } finally {
                synchronized (lock) {
                    inFlight--;
                    lock.notifyAll();
                }
            }
        }

        private Settlement process(Delivery delivery) {
            InboundMessage message;
            try {
                message = decode(delivery);
            } catch (DecodingException e) {
                return poison(delivery, e);
            }
            int attempt = 1;
            while (true) {
                try {
                    handler.handle(message);
                    return Settlement.ACK;
                } catch (MappingException e) {
                    return poison(delivery, e);
                } catch (RuntimeException e) {
                    if (attempt >= subscription.maxAttempts()) {
                        return poison(
                                delivery,
                                new IllegalStateException(
                                        "the engine call failed %d times, last: %s".formatted(attempt, e), e));
                    }
                    Duration backoff = subscription.backoffAfter(attempt);
                    LOG.warn(
                            "AMQP subscription '{}': message from {} failed in the engine (attempt {} of {}), not"
                                    + " acknowledged, retrying in {}: {}",
                            subscription.name(),
                            message.describe(),
                            attempt,
                            subscription.maxAttempts(),
                            backoff,
                            e.toString());
                    if (waitBackoff(backoff)) {
                        return Settlement.REQUEUE;
                    }
                    attempt++;
                }
            }
        }

        /** Sleeps; returns {@code true} when the consumer is stopping (or interrupted) and the wait was cut short. */
        private boolean waitBackoff(Duration backoff) {
            try {
                return stopSignal.await(backoff.toMillis(), TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return true;
            }
        }

        private InboundMessage decode(Delivery delivery) {
            AMQP.BasicProperties props = delivery.getProperties();
            String body;
            try {
                body = Values.decodeUtf8(delivery.getBody());
            } catch (IllegalArgumentException e) {
                throw new DecodingException(
                        "message from %s: the body is not valid UTF-8 text".formatted(describe(delivery)), e);
            }
            Map<String, String> headers = new LinkedHashMap<>();
            if (props.getHeaders() != null) {
                props.getHeaders().forEach((name, value) -> {
                    if (value != null) {
                        headers.put(name, value.toString());
                    }
                });
            }
            Date timestamp = props.getTimestamp();
            return new InboundMessage(
                    subscription.queue(),
                    delivery.getEnvelope().getExchange(),
                    delivery.getEnvelope().getRoutingKey(),
                    delivery.getEnvelope().isRedeliver(),
                    props.getMessageId(),
                    props.getCorrelationId(),
                    props.getContentType(),
                    timestamp == null ? null : timestamp.getTime(),
                    headers,
                    body);
        }

        private String describe(Delivery delivery) {
            return "%s (exchange '%s', routing key '%s'%s)"
                    .formatted(
                            subscription.queue(),
                            delivery.getEnvelope().getExchange(),
                            delivery.getEnvelope().getRoutingKey(),
                            delivery.getProperties().getMessageId() == null
                                    ? ""
                                    : ", message-id " + delivery.getProperties().getMessageId());
        }

        private Settlement poison(Delivery delivery, RuntimeException reason) {
            String where = describe(delivery);
            if (subscription.onPoison() == PoisonHandling.REJECT) {
                LOG.error(
                        "AMQP subscription '{}': message from {} is poison and rejected without requeue: {}",
                        subscription.name(),
                        where,
                        reason.toString());
                return Settlement.REJECT;
            }
            AMQP.BasicProperties props = delivery.getProperties();
            OutboundMessage.Builder dead = OutboundMessage.builder()
                    .exchange(subscription.deadLetterExchange())
                    .routingKey(subscription.deadLetterRoutingKey())
                    .body(delivery.getBody())
                    .contentType(props.getContentType())
                    .messageId(props.getMessageId())
                    .correlationId(props.getCorrelationId());
            if (props.getHeaders() != null) {
                dead.headers(props.getHeaders());
            }
            dead.header(DLT_REASON, reason.toString())
                    .header(DLT_SUBSCRIPTION, subscription.name())
                    .header(DLT_ORIGINAL_QUEUE, subscription.queue())
                    .header(DLT_ORIGINAL_EXCHANGE, delivery.getEnvelope().getExchange())
                    .header(DLT_ORIGINAL_ROUTING_KEY, delivery.getEnvelope().getRoutingKey());
            try {
                broker.publisher().sendNow(dead.build());
            } catch (AmqpDeliveryException | IllegalStateException e) {
                LOG.error(
                        "AMQP subscription '{}': message from {} is poison ({}) but could not be published to the dead-letter exchange '{}' with routing key '{}'; requeued",
                        subscription.name(),
                        where,
                        reason.toString(),
                        subscription.deadLetterExchange(),
                        subscription.deadLetterRoutingKey(),
                        e);
                waitBackoff(subscription.initialBackoff());
                return Settlement.REQUEUE;
            }
            LOG.error(
                    "AMQP subscription '{}': message from {} dead-lettered to exchange '{}' with routing key '{}': {}",
                    subscription.name(),
                    where,
                    subscription.deadLetterExchange(),
                    subscription.deadLetterRoutingKey(),
                    reason.toString());
            return Settlement.ACK;
        }

        private void settle(Delivery delivery, Settlement settlement) {
            long tag = delivery.getEnvelope().getDeliveryTag();
            try {
                switch (settlement) {
                    case ACK -> channel.basicAck(tag, false);
                    case REQUEUE -> channel.basicNack(tag, false, true);
                    case REJECT -> channel.basicNack(tag, false, false);
                }
            } catch (IOException | ShutdownSignalException e) {
                LOG.warn(
                        "AMQP subscription '{}': could not {} the message from {} (the connection is down); the broker redelivers it",
                        subscription.name(),
                        settlement,
                        describe(delivery),
                        e);
            }
        }
    }

    /** The message's body is not text. */
    private static final class DecodingException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        DecodingException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
