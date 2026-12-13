/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.mqtt.consumer;

import io.github.kthoms.operaton.connector.mqtt.MqttVersion;
import io.github.kthoms.operaton.connector.mqtt.QosLevel;
import io.github.kthoms.operaton.connector.mqtt.broker.MqttBroker;
import io.github.kthoms.operaton.connector.mqtt.broker.MqttConnectionException;
import io.github.kthoms.operaton.connector.mqtt.broker.MqttSession;
import io.github.kthoms.operaton.connector.mqtt.broker.ReceivedMessage;
import io.github.kthoms.operaton.connector.mqtt.internal.LongText;
import io.github.kthoms.operaton.connector.mqtt.internal.Values;
import io.github.kthoms.operaton.connector.mqtt.publisher.MqttDeliveryException;
import io.github.kthoms.operaton.connector.mqtt.publisher.OutboundMessage;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Consumes the topic filter of one {@link MqttSubscription} and applies each message to the engine (start a process,
 * correlate a message).
 *
 * <p>Threading: one MQTT connection (client identifier {@code <clientIdPrefix>-<name>}) and one worker thread, so the
 * messages are handled one at a time in delivery order, which MQTT's in-order acknowledgement requires. The client
 * library hands each message to a bounded queue ({@code prefetch}) from a callback thread that belongs to this
 * subscription alone (never a thread of the client library's shared scheduler, which also completes the publish
 * acknowledgements of the whole JVM); when the queue is full that thread waits, so reading stops. The instance is
 * thread-safe for {@link #start()}, {@link #close()} and the status methods.
 *
 * <p>Acknowledgement: for QoS 1 and 2 the acknowledgement is manual. A message is acknowledged only after the engine
 * call succeeded, or after it was handled as poison (dead-lettered, discarded). An engine failure is retried in place
 * with exponential back-off while the message stays unacknowledged; after {@code maxAttempts} the message is poison. If
 * the connection is lost, an unacknowledged message cannot be acknowledged any more: it is not processed again on the
 * dead connection, and the broker redelivers it after the reconnect when it kept the session (persistent session, MQTT 5
 * session expiry). A crash between the engine commit and the acknowledgement redelivers a message that was already
 * processed, so processing is at-least-once: make starts idempotent (a business key does not de-duplicate: the engine
 * allows several instances with the same key, so check for an existing instance in the process) and correlation
 * tolerant. QoS 0 messages have no acknowledgement and are not redelivered.
 *
 * <p>The worker reconnects after a lost connection every {@code recoveryInterval} of the broker, also when the broker
 * was unreachable at {@link #start()}; it stops for good after a failure that retrying does not fix (rejected
 * credentials, a refused subscription, a dead-letter topic the broker refuses, MQTT 5 only: MQTT 3.1.1 cannot tell a
 * refusal), or after an unexpected exception in the worker itself: that is logged at ERROR and shown by
 * {@link #failures()}, and the unacknowledged message is redelivered by the broker after a restart. A dead-letter
 * publish that fails for another reason (the publish connection is down, a timeout) is retried every
 * {@code recoveryInterval} with the message unacknowledged; the consumer keeps running.
 *
 * <p>Shutdown ({@link #close()}): the worker finishes the message in progress and acknowledges it, queued messages
 * are dropped unprocessed (the broker redelivers them with a persistent session), the connection is closed.
 */
public final class MqttProcessConsumer implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(MqttProcessConsumer.class);

    /** Default time {@link #close()} waits for the message in progress. */
    public static final Duration DEFAULT_SHUTDOWN_TIMEOUT = Duration.ofSeconds(15);

    /** User property names added to a dead-lettered message (MQTT 5). */
    public static final String DLT_REASON = "dltReason";

    public static final String DLT_SUBSCRIPTION = "dltSubscription";
    public static final String DLT_ORIGINAL_TOPIC = "dltOriginalTopic";

    /** How long the worker waits for a message before it looks at the connection and the stop flag. */
    private static final long POLL_MILLIS = 250;

    private final MqttSubscription subscription;
    private final MqttBroker broker;
    private final MessageHandler handler;
    private final Duration shutdownTimeout;
    private final BlockingQueue<ReceivedMessage> queue;
    private final CountDownLatch stopSignal = new CountDownLatch(1);
    private final BiFunction<String, Consumer<ReceivedMessage>, MqttSession> sessions;

    private volatile MqttSession session;
    private Thread thread;
    private volatile boolean stopping;
    private volatile Throwable failure;
    private final AtomicInteger connections = new AtomicInteger();
    private boolean started;
    private boolean closed;

    private MqttProcessConsumer(
            MqttSubscription subscription,
            MqttBroker broker,
            RuntimeService runtimeService,
            Duration shutdownTimeout,
            BiFunction<String, Consumer<ReceivedMessage>, MqttSession> sessions,
            int stringVariableLimit,
            ProcessEngineConfigurationImpl configuration) {
        this.subscription = subscription;
        this.sessions = sessions;
        this.broker = broker;
        this.handler = new MessageHandler(subscription, runtimeService, stringVariableLimit, configuration);
        this.shutdownTimeout = shutdownTimeout;
        this.queue = new ArrayBlockingQueue<>(subscription.prefetch());
    }

    /**
     * Creates the consumer; nothing is started yet.
     *
     * @param subscription the subscription
     * @param broker the broker the subscription consumes from; its publisher also sends dead letters
     * @param runtimeService the engine's runtime service
     * @param shutdownTimeout how long {@link #close()} waits for the message in progress
     */
    public static MqttProcessConsumer create(
            MqttSubscription subscription, MqttBroker broker, RuntimeService runtimeService, Duration shutdownTimeout) {
        return create(
                subscription, broker, runtimeService, shutdownTimeout, LongText.DEFAULT_STRING_VARIABLE_LIMIT, null);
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
     * @throws IllegalArgumentException for a limit outside 1 to 4000
     */
    public static MqttProcessConsumer create(
            MqttSubscription subscription,
            MqttBroker broker,
            RuntimeService runtimeService,
            Duration shutdownTimeout,
            int stringVariableLimit,
            ProcessEngineConfigurationImpl configuration) {
        Objects.requireNonNull(subscription, "subscription");
        Objects.requireNonNull(broker, "broker");
        Objects.requireNonNull(runtimeService, "runtimeService");
        Objects.requireNonNull(shutdownTimeout, "shutdownTimeout");
        return new MqttProcessConsumer(
                subscription,
                broker,
                runtimeService,
                shutdownTimeout,
                (id, sink) -> broker.openSession(id, sink, maximumPacketSize(subscription.maxBodyBytes())),
                stringVariableLimit,
                configuration);
    }

    /**
     * Room for what comes with the payload in an MQTT 5 packet: the fixed header (at most 5 bytes), the topic (at most
     * 65,535 bytes and its 2 length bytes), the packet identifier (2), the properties length (at most 4) and 8 KiB of
     * properties (content type, user properties, subscription identifier ...). A message whose topic and properties
     * need more than this is not delivered even though its payload fits, so the allowance is generous; a payload
     * above {@code maxBodyBytes} that still fits it is stopped by the check after receipt.
     */
    static final long PACKET_OVERHEAD = 5 + 2 + 65_535 + 2 + 4 + 8_192;

    /** The maximum packet size sent in CONNECT for a subscription (MQTT 5): payload limit plus {@link #PACKET_OVERHEAD}. */
    static long maximumPacketSize(long maxBodyBytes) {
        return Math.min(maxBodyBytes + PACKET_OVERHEAD, 268_435_460L);
    }

    /** As {@link #create}, with the sessions made by {@code sessions}: a seam for tests that decorate a real session. */
    static MqttProcessConsumer create(
            MqttSubscription subscription,
            MqttBroker broker,
            RuntimeService runtimeService,
            Duration shutdownTimeout,
            BiFunction<String, Consumer<ReceivedMessage>, MqttSession> sessions) {
        return new MqttProcessConsumer(
                subscription,
                broker,
                runtimeService,
                shutdownTimeout,
                sessions,
                LongText.DEFAULT_STRING_VARIABLE_LIMIT,
                null);
    }

    public MqttSubscription subscription() {
        return subscription;
    }

    /** The client identifier the subscription connects as. */
    public String clientId() {
        return broker.config().clientIdPrefix() + "-" + subscription.name();
    }

    /**
     * Connects and subscribes (which verifies the credentials and the topic filter) and starts the worker.
     *
     * <p>A broker that is unreachable (or answers with a refusal that may pass) does not fail the start: the worker
     * keeps trying every {@code recoveryInterval}. A failure that retrying does not fix (rejected credentials, a
     * refused subscription) does.
     *
     * @throws IllegalStateException when already started or closed
     * @throws MqttConnectionException when the credentials are rejected or the subscription is refused
     */
    public synchronized void start() {
        if (started || closed) {
            throw new IllegalStateException(
                    "MQTT subscription '%s' is already started or closed".formatted(subscription.name()));
        }
        // a correlating subscription needs a non-public engine method: an engine without it fails here, not per message
        handler.verifyEngine();
        if (subscription.onPoison() == PoisonHandling.DEAD_LETTER
                && broker.config().version() == MqttVersion.V3_1_1) {
            LOG.warn(
                    "MQTT subscription '{}': on broker {} (MQTT 3.1.1) a refused dead-letter publish cannot be detected, because a PUBACK has no reason code: the message is acknowledged and lost if the broker's ACL forbids publishing to '{}'. Allow the publish on the broker, or use MQTT 5",
                    subscription.name(),
                    broker.config().describe(),
                    subscription.deadLetterTopic());
        }
        if (broker.config().version() == MqttVersion.V3_1_1) {
            LOG.warn(
                    "MQTT subscription '{}': on broker {} (MQTT 3.1.1) the client cannot tell the broker a maximum packet size, so maxBodyBytes ({}) does not stop a large message from being received into memory (up to prefetch x message size, then it is dead-lettered or discarded); set the broker's message size limit (Mosquitto message_size_limit / max_packet_size, other brokers: their equivalent)",
                    subscription.name(),
                    broker.config().describe(),
                    subscription.maxBodyBytes());
        }
        session = sessions.apply(clientId(), this::enqueue);
        try {
            connectAndSubscribe();
        } catch (MqttConnectionException e) {
            if (e.isFatal()) {
                session.close();
                throw e;
            }
            LOG.warn(
                    "MQTT subscription '{}': broker {} is not reachable now, the consumer keeps trying every {}: {}",
                    subscription.name(),
                    broker.config().describe(),
                    broker.config().recoveryInterval(),
                    e.getMessage());
        }
        thread = new Thread(this::run, "mqtt-" + subscription.name());
        thread.setDaemon(true);
        thread.start();
        started = true;
        LOG.info(
                "MQTT subscription '{}' started: topic filter '{}' (QoS {}) on broker {} as client '{}'",
                subscription.name(),
                subscription.topicFilter(),
                subscription.qos().level(),
                broker.config().describe(),
                clientId());
    }

    /** Whether the worker is running (a worker that lost its connection is still running). */
    public boolean isRunning() {
        return thread != null && thread.isAlive();
    }

    /** Whether the connection to the broker is up and subscribed. */
    public boolean isConnected() {
        MqttSession current = session;
        return current != null && current.isConnected();
    }

    /** How often the consumer connected and subscribed since it started: 1 normally, more after lost connections. */
    public int connections() {
        return connections.get();
    }

    /** The unrecoverable error that stopped the worker (also logged at ERROR); empty while it runs. */
    public List<Throwable> failures() {
        List<Throwable> failures = new ArrayList<>();
        if (failure != null) {
            failures.add(failure);
        }
        return failures;
    }

    /** Stops the worker gracefully, see the class documentation. Idempotent. */
    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        stopping = true;
        stopSignal.countDown();
        if (thread != null) {
            try {
                thread.join(shutdownTimeout.toMillis() + 1);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (thread.isAlive()) {
                LOG.warn(
                        "MQTT subscription '{}': the worker still processes a message after {}; closing its connection, the message is redelivered",
                        subscription.name(),
                        shutdownTimeout);
                thread.interrupt();
            }
        }
        if (session != null) {
            session.close();
        }
        if (started) {
            LOG.info("MQTT subscription '{}' stopped", subscription.name());
        }
    }

    private void connectAndSubscribe() {
        try {
            session.connect(subscription.cleanStart());
            session.subscribe(subscription.topicFilter(), subscription.qos());
            connections.incrementAndGet();
        } catch (MqttConnectionException e) {
            // connected but not subscribed is a state the loop could not tell from a healthy one; the session stays
            // usable
            session.disconnect();
            throw e;
        }
    }

    /** Called by the client library for every message; hands it to the worker, stops reading when the queue is full. */
    private void enqueue(ReceivedMessage message) {
        try {
            while (!stopping) {
                if (queue.offer(message, POLL_MILLIS, TimeUnit.MILLISECONDS)) {
                    return;
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        // stopping: the message stays unacknowledged and is redelivered after the next connect
    }

    private void run() {
        try {
            while (!stopping) {
                try {
                    if (!session.isConnected()) {
                        connectAndSubscribe();
                        LOG.info("MQTT subscription '{}' reconnected", subscription.name());
                    }
                    ReceivedMessage message = queue.poll(POLL_MILLIS, TimeUnit.MILLISECONDS);
                    if (message != null) {
                        handle(message);
                    }
                } catch (MqttConnectionException e) {
                    if (stopping) {
                        return;
                    }
                    if (e.isFatal()) {
                        failure = e;
                        LOG.error(
                                "MQTT subscription '{}': the consumer stopped, retrying will not help",
                                subscription.name(),
                                e);
                        return;
                    }
                    Duration pause = broker.config().recoveryInterval();
                    LOG.warn(
                            "MQTT subscription '{}': no connection to broker {} ({}); reconnecting in {}",
                            subscription.name(),
                            broker.config().describe(),
                            e.getMessage(),
                            pause);
                    if (waitBackoff(pause)) {
                        return;
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                } catch (FatalConsumerException e) {
                    failure = e;
                    LOG.error(
                            "MQTT subscription '{}': the consumer stopped: {}", subscription.name(), e.getMessage(), e);
                    return;
                }
            }
        } catch (Error e) {
            // an Error (out of memory) ends the thread: record it, so that failures() and the log show why
            failure = e;
            LOG.error("MQTT subscription '{}': the consumer died", subscription.name(), e);
            throw e;
        } catch (RuntimeException e) {
            // a bug or an unchecked failure of the client library: the consumer stops explicitly, it does not go on
            // with a state it cannot judge; the unacknowledged message is redelivered after a restart
            failure = e;
            LOG.error("MQTT subscription '{}': the consumer stopped after an unexpected error", subscription.name(), e);
        } finally {
            // every way out of the worker releases an enqueue() that waits for room in the queue
            stopping = true;
            session.close();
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

    private boolean redeliverable(ReceivedMessage message) {
        return message.qos() != QosLevel.AT_MOST_ONCE;
    }

    /** Whether a QoS 1 or 2 message can still be acknowledged: its connection is the current one and is up. */
    private boolean acknowledgeable(ReceivedMessage message) {
        return message.epoch() == session.epoch() && session.isConnected();
    }

    private void handle(ReceivedMessage message) {
        if (stopping) {
            return; // not processed, not acknowledged: redelivered with a persistent session
        }
        if (redeliverable(message) && !acknowledgeable(message)) {
            LOG.debug(
                    "MQTT subscription '{}': message from topic '{}' arrived on a connection that is gone, the broker redelivers it",
                    subscription.name(),
                    message.topic());
            return;
        }
        if (message.retained() && subscription.retainedMessages() == RetainedHandling.IGNORE) {
            LOG.info(
                    "MQTT subscription '{}': skipping the retained message of topic '{}' (retainedMessages IGNORE)",
                    subscription.name(),
                    message.topic());
            acknowledge(message);
            return;
        }
        if (process(message)) {
            acknowledge(message);
        }
    }

    private void acknowledge(ReceivedMessage message) {
        try {
            message.acknowledge();
        } catch (RuntimeException e) {
            LOG.warn(
                    "MQTT subscription '{}': could not acknowledge the message of topic '{}'; the broker redelivers it if it kept the session: {}",
                    subscription.name(),
                    message.topic(),
                    e.toString());
        }
    }

    /**
     * Applies the message; returns {@code true} when it is to be acknowledged (done, or poison and dealt with),
     * {@code false} when it must stay unacknowledged (the consumer is stopping or the connection is gone).
     */
    private boolean process(ReceivedMessage message) {
        InboundMessage inbound;
        try {
            inbound = decode(message);
        } catch (DecodingException e) {
            return poison(message, e);
        }
        int attempt = 1;
        while (true) {
            try {
                handler.handle(inbound);
                return true;
            } catch (MappingException e) {
                return poison(message, e);
            } catch (RuntimeException e) {
                if (attempt >= subscription.maxAttempts()) {
                    return poison(
                            message,
                            new IllegalStateException(
                                    "the engine call failed %d times, last: %s".formatted(attempt, shortDescription(e)),
                                    e));
                }
                Duration backoff = subscription.backoffAfter(attempt);
                LOG.warn(
                        "MQTT subscription '{}': message from {} failed in the engine (attempt {} of {}), not acknowledged, retrying in {}: {}",
                        subscription.name(),
                        inbound.describe(),
                        attempt,
                        subscription.maxAttempts(),
                        backoff,
                        e.toString());
                if (waitBackoff(backoff)) {
                    return false;
                }
                if (redeliverable(message) && !acknowledgeable(message)) {
                    LOG.warn(
                            "MQTT subscription '{}': the connection was lost while retrying the message from {}; the broker redelivers it",
                            subscription.name(),
                            inbound.describe());
                    return false;
                }
                attempt++;
            }
        }
    }

    private InboundMessage decode(ReceivedMessage message) {
        byte[] payload = message.payload();
        if (payload.length > subscription.maxBodyBytes()) {
            throw new DecodingException(
                    "message from topic '%s': the payload has %d bytes, more than maxBodyBytes (%d)"
                            .formatted(message.topic(), payload.length, subscription.maxBodyBytes()),
                    null,
                    true);
        }
        String body;
        try {
            body = Values.decodeUtf8(payload);
        } catch (IllegalArgumentException e) {
            throw new DecodingException(
                    "message from topic '%s': the payload is not valid UTF-8 text".formatted(message.topic()),
                    e,
                    false);
        }
        String correlation = null;
        if (message.correlationData() != null) {
            try {
                correlation = Values.decodeUtf8(message.correlationData());
            } catch (IllegalArgumentException notText) {
                LOG.debug("MQTT correlation data of topic '{}' is not UTF-8 text, not mapped", message.topic());
            }
        }
        return new InboundMessage(
                message.topic(),
                message.qos(),
                message.retained(),
                message.contentType(),
                correlation,
                message.responseTopic(),
                message.userProperties(),
                body);
    }

    /** The longest {@code dltReason} user property, in characters. */
    static final int MAX_REASON_LENGTH = 1024;

    private static final int MAX_EXCEPTION_MESSAGE_LENGTH = 120;

    /**
     * An exception as a class name and the start of its message (first line only): engine exceptions can quote variable
     * values, which must not travel to a dead-letter topic or a log in full.
     */
    static String shortDescription(Throwable e) {
        String text = e.getMessage();
        if (text == null || text.isBlank()) {
            return e.getClass().getName();
        }
        String firstLine = text.lines().findFirst().orElse("");
        return e.getClass().getName() + ": " + truncate(firstLine, MAX_EXCEPTION_MESSAGE_LENGTH);
    }

    /** At most {@code max} characters including a marker when cut, never inside a surrogate pair. */
    static String truncate(String text, int max) {
        if (text.length() <= max) {
            return text;
        }
        String marker = "...";
        int end = max - marker.length();
        if (end > 0 && Character.isHighSurrogate(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(0, Math.max(end, 0)) + marker;
    }

    /**
     * Deals with a poison message; returns {@code true} when it is to be acknowledged (discarded, or dead-lettered),
     * {@code false} when it must stay unacknowledged (the consumer is stopping or the subscription's connection is
     * gone while the dead-letter publish is retried).
     *
     * @throws FatalConsumerException when the broker refuses the dead letter: retrying does not help
     */
    private boolean poison(ReceivedMessage message, RuntimeException reason) {
        if (subscription.onPoison() == PoisonHandling.DISCARD) {
            LOG.error(
                    "MQTT subscription '{}': message from topic '{}' is poison and DISCARDED (lost): {}",
                    subscription.name(),
                    message.topic(),
                    reason.toString());
            return true;
        }
        boolean oversize = reason instanceof DecodingException decoding && decoding.oversize;
        OutboundMessage.Builder dead = OutboundMessage.builder(subscription.deadLetterTopic())
                .qos(QosLevel.AT_LEAST_ONCE)
                .payload(oversize ? new byte[0] : message.payload());
        if (broker.config().version() == MqttVersion.V5) {
            Map<String, String> properties = new LinkedHashMap<>(message.userProperties());
            properties.put(DLT_REASON, truncate(reason.toString(), MAX_REASON_LENGTH));
            properties.put(DLT_SUBSCRIPTION, subscription.name());
            properties.put(DLT_ORIGINAL_TOPIC, message.topic());
            dead.userProperties(properties);
            if (message.contentType() != null && !oversize) {
                dead.contentType(message.contentType());
            }
        }
        OutboundMessage deadLetter;
        try {
            deadLetter = dead.build();
        } catch (IllegalArgumentException e) {
            throw new FatalConsumerException(
                    "message from topic '%s' is poison (%s) but cannot be sent to the dead-letter topic '%s': %s"
                            .formatted(
                                    message.topic(),
                                    truncate(reason.toString(), MAX_REASON_LENGTH),
                                    subscription.deadLetterTopic(),
                                    e.getMessage()),
                    e);
        }
        int attempt = 1;
        while (true) {
            try {
                broker.publisher().publishNow(deadLetter);
                break;
            } catch (MqttDeliveryException e) {
                if (e.isRefused()) {
                    throw new FatalConsumerException(
                            "message from topic '%s' is poison (%s) but the broker refused it on the dead-letter topic '%s': %s"
                                    .formatted(
                                            message.topic(),
                                            truncate(reason.toString(), MAX_REASON_LENGTH),
                                            subscription.deadLetterTopic(),
                                            e.getMessage()),
                            e);
                }
                // the publish connection is down, or the broker did not answer: nothing says the dead letter is
                // refused, so the message stays unacknowledged and the publish is tried again
                Duration pause = broker.config().recoveryInterval();
                LOG.warn(
                        "MQTT subscription '{}': message from topic '{}' is poison but the dead-letter publish to '{}' failed (attempt {}), not acknowledged, retrying in {}: {}",
                        subscription.name(),
                        message.topic(),
                        subscription.deadLetterTopic(),
                        attempt,
                        pause,
                        e.getMessage());
                if (waitBackoff(pause)) {
                    return false;
                }
                if (redeliverable(message) && !acknowledgeable(message)) {
                    LOG.warn(
                            "MQTT subscription '{}': message from topic '{}' is poison but the connection was lost before it could be dead-lettered; the broker redelivers it",
                            subscription.name(),
                            message.topic());
                    return false;
                }
                attempt++;
            }
        }
        LOG.error(
                "MQTT subscription '{}': message from topic '{}' dead-lettered to topic '{}'{}: {}",
                subscription.name(),
                message.topic(),
                subscription.deadLetterTopic(),
                oversize ? " (payload omitted: too large)" : "",
                reason.toString());
        return true;
    }

    /** The message's payload cannot be decoded. */
    private static final class DecodingException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        final transient boolean oversize;

        DecodingException(String message, Throwable cause, boolean oversize) {
            super(message, cause);
            this.oversize = oversize;
        }
    }

    /** The consumer cannot go on: the unacknowledged message is left for the broker to redeliver. */
    private static final class FatalConsumerException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        FatalConsumerException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
