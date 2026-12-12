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
package io.github.kthoms.operaton.connector.jms.consumer;

import io.github.kthoms.operaton.connector.jms.DestinationType;
import io.github.kthoms.operaton.connector.jms.broker.JmsBroker;
import io.github.kthoms.operaton.connector.jms.broker.JmsConnectionException;
import io.github.kthoms.operaton.connector.jms.internal.LongText;
import io.github.kthoms.operaton.connector.jms.internal.Values;
import jakarta.jms.BytesMessage;
import jakarta.jms.Destination;
import jakarta.jms.JMSConsumer;
import jakarta.jms.JMSContext;
import jakarta.jms.JMSException;
import jakarta.jms.JMSRuntimeException;
import jakarta.jms.MapMessage;
import jakarta.jms.Message;
import jakarta.jms.MessageFormatException;
import jakarta.jms.TextMessage;
import jakarta.jms.Topic;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Consumes the queue or topic of one {@link JmsSubscription} and applies each message to the engine (start a
 * process, correlate a message).
 *
 * <p>Threading: {@code concurrency} workers, each with its own JMS connection (not the broker's shared one, so a
 * failed send cannot roll back an inbound transaction), transacted session, consumer and thread; a message is
 * handled by exactly one thread. The instance is thread-safe for {@link #start()}, {@link #close()} and
 * the status methods.
 *
 * <p>Acknowledgement: the session is <em>transacted</em>. A message is committed (consumed) only after the engine
 * call succeeded, or after it was dead-lettered as poison (the copy to the dead-letter queue and the consumption of
 * the original are the same JMS transaction). An engine failure is retried in place with exponential back-off while
 * the message stays uncommitted; after {@code maxAttempts} the message is poison: sent to the dead-letter queue with
 * {@code dlt*} properties, or rolled back for the broker's own redelivery limit. A lost connection redelivers every
 * uncommitted message, and a crash between the engine commit and the JMS commit does too, so processing is
 * at-least-once: make starts idempotent (business key) and correlation tolerant. A worker reopens its connection
 * after a failure ({@code recoveryInterval} of the broker), also when the broker was unreachable at {@link #start()};
 * it stops for good after a failure that retrying does not
 * fix (unknown destination, invalid selector, rejected credentials), which is logged at ERROR and shown by
 * {@link #failures()}. A message whose body exceeds {@code maxBodyBytes} is poison and is not read into memory, and
 * a message that fails unexpectedly (not an engine failure) {@code maxAttempts} times is poison too.
 *
 * <p>Shutdown ({@link #close()}): the workers finish the message in progress and commit it, uncommitted messages
 * are rolled back (redelivered), the sessions are closed.
 */
public final class JmsProcessConsumer implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(JmsProcessConsumer.class);

    /** Default time {@link #close()} waits for the messages in progress. */
    public static final Duration DEFAULT_SHUTDOWN_TIMEOUT = Duration.ofSeconds(15);

    /** Property names added to a dead-lettered message. */
    public static final String DLT_REASON = "dltReason";

    public static final String DLT_SUBSCRIPTION = "dltSubscription";
    public static final String DLT_ORIGINAL_DESTINATION = "dltOriginalDestination";
    public static final String DLT_ORIGINAL_MESSAGE_ID = "dltOriginalMessageId";

    /** How long a worker waits in {@code receive} before it looks at the stop flag. */
    private static final long POLL_MILLIS = 250;

    /** How many messages with unexpected failures are counted at once. */
    private static final int MAX_TRACKED_MESSAGES = 1000;

    private final JmsSubscription subscription;
    private final JmsBroker broker;
    private final MessageHandler handler;
    private final Duration shutdownTimeout;
    private final List<Worker> workers = new CopyOnWriteArrayList<>();
    /** Unexpected failures per message id, see {@code Worker#unexpected}. */
    private final AttemptCounter unexpectedFailures = new AttemptCounter(MAX_TRACKED_MESSAGES);

    private boolean started;
    private boolean closed;

    private JmsProcessConsumer(
            JmsSubscription subscription,
            JmsBroker broker,
            RuntimeService runtimeService,
            Duration shutdownTimeout,
            int stringVariableLimit,
            ProcessEngineConfigurationImpl configuration) {
        this.subscription = subscription;
        this.broker = broker;
        this.handler = new MessageHandler(subscription, runtimeService, stringVariableLimit, configuration);
        this.shutdownTimeout = shutdownTimeout;
    }

    /**
     * Creates the consumer; nothing is started yet.
     *
     * @param subscription the subscription
     * @param broker the broker the subscription consumes from; also used to send dead letters
     * @param runtimeService the engine's runtime service
     * @param shutdownTimeout how long {@link #close()} waits for the messages in progress
     */
    public static JmsProcessConsumer create(
            JmsSubscription subscription, JmsBroker broker, RuntimeService runtimeService, Duration shutdownTimeout) {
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
    public static JmsProcessConsumer create(
            JmsSubscription subscription,
            JmsBroker broker,
            RuntimeService runtimeService,
            Duration shutdownTimeout,
            int stringVariableLimit,
            ProcessEngineConfigurationImpl configuration) {
        Objects.requireNonNull(subscription, "subscription");
        Objects.requireNonNull(broker, "broker");
        Objects.requireNonNull(runtimeService, "runtimeService");
        Objects.requireNonNull(shutdownTimeout, "shutdownTimeout");
        return new JmsProcessConsumer(
                subscription, broker, runtimeService, shutdownTimeout, stringVariableLimit, configuration);
    }

    public JmsSubscription subscription() {
        return subscription;
    }

    /**
     * Opens the sessions and consumers (which verifies the connection, the credentials and the selector) and
     * starts the workers.
     *
     * <p>A broker that is unreachable (or rejects the connection for a reason that may pass) does not fail the
     * start: the workers keep trying every {@code recoveryInterval}. A failure that retrying does not fix (rejected
     * credentials) does.
     *
     * @throws IllegalStateException when already started or closed, or a consumer cannot be created (unknown
     *     destination, invalid selector)
     * @throws JmsConnectionException when the credentials are rejected
     */
    public synchronized void start() {
        if (started || closed) {
            throw new IllegalStateException(
                    "JMS subscription '%s' is already started or closed".formatted(subscription.name()));
        }
        // a correlating subscription needs a non-public engine method: an engine without it fails here, not per message
        handler.verifyEngine();
        try {
            for (int i = 0; i < subscription.concurrency(); i++) {
                Worker worker = new Worker(i);
                workers.add(worker);
                try {
                    worker.open();
                } catch (JmsConnectionException e) {
                    if (isFatalConnection(e)) {
                        throw e;
                    }
                    LOG.warn(
                            "JMS subscription '{}': broker {} is not reachable now, consumer {} keeps trying every {}: {}",
                            subscription.name(),
                            broker.config().describe(),
                            i,
                            broker.config().recoveryInterval(),
                            e.getMessage());
                }
            }
        } catch (JMSRuntimeException e) {
            workers.forEach(Worker::abort);
            workers.clear();
            throw new IllegalStateException(
                    "JMS subscription '%s': cannot consume %s '%s' on broker %s: %s"
                            .formatted(
                                    subscription.name(),
                                    subscription.destinationType().name().toLowerCase(java.util.Locale.ROOT),
                                    subscription.destination(),
                                    broker.config().describe(),
                                    e.getMessage()),
                    e);
        } catch (RuntimeException e) {
            workers.forEach(Worker::abort);
            workers.clear();
            throw e;
        }
        workers.forEach(Worker::startThread);
        started = true;
        LOG.info(
                "JMS subscription '{}' started: {} '{}' on broker {}, {} consumer(s)",
                subscription.name(),
                subscription.destinationType().name().toLowerCase(java.util.Locale.ROOT),
                subscription.destination(),
                broker.config().describe(),
                workers.size());
    }

    /** Whether at least one worker is running (a worker that lost its connection is still running). */
    public boolean isRunning() {
        return workers.stream().anyMatch(Worker::isAlive);
    }

    /** The unrecoverable errors that stopped workers (also logged at ERROR). */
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
        long deadline = System.nanoTime() + shutdownTimeout.toNanos();
        for (Worker worker : workers) {
            if (!worker.awaitFinished(deadline)) {
                LOG.warn(
                        "JMS subscription '{}': consumer {} still processes a message after {}; closing its session,"
                                + " the message is redelivered",
                        subscription.name(),
                        worker.index,
                        shutdownTimeout);
                worker.abort();
            }
        }
        if (started) {
            LOG.info("JMS subscription '{}' stopped", subscription.name());
        }
    }

    private static boolean isFatalConnection(Throwable e) {
        Throwable cause = e instanceof JmsConnectionException && e.getCause() != null ? e.getCause() : e;
        return cause instanceof JMSRuntimeException jms && JmsBroker.isFatal(jms);
    }

    private enum Settlement {
        COMMIT,
        ROLLBACK
    }

    /** One consumer: a transacted session, a consumer and a thread. */
    private final class Worker implements Runnable {
        final int index;
        final CountDownLatch stopSignal = new CountDownLatch(1);
        private final Object lock = new Object();
        private volatile JMSContext context;
        private volatile JMSConsumer consumer;
        private Thread thread;
        private volatile boolean stopping;
        volatile Throwable failure;
        /** The asynchronous failure of the current connection, {@code null} while it is healthy. */
        private volatile Throwable lost;

        private volatile Object connectionToken = new Object();

        Worker(int index) {
            this.index = index;
        }

        /** Opens the session and the consumer; used by {@link #start()} and to reconnect. */
        void open() {
            lost = null;
            Object token = new Object();
            connectionToken = token;
            JMSContext opened = broker.openConsumerConnection(JMSContext.SESSION_TRANSACTED, failure -> {
                if (connectionToken == token) {
                    lost = failure;
                }
            });
            try {
                consumer = createConsumer(opened);
            } catch (JMSRuntimeException | IllegalStateException e) {
                closeQuietly(opened);
                throw e;
            }
            context = opened;
        }

        private JMSConsumer createConsumer(JMSContext opened) {
            Destination destination = subscription.destinationType().create(opened, subscription.destination());
            if (subscription.destinationType() == DestinationType.QUEUE) {
                return opened.createConsumer(destination, subscription.selector());
            }
            Topic topic = (Topic) destination;
            return subscription.durable()
                    ? opened.createSharedDurableConsumer(
                            topic, subscription.subscriptionName(), subscription.selector())
                    : opened.createSharedConsumer(topic, subscription.subscriptionName(), subscription.selector());
        }

        void startThread() {
            thread = new Thread(this, "jms-" + subscription.name() + "-" + index);
            thread.setDaemon(true);
            thread.start();
        }

        boolean isAlive() {
            return thread != null && thread.isAlive();
        }

        void requestStop() {
            stopping = true;
            stopSignal.countDown();
        }

        boolean awaitFinished(long deadlineNanos) {
            if (thread == null) {
                return true;
            }
            try {
                long remaining = deadlineNanos - System.nanoTime();
                if (remaining > 0) {
                    thread.join(TimeUnit.NANOSECONDS.toMillis(remaining) + 1);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
            return !thread.isAlive();
        }

        /** Closes the session from any thread; an uncommitted transaction is rolled back. */
        void abort() {
            stopping = true;
            stopSignal.countDown();
            JMSContext toClose = context;
            if (toClose != null) {
                closeQuietly(toClose);
            }
            if (thread != null) {
                thread.interrupt();
            }
        }

        private void closeQuietly(JMSContext toClose) {
            try {
                toClose.close();
            } catch (JMSRuntimeException e) {
                LOG.debug("Closing a JMS session of subscription '{}' failed: {}", subscription.name(), e.toString());
            }
        }

        private void closeSession() {
            JMSContext toClose = context;
            context = null;
            consumer = null;
            if (toClose != null) {
                closeQuietly(toClose);
            }
        }

        @Override
        public void run() {
            try {
                while (!stopping) {
                    try {
                        if (context == null) {
                            open();
                            LOG.info("JMS subscription '{}': consumer {} reconnected", subscription.name(), index);
                        }
                        throwIfLost();
                        Message message = consumer.receive(POLL_MILLIS);
                        if (message == null) {
                            throwIfLost();
                            continue;
                        }
                        handle(message);
                    } catch (JMSRuntimeException | JmsConnectionException e) {
                        if (stopping) {
                            return;
                        }
                        closeSession();
                        if (isFatal(e)) {
                            failure = e;
                            LOG.error(
                                    "JMS subscription '{}': consumer {} stopped, retrying will not help",
                                    subscription.name(),
                                    index,
                                    e);
                            return;
                        }
                        Duration pause = broker.config().recoveryInterval();
                        LOG.warn(
                                "JMS subscription '{}': consumer {} lost its connection to broker {} ({}); uncommitted messages are redelivered, reconnecting in {}",
                                subscription.name(),
                                index,
                                broker.config().describe(),
                                e.toString(),
                                pause);
                        if (waitBackoff(pause)) {
                            return;
                        }
                    }
                }
            } catch (Error e) {
                // an Error (out of memory) ends the thread: record it, so that failures() and the log show why
                failure = e;
                LOG.error("JMS subscription '{}': consumer {} died", subscription.name(), index, e);
                throw e;
            } finally {
                closeSession();
            }
        }

        private void throwIfLost() {
            Throwable asynchronous = lost;
            if (asynchronous != null) {
                throw new JmsConnectionException(
                        "the connection to broker %s failed: %s"
                                .formatted(broker.config().describe(), asynchronous),
                        asynchronous);
            }
        }

        private boolean isFatal(Throwable e) {
            return isFatalConnection(e);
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

        private void handle(Message message) {
            if (stopping) {
                settle(Settlement.ROLLBACK);
                return;
            }
            Settlement settlement;
            try {
                settlement = process(message);
            } catch (JMSRuntimeException e) {
                throw e;
            } catch (RuntimeException e) {
                settlement = unexpected(message, e);
            }
            if (settlement == Settlement.COMMIT) {
                forgetFailures(message);
            }
            settle(settlement);
        }

        /**
         * An error that is neither an engine failure nor a decoding problem: the message is rolled back and
         * redelivered, but only {@code maxAttempts} times, then it is poison. Without a message id the attempts
         * cannot be counted, so the message is poison at once.
         */
        private Settlement unexpected(Message message, RuntimeException e) {
            String id = messageId(message);
            int failures = id == null ? Integer.MAX_VALUE : unexpectedFailures.failed(id);
            if (failures >= subscription.maxAttempts()) {
                if (id != null) {
                    unexpectedFailures.forget(id);
                }
                return poison(
                        message,
                        new IllegalStateException(
                                id == null
                                        ? "unexpected error and the message has no id to count attempts: %s"
                                                .formatted(e)
                                        : "unexpected error %d times, last: %s".formatted(failures, e),
                                e));
            }
            LOG.error(
                    "JMS subscription '{}': unexpected error handling a message from '{}' (failure {} of {}); rolled back",
                    subscription.name(),
                    subscription.destination(),
                    failures,
                    subscription.maxAttempts(),
                    e);
            waitBackoff(subscription.initialBackoff());
            return Settlement.ROLLBACK;
        }

        private void forgetFailures(Message message) {
            String id = messageId(message);
            if (id != null) {
                unexpectedFailures.forget(id);
            }
        }

        private String messageId(Message message) {
            try {
                return message.getJMSMessageID();
            } catch (JMSException e) {
                return null;
            }
        }

        private void settle(Settlement settlement) {
            if (settlement == Settlement.COMMIT) {
                context.commit();
            } else {
                context.rollback();
            }
        }

        private Settlement process(Message message) {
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
                    return Settlement.COMMIT;
                } catch (MappingException e) {
                    return poison(message, e);
                } catch (RuntimeException e) {
                    if (attempt >= subscription.maxAttempts()) {
                        return poison(
                                message,
                                new IllegalStateException(
                                        "the engine call failed %d times, last: %s".formatted(attempt, e), e));
                    }
                    Duration backoff = subscription.backoffAfter(attempt);
                    LOG.warn(
                            "JMS subscription '{}': message from {} failed in the engine (attempt {} of {}), not"
                                    + " committed, retrying in {}: {}",
                            subscription.name(),
                            inbound.describe(),
                            attempt,
                            subscription.maxAttempts(),
                            backoff,
                            e.toString());
                    if (waitBackoff(backoff)) {
                        return Settlement.ROLLBACK;
                    }
                    attempt++;
                }
            }
        }

        private InboundMessage decode(Message message) {
            try {
                String body = body(message);
                Map<String, String> properties = new LinkedHashMap<>();
                Enumeration<?> names = message.getPropertyNames();
                while (names.hasMoreElements()) {
                    String name = (String) names.nextElement();
                    Object value = message.getObjectProperty(name);
                    if (value != null) {
                        properties.put(name, value.toString());
                    }
                }
                int deliveryCount = message.propertyExists("JMSXDeliveryCount")
                        ? message.getIntProperty("JMSXDeliveryCount")
                        : message.getJMSRedelivered() ? 2 : 1;
                long timestamp = message.getJMSTimestamp();
                return new InboundMessage(
                        subscription.destination(),
                        message.getJMSRedelivered(),
                        deliveryCount,
                        message.getJMSMessageID(),
                        message.getJMSCorrelationID(),
                        message.getJMSType(),
                        timestamp == 0 ? null : timestamp,
                        properties,
                        body);
            } catch (MessageFormatException e) {
                throw new DecodingException("message from %s: %s".formatted(describe(message), e.getMessage()), e);
            } catch (JMSException e) {
                throw new JMSRuntimeException(e.getMessage(), e.getErrorCode(), e);
            }
        }

        private String body(Message message) throws JMSException {
            if (message instanceof TextMessage text) {
                String content = text.getText() == null ? "" : text.getText();
                if (content.length() > subscription.maxBodyBytes()) {
                    throw tooLarge(message, content.length());
                }
                return content;
            }
            if (message instanceof BytesMessage bytes) {
                long length = bytes.getBodyLength();
                if (length > subscription.maxBodyBytes()) {
                    throw tooLarge(message, length);
                }
                byte[] content = new byte[(int) length];
                bytes.readBytes(content);
                try {
                    return Values.decodeUtf8(content);
                } catch (IllegalArgumentException e) {
                    throw new DecodingException(
                            "message from %s: the bytes body is not valid UTF-8 text".formatted(describe(message)), e);
                }
            }
            if (message instanceof MapMessage map) {
                Map<String, Object> entries = new LinkedHashMap<>();
                Enumeration<?> names = map.getMapNames();
                while (names.hasMoreElements()) {
                    String name = (String) names.nextElement();
                    entries.put(name, map.getObject(name));
                }
                try {
                    return Values.MAPPER.writeValueAsString(entries);
                } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
                    throw new DecodingException(
                            "message from %s: the map body cannot be written as JSON (%s)"
                                    .formatted(describe(message), Values.describeJsonError(e)),
                            e);
                }
            }
            throw new DecodingException(
                    "message from %s: unsupported JMS message type %s; supported are TextMessage, BytesMessage and MapMessage"
                            .formatted(describe(message), message.getClass().getSimpleName()),
                    null);
        }

        private DecodingException tooLarge(Message message, long size) {
            return new DecodingException(
                    "message from %s: the body has %d bytes, more than maxBodyBytes (%d)"
                            .formatted(describe(message), size, subscription.maxBodyBytes()),
                    null);
        }

        /** Whether the message is a text, bytes or map message whose body is within {@code maxBodyBytes}. */
        private boolean copyable(Message message) {
            try {
                if (message instanceof BytesMessage bytes) {
                    return bytes.getBodyLength() <= subscription.maxBodyBytes();
                }
                if (message instanceof TextMessage text) {
                    return text.getText() == null || text.getText().length() <= subscription.maxBodyBytes();
                }
                return message instanceof MapMessage;
            } catch (JMSException e) {
                return false;
            }
        }

        private String describe(Message message) {
            try {
                return message.getJMSMessageID() == null
                        ? subscription.destination()
                        : "%s (message-id %s)".formatted(subscription.destination(), message.getJMSMessageID());
            } catch (JMSException e) {
                return subscription.destination();
            }
        }

        private Settlement poison(Message message, RuntimeException reason) {
            String where = describe(message);
            if (subscription.onPoison() == PoisonHandling.REJECT) {
                LOG.error(
                        "JMS subscription '{}': message from {} is poison and rolled back for the broker's redelivery limit: {}",
                        subscription.name(),
                        where,
                        reason.toString());
                waitBackoff(subscription.initialBackoff());
                return Settlement.ROLLBACK;
            }
            if (!copyable(message)) {
                LOG.error(
                        "JMS subscription '{}': message from {} is poison ({}) and cannot be copied to the dead-letter queue '{}' (its type would need deserializing, or its body exceeds maxBodyBytes); rolled back for the broker's own redelivery limit",
                        subscription.name(),
                        where,
                        reason.toString(),
                        subscription.deadLetterQueue());
                waitBackoff(subscription.initialBackoff());
                return Settlement.ROLLBACK;
            }
            try {
                Message dead = copy(message, reason);
                context.createProducer()
                        .setDeliveryMode(jakarta.jms.DeliveryMode.PERSISTENT)
                        .send(context.createQueue(subscription.deadLetterQueue()), dead);
            } catch (JMSException | JMSRuntimeException e) {
                LOG.error(
                        "JMS subscription '{}': message from {} is poison ({}) but could not be sent to the dead-letter queue '{}'; rolled back",
                        subscription.name(),
                        where,
                        reason.toString(),
                        subscription.deadLetterQueue(),
                        e);
                waitBackoff(subscription.initialBackoff());
                return Settlement.ROLLBACK;
            }
            LOG.error(
                    "JMS subscription '{}': message from {} dead-lettered to queue '{}': {}",
                    subscription.name(),
                    where,
                    subscription.deadLetterQueue(),
                    reason.toString());
            return Settlement.COMMIT;
        }

        /** A copy of a text, bytes or map message with its headers and properties and the {@code dlt*} properties. */
        private Message copy(Message original, RuntimeException reason) throws JMSException {
            Message dead;
            if (original instanceof TextMessage text) {
                dead = context.createTextMessage(text.getText());
            } else if (original instanceof BytesMessage bytes) {
                bytes.reset();
                byte[] content = new byte[(int) bytes.getBodyLength()]; // copyable() checked the size
                bytes.readBytes(content);
                BytesMessage copy = context.createBytesMessage();
                copy.writeBytes(content);
                dead = copy;
            } else {
                MapMessage map = (MapMessage) original;
                MapMessage copy = context.createMapMessage();
                Enumeration<?> names = map.getMapNames();
                while (names.hasMoreElements()) {
                    String name = (String) names.nextElement();
                    copy.setObject(name, map.getObject(name));
                }
                dead = copy;
            }
            Enumeration<?> names = original.getPropertyNames();
            while (names.hasMoreElements()) {
                String name = (String) names.nextElement();
                // JMSX* and JMS_* belong to the provider, names with a leading underscore are provider internals
                if (!name.startsWith("JMS") && !name.startsWith("_")) {
                    dead.setObjectProperty(name, original.getObjectProperty(name));
                }
            }
            dead.setJMSCorrelationID(original.getJMSCorrelationID());
            dead.setJMSType(original.getJMSType());
            dead.setStringProperty(DLT_REASON, reason.toString());
            dead.setStringProperty(DLT_SUBSCRIPTION, subscription.name());
            dead.setStringProperty(DLT_ORIGINAL_DESTINATION, subscription.destination());
            if (original.getJMSMessageID() != null) {
                dead.setStringProperty(DLT_ORIGINAL_MESSAGE_ID, original.getJMSMessageID());
            }
            return dead;
        }
    }

    /** The message's body cannot be read as text. */
    private static final class DecodingException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        DecodingException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
