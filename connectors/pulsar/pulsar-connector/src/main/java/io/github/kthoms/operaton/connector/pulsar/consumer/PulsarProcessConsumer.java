/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar.consumer;

import io.github.kthoms.operaton.connector.pulsar.internal.ClientSettings;
import io.github.kthoms.operaton.connector.pulsar.internal.LongText;
import io.github.kthoms.operaton.connector.pulsar.internal.Values;
import io.github.kthoms.operaton.connector.pulsar.producer.OutboundMessage;
import io.github.kthoms.operaton.connector.pulsar.producer.PulsarDeliveryException;
import io.github.kthoms.operaton.connector.pulsar.producer.PulsarMessageSender;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import org.apache.pulsar.client.api.Consumer;
import org.apache.pulsar.client.api.ConsumerBuilder;
import org.apache.pulsar.client.api.Message;
import org.apache.pulsar.client.api.PulsarClient;
import org.apache.pulsar.client.api.PulsarClientException;
import org.apache.pulsar.client.api.Schema;
import org.apache.pulsar.client.impl.conf.ConsumerConfigurationData;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Consumes the topics of one {@link InboundSubscription} and applies each message to the engine (start a process,
 * correlate a message).
 *
 * <p>Threading: {@code concurrency} worker threads, each with its own Pulsar {@link Consumer} on the subscription; a
 * message is handled by exactly one thread. The instance itself is thread-safe for {@link #start()}, {@link #close()}
 * and the status methods.
 *
 * <p><b>Acknowledgement.</b> A message is acknowledged (synchronously) only after the engine call succeeded, or after
 * the message was dead-lettered or skipped as poison. When the engine call fails the message is negatively
 * acknowledged: the broker redelivers it after the subscription's retry backoff (to this or another consumer of the
 * subscription). The attempts are counted per message id in this JVM and by the broker's redelivery count, whichever
 * is higher; after {@code maxAttempts} failed deliveries the message is poison. This yields at-least-once processing:
 * a crash after the engine call and before the acknowledgement processes the message again. A redelivered message
 * can overtake later messages (also on failover subscriptions): ordering is not preserved across a failure.
 *
 * <p><b>Attempt counting.</b> The count of a message is the higher of the worker's in-memory count per message id
 * and the broker's redelivery count plus one. The in-memory count is lost on a restart of the JVM, is not shared
 * between workers or JVMs, and is the only one that is guaranteed on {@code FAILOVER} and {@code EXCLUSIVE}
 * subscriptions (the broker's own tracking is documented for shared subscriptions; see the README), so with several
 * consumers on one subscription a message can be tried more than {@code maxAttempts} times in total.
 *
 * <p><b>Dead-lettering.</b> A poison message is published to the dead-letter topic (waiting for the broker's
 * acknowledgement) and only then acknowledged. A crash between the two, an acknowledgement that fails after the
 * publish (the message is then negatively acknowledged and handled again, so it can be dead-lettered twice or, when the
 * engine call now succeeds, processed after it was dead-lettered), or a shutdown that interrupts the publish after the
 * broker stored the message, leave a duplicate in the dead-letter topic. Consumers of that topic de-duplicate on the
 * {@value #DLT_ORIGINAL_MESSAGE_ID} property. If the publish itself fails the message is negatively acknowledged and not
 * run through the engine again by this worker.
 *
 * <p><b>Worker failure.</b> A worker that fails unrecoverably (an error from the client, a lost subscription) logs at
 * ERROR, closes its consumer and tries to subscribe again after the retry backoff, until it succeeds or the consumer is
 * closed. While it fails, {@link #failures()} is not empty and {@link #isHealthy()} is {@code false}.
 *
 * <p>Shutdown ({@link #close()}): the workers stop receiving, the message in progress finishes and is acknowledged,
 * the consumers close; unacknowledged messages are redelivered by the broker to the next consumer. The wait is at
 * least the dead-letter sender's timeout plus five seconds, so that a dead-letter publish in flight is not interrupted.
 */
public final class PulsarProcessConsumer implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(PulsarProcessConsumer.class);

    /** Default time {@link #close()} waits for the workers. */
    public static final Duration DEFAULT_SHUTDOWN_TIMEOUT = Duration.ofSeconds(15);

    /** Property names added to a dead-lettered message. */
    public static final String DLT_REASON = "x-dlt-reason";

    public static final String DLT_SUBSCRIPTION = "x-dlt-subscription";
    public static final String DLT_ORIGINAL_TOPIC = "x-dlt-original-topic";
    public static final String DLT_ORIGINAL_MESSAGE_ID = "x-dlt-original-message-id";

    /** The number of message ids whose failed attempts a worker remembers. */
    private static final int ATTEMPTS_REMEMBERED = 10_000;

    private final InboundSubscription subscription;
    private final PulsarClient client;
    private final MessageHandler handler;
    private final PulsarMessageSender deadLetterSender;
    private final Duration shutdownTimeout;
    private final List<Worker> workers = new CopyOnWriteArrayList<>();
    // start() and close() hold the monitor while they subscribe and while they wait for the workers; the status
    // calls only read these two flags and must not wait for them
    private volatile boolean started;
    private volatile boolean closed;

    private PulsarProcessConsumer(
            InboundSubscription subscription,
            PulsarClient client,
            MessageHandler handler,
            PulsarMessageSender deadLetterSender,
            Duration shutdownTimeout) {
        this.subscription = subscription;
        this.client = client;
        this.handler = handler;
        this.deadLetterSender = deadLetterSender;
        this.shutdownTimeout = shutdownTimeout;
    }

    /**
     * Creates the consumer; nothing is started yet.
     *
     * @param subscription the subscription
     * @param client the Pulsar client; it stays open when this consumer is closed
     * @param runtimeService the engine's runtime service
     * @param deadLetterSender required when the subscription dead-letters poison messages
     * @param shutdownTimeout how long {@link #close()} waits for the workers
     * @throws IllegalArgumentException for an invalid configuration
     */
    public static PulsarProcessConsumer create(
            InboundSubscription subscription,
            PulsarClient client,
            RuntimeService runtimeService,
            PulsarMessageSender deadLetterSender,
            Duration shutdownTimeout) {
        return create(
                subscription,
                client,
                runtimeService,
                deadLetterSender,
                shutdownTimeout,
                LongText.DEFAULT_STRING_VARIABLE_LIMIT,
                null);
    }

    /**
     * Creates the consumer; nothing is started yet. A text mapped to a variable that is longer than
     * {@code stringVariableLimit} is handed to the engine as a JSON object value (the message is never refused
     * for its length).
     *
     * @param stringVariableLimit the longest text stored as a string variable, 1 to 4000 (default 2000: the width
     *     of the engine's text column on Oracle; 4000 on the other databases)
     * @param configuration the engine's configuration, used to check that the engine has a JSON serializer (Spin
     *     JSON); with {@code null} a text over the limit is poison with an explanation
     * @throws IllegalArgumentException for an invalid configuration or a limit outside 1 to 4000
     */
    public static PulsarProcessConsumer create(
            InboundSubscription subscription,
            PulsarClient client,
            RuntimeService runtimeService,
            PulsarMessageSender deadLetterSender,
            Duration shutdownTimeout,
            int stringVariableLimit,
            ProcessEngineConfigurationImpl configuration) {
        Objects.requireNonNull(subscription, "subscription");
        Objects.requireNonNull(client, "client");
        Objects.requireNonNull(runtimeService, "runtimeService");
        Objects.requireNonNull(shutdownTimeout, "shutdownTimeout");
        if (subscription.onPoison() == PoisonHandling.DEAD_LETTER && deadLetterSender == null) {
            throw new IllegalArgumentException(
                    "Pulsar subscription '%s' dead-letters poison messages and needs a sender"
                            .formatted(subscription.name()));
        }
        ClientSettings.requireKnown(
                ConsumerConfigurationData.class,
                subscription.consumerProperties().keySet(),
                "consumer");
        return new PulsarProcessConsumer(
                subscription,
                client,
                new MessageHandler(subscription, runtimeService, stringVariableLimit, configuration),
                deadLetterSender,
                shutdownTimeout);
    }

    public InboundSubscription subscription() {
        return subscription;
    }

    /**
     * Subscribes and starts the worker threads.
     *
     * @throws IllegalStateException when already started or closed
     * @throws PulsarDeliveryException when a consumer cannot subscribe (broker unreachable, subscription type
     *     refused by the broker)
     */
    public synchronized void start() {
        if (started || closed) {
            throw new IllegalStateException(
                    "Pulsar subscription '%s' is already started or closed".formatted(subscription.name()));
        }
        // a correlating subscription needs a non-public engine method: an engine without it fails here, not per message
        handler.verifyEngine();
        try {
            for (int i = 0; i < subscription.concurrency(); i++) {
                workers.add(new Worker(i, subscribe(i)));
            }
        } catch (PulsarClientException | RuntimeException e) {
            workers.forEach(Worker::discard);
            workers.clear();
            if (e instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new PulsarDeliveryException(
                    "Pulsar subscription '%s' cannot subscribe to %s: %s"
                            .formatted(subscription.name(), subscription.topics(), e.getMessage()),
                    e);
        }
        started = true;
        workers.forEach(Worker::start);
        LOG.info(
                "Pulsar subscription '{}' started: topics {}, subscription '{}' ({}), {} consumer(s)",
                subscription.name(),
                subscription.topics(),
                subscription.subscriptionName(),
                subscription.kind(),
                workers.size());
    }

    private Consumer<byte[]> subscribe(int index) throws PulsarClientException {
        ConsumerBuilder<byte[]> builder = client.newConsumer(Schema.BYTES);
        if (!subscription.consumerProperties().isEmpty()) {
            builder.loadConf(new HashMap<String, Object>(subscription.consumerProperties()));
        }
        return builder.topics(subscription.topics())
                .subscriptionName(subscription.subscriptionName())
                .subscriptionType(subscription.kind().pulsarType())
                .subscriptionInitialPosition(subscription.initialPosition().pulsarPosition())
                .negativeAckRedeliveryDelay(subscription.retryBackoff().toMillis(), TimeUnit.MILLISECONDS)
                .consumerName("%s-%d".formatted(subscription.name(), index))
                .subscribe();
    }

    /** Whether at least one worker is alive. A worker stops by itself only on an unrecoverable error. */
    public boolean isRunning() {
        return workers.stream().anyMatch(w -> w.thread.isAlive());
    }

    /** Whether the consumer is started, not closed, and every worker runs without a current failure. */
    public boolean isHealthy() {
        return started && !closed && workers.stream().allMatch(w -> w.thread.isAlive() && w.failure == null);
    }

    /** The current failures of the workers; a worker that recovered no longer contributes. */
    public List<Throwable> failures() {
        List<Throwable> failures = new ArrayList<>();
        for (Worker worker : workers) {
            if (worker.failure != null) {
                failures.add(worker.failure);
            }
        }
        return failures;
    }

    /** Stops the workers gracefully, see the class documentation. Idempotent. */
    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        workers.forEach(Worker::requestStop);
        Duration wait = shutdownTimeout;
        if (deadLetterSender != null) {
            Duration publish = deadLetterSender.defaultTimeout().plusSeconds(5);
            wait = publish.compareTo(wait) > 0 ? publish : wait;
        }
        long deadline = System.nanoTime() + wait.toNanos();
        for (Worker worker : workers) {
            try {
                long remaining = Math.max(1, (deadline - System.nanoTime()) / 1_000_000);
                worker.thread.join(remaining);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            if (worker.thread.isAlive()) {
                LOG.warn(
                        "Pulsar subscription '{}': consumer {} did not stop within {}, interrupting",
                        subscription.name(),
                        worker.index,
                        wait);
                worker.thread.interrupt();
            }
        }
        if (started) {
            LOG.info("Pulsar subscription '{}' stopped", subscription.name());
        }
    }

    private enum Outcome {
        DONE,
        RETRY
    }

    /** One consumer thread; every field except the volatiles is touched only by that thread. */
    private final class Worker implements Runnable {
        final int index;
        volatile Consumer<byte[]> consumer;
        final Thread thread;
        volatile boolean stopping;
        volatile Throwable failure;
        final Map<String, Integer> attempts = new LinkedHashMap<>() {
            private static final long serialVersionUID = 1L;

            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Integer> eldest) {
                return size() > ATTEMPTS_REMEMBERED;
            }
        };

        /** Messages that are poison but could not be dead-lettered yet, by message id. */
        final Map<String, RuntimeException> poisoned = new LinkedHashMap<>() {
            private static final long serialVersionUID = 1L;

            @Override
            protected boolean removeEldestEntry(Map.Entry<String, RuntimeException> eldest) {
                return size() > ATTEMPTS_REMEMBERED;
            }
        };

        Worker(int index, Consumer<byte[]> consumer) {
            this.index = index;
            this.consumer = consumer;
            this.thread = new Thread(this, "operaton-pulsar-" + subscription.name() + "-" + index);
        }

        void start() {
            thread.start();
        }

        void discard() {
            close();
        }

        void requestStop() {
            stopping = true;
        }

        @Override
        public void run() {
            try {
                while (!stopping) {
                    try {
                        receiveLoop();
                    } catch (Throwable t) {
                        if (stopping) {
                            LOG.warn(
                                    "Pulsar subscription '{}': consumer {} was interrupted while stopping",
                                    subscription.name(),
                                    index,
                                    t);
                            break;
                        }
                        failure = t;
                        LOG.error(
                                "Pulsar subscription '{}': consumer {} failed, it subscribes again in {}",
                                subscription.name(),
                                index,
                                subscription.retryBackoff(),
                                t);
                        close();
                        resubscribe();
                    }
                }
            } finally {
                close();
            }
        }

        private void receiveLoop() throws PulsarClientException {
            long timeoutMillis = subscription.receiveTimeout().toMillis();
            while (!stopping) {
                Message<byte[]> message = consumer.receive((int) timeoutMillis, TimeUnit.MILLISECONDS);
                if (message != null) {
                    process(message);
                }
            }
        }

        /** Subscribes again, waiting the retry backoff before every attempt, until it works or the consumer stops. */
        private void resubscribe() {
            while (!stopping) {
                try {
                    Thread.sleep(subscription.retryBackoff().toMillis());
                    consumer = subscribe(index);
                    failure = null;
                    LOG.info("Pulsar subscription '{}': consumer {} subscribed again", subscription.name(), index);
                    return;
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    stopping = true;
                } catch (Throwable t) {
                    failure = t;
                    LOG.error(
                            "Pulsar subscription '{}': consumer {} cannot subscribe again, retrying in {}",
                            subscription.name(),
                            index,
                            subscription.retryBackoff(),
                            t);
                }
            }
        }

        private void close() {
            try {
                consumer.close();
            } catch (PulsarClientException e) {
                LOG.warn("Pulsar subscription '{}': closing consumer {} failed", subscription.name(), index, e);
            }
        }

        private void process(Message<byte[]> message) {
            String id = message.getMessageId().toString();
            Outcome outcome = decideOutcome(message, id);
            if (outcome == Outcome.DONE) {
                attempts.remove(id);
                poisoned.remove(id);
                acknowledge(message);
            } else {
                consumer.negativeAcknowledge(message);
            }
        }

        private Outcome decideOutcome(Message<byte[]> message, String id) {
            RuntimeException known = poisoned.get(id);
            if (known != null) {
                return poison(message, id, known);
            }
            try {
                handler.handle(decode(message));
                return Outcome.DONE;
            } catch (MappingException | DecodingException e) {
                return poison(message, id, e);
            } catch (RuntimeException e) {
                int count = Math.max(attempts.getOrDefault(id, 0) + 1, message.getRedeliveryCount() + 1);
                if (subscription.maxAttempts() > 0 && count >= subscription.maxAttempts()) {
                    return poison(message, id, e);
                }
                attempts.put(id, count);
                LOG.warn(
                        "Pulsar subscription '{}': message {} failed in the engine (attempt {}, broker redelivery count {}),"
                                + " negatively acknowledged, redelivery in {}: {}",
                        subscription.name(),
                        coordinates(message),
                        count,
                        message.getRedeliveryCount(),
                        subscription.retryBackoff(),
                        e.toString());
                return Outcome.RETRY;
            }
        }

        private InboundMessage decode(Message<byte[]> message) {
            try {
                return new InboundMessage(
                        message.getTopicName(),
                        message.getMessageId().toString(),
                        message.getPublishTime(),
                        message.getEventTime(),
                        message.getRedeliveryCount(),
                        message.hasKey() ? message.getKey() : null,
                        Values.decodeUtf8(message.getData()),
                        message.getProperties());
            } catch (IllegalArgumentException e) {
                throw new DecodingException(
                        "message %s: the payload is not valid UTF-8 text".formatted(coordinates(message)), e);
            }
        }

        private Outcome poison(Message<byte[]> message, String id, RuntimeException reason) {
            attempts.remove(id);
            String coordinates = coordinates(message);
            if (subscription.onPoison() == PoisonHandling.SKIP) {
                LOG.error(
                        "Pulsar subscription '{}': message {} skipped as poison: {}",
                        subscription.name(),
                        coordinates,
                        reason.toString());
                return Outcome.DONE;
            }
            OutboundMessage.Builder dead = OutboundMessage.builder(subscription.deadLetterTopic())
                    .value(message.getData())
                    .properties(message.getProperties());
            if (message.hasKey()) {
                dead.key(message.getKey());
            }
            dead.property(DLT_REASON, reasonText(reason))
                    .property(DLT_SUBSCRIPTION, subscription.name())
                    .property(DLT_ORIGINAL_TOPIC, message.getTopicName())
                    .property(DLT_ORIGINAL_MESSAGE_ID, id);
            try {
                deadLetterSender.sendNow(dead.build());
            } catch (PulsarDeliveryException e) {
                LOG.error(
                        "Pulsar subscription '{}': message {} is poison ({}) but could not be sent to the dead-letter topic '{}';"
                                + " it is negatively acknowledged, redelivery in {}",
                        subscription.name(),
                        coordinates,
                        reason.toString(),
                        subscription.deadLetterTopic(),
                        subscription.retryBackoff(),
                        e);
                poisoned.put(id, reason);
                return Outcome.RETRY;
            }
            LOG.error(
                    "Pulsar subscription '{}': message {} dead-lettered to '{}': {}",
                    subscription.name(),
                    coordinates,
                    subscription.deadLetterTopic(),
                    reason.toString());
            return Outcome.DONE;
        }

        /**
         * The dead-letter reason: for the extension's own mapping and decoding errors the class and message (they name
         * no payload content), for any other failure only the class, because engine messages can carry business keys
         * and variable values and the dead-letter topic may be readable by others than the source topic. The full
         * exception is in the log.
         */
        private String reasonText(RuntimeException reason) {
            String text = reason instanceof MappingException || reason instanceof DecodingException
                    ? reason.getClass().getSimpleName() + ": " + reason.getMessage()
                    : reason.getClass().getName();
            return text.length() > 300 ? text.substring(0, 300) + "..." : text;
        }

        /**
         * Acknowledges the message. When the acknowledgement fails the message is negatively acknowledged, so that the
         * broker redelivers it (the engine call has been made: the message is processed again).
         */
        private void acknowledge(Message<byte[]> message) {
            try {
                consumer.acknowledge(message);
            } catch (PulsarClientException e) {
                LOG.warn(
                        "Pulsar subscription '{}': acknowledging message {} failed, negatively acknowledging it; it will be"
                                + " processed again",
                        subscription.name(),
                        coordinates(message),
                        e);
                consumer.negativeAcknowledge(message);
            }
        }

        private String coordinates(Message<byte[]> message) {
            return message.getTopicName() + "/" + message.getMessageId();
        }
    }

    /** The message's payload is not text. */
    private static final class DecodingException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        DecodingException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
