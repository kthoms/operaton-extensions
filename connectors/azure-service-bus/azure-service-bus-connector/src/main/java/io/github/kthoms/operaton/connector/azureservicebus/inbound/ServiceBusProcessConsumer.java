/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus.inbound;

import com.azure.messaging.servicebus.ServiceBusClientBuilder;
import com.azure.messaging.servicebus.ServiceBusErrorContext;
import com.azure.messaging.servicebus.ServiceBusException;
import com.azure.messaging.servicebus.ServiceBusProcessorClient;
import com.azure.messaging.servicebus.ServiceBusReceivedMessage;
import com.azure.messaging.servicebus.ServiceBusReceivedMessageContext;
import com.azure.messaging.servicebus.models.DeadLetterOptions;
import com.azure.messaging.servicebus.models.ServiceBusReceiveMode;
import io.github.kthoms.operaton.connector.azureservicebus.AzureConnection;
import io.github.kthoms.operaton.connector.azureservicebus.AzureServiceBusException;
import io.github.kthoms.operaton.connector.azureservicebus.internal.Failures;
import io.github.kthoms.operaton.connector.azureservicebus.internal.LongText;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Receives from the queue or topic subscription of one {@link InboundSubscription} and applies each message to the
 * engine (start a process, correlate a message).
 *
 * <p>Threading: the Service Bus {@link ServiceBusProcessorClient} receives the messages and hands each one to one of
 * {@code concurrency} handler threads; for a session-enabled entity each of up to {@code maxConcurrentSessions}
 * sessions has one handler thread, so the messages of a session are handled one at a time, in order. A message is
 * handled by exactly one thread at a time. The instance itself is thread-safe for {@link #start()}, {@link #close()} and the status methods.
 *
 * <p><b>Settlement.</b> The messages are received in peek-lock mode and never auto-completed. A message is completed
 * only after the engine call succeeded (or the message was dead-lettered or dropped as poison). When the engine call
 * fails, the handler keeps the message for {@code retryBackoff} (the client renews its lock meanwhile; a stop ends the
 * wait) and then abandons it: Service Bus delivers it again and, after the entity's {@code MaxDeliveryCount}
 * deliveries, moves it to the dead-letter queue. This yields at-least-once processing: a crash after the engine call and
 * before the completion was sent processes the message again, and so does a lock that expired while the engine call
 * ran. While a message is handled, the client renews its lock up to {@code maxLockRenewal}.
 *
 * <p><b>Shutdown</b> ({@link #close()}): a retry backoff ends at once and its message is abandoned; the messages in
 * progress finish first (up to the shutdown timeout). A message handed to a handler while stopping is held unsettled
 * until the client has closed: its lock is dropped and Service Bus delivers it again when the lock expires. It is never
 * abandoned, because an idle handler slot would receive it again at once and each pass would count one more delivery
 * (with {@code concurrency} at or above the entity's {@code MaxDeliveryCount} one stop could dead-letter a healthy
 * message). So a stop adds at most one delivery to any message: a message received while stopping is not released
 * before the client stops receiving. The handlers do not return to the client until it has stopped receiving: the
 * client asks for one more message for every handler that returns while it closes and never hands that message to a
 * handler. {@link #close()} must not be called on one of the consumer's own handler threads.
 */
public final class ServiceBusProcessConsumer implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(ServiceBusProcessConsumer.class);

    /** The consumer whose handler runs on the current thread, so that {@link #close()} can refuse to wait for itself. */
    private static final ThreadLocal<ServiceBusProcessConsumer> HANDLING = new ThreadLocal<>();

    /** Default time {@link #close()} waits for the handlers. */
    public static final Duration DEFAULT_SHUTDOWN_TIMEOUT = Duration.ofSeconds(30);

    /** The shortest {@code shutdown-timeout}: 1 millisecond. */
    public static final Duration MIN_SHUTDOWN_TIMEOUT = Duration.ofMillis(1);

    /** The longest {@code shutdown-timeout}: an operational ceiling, 10 minutes. */
    public static final Duration MAX_SHUTDOWN_TIMEOUT = Duration.ofMinutes(10);

    /** The property key {@link #checkShutdownTimeout(Duration)} names in its message. */
    static final String SHUTDOWN_TIMEOUT_KEY =
            "operaton.extensions.connector.azure-service-bus.consumer.shutdown-timeout";

    /**
     * Checks a shutdown timeout: not null, 1 millisecond to 10 minutes. Every way to a consumer, and the plugin's
     * setters, go through this one check; it works on the Duration itself, because {@code toMillis()} of a huge value
     * overflows and truncation can let a value just over the bound through.
     *
     * @param shutdownTimeout the value to check
     * @return the same value
     * @throws AzureServiceBusException when it is null or outside the range, naming the property key
     */
    public static Duration checkShutdownTimeout(Duration shutdownTimeout) {
        if (shutdownTimeout == null) {
            throw new AzureServiceBusException(SHUTDOWN_TIMEOUT_KEY + " must be set (between " + MIN_SHUTDOWN_TIMEOUT
                    + " and " + MAX_SHUTDOWN_TIMEOUT + "), was empty");
        }
        if (shutdownTimeout.compareTo(MIN_SHUTDOWN_TIMEOUT) < 0
                || shutdownTimeout.compareTo(MAX_SHUTDOWN_TIMEOUT) > 0) {
            throw new AzureServiceBusException(SHUTDOWN_TIMEOUT_KEY + " must be between " + MIN_SHUTDOWN_TIMEOUT
                    + " and " + MAX_SHUTDOWN_TIMEOUT + ", was " + shutdownTimeout);
        }
        return shutdownTimeout;
    }

    /** The dead-letter reason of a poison message. */
    public static final String DEAD_LETTER_REASON = "operaton-mapping-failure";

    private static final int MAX_DESCRIPTION = 1000;

    private final InboundSubscription subscription;
    private final AzureConnection connection;
    private final MessageHandler handler;
    private final Duration shutdownTimeout;
    /**
     * How long the client's own close waits for the handlers. The client asks for one more message for every handler
     * that returns while it closes, and the message the broker then hands out (the one just abandoned, often) is never
     * handed to a handler: it stays locked until its lock expires. So the handlers do not return while the client
     * closes ({@link #park()}), {@link #close()} waits for them itself, and the client's wait only has to end at once.
     * The client logs the expired wait at WARN ({@code MessagePump}: "Drain timeout expired with active handlers still
     * running."; for sessions {@code SessionsMessagePump$RollingSessionReceiver}: "Session drain timeout expired with
     * active handlers still running.").
     */
    private static final Duration CLIENT_DRAIN_TIMEOUT = Duration.ofMillis(1);

    private final Object inFlightLock = new Object();
    /** Handlers inside {@link #receive}. */
    private int inFlight;
    /** Handlers that settled their message while stopping and wait in {@link #park()}. */
    private int parked;

    private volatile boolean stopping;
    /** Released by {@link #close()}: ends every retry backoff at once. */
    private final java.util.concurrent.CountDownLatch stopSignal = new java.util.concurrent.CountDownLatch(1);
    /** Released by {@link #close()} once the client no longer receives: the parked handlers return. */
    private final java.util.concurrent.CountDownLatch receivingEnded = new java.util.concurrent.CountDownLatch(1);

    private boolean started;
    private boolean closed;

    private volatile ServiceBusProcessorClient processor;
    private volatile Throwable failure;

    private ServiceBusProcessConsumer(
            InboundSubscription subscription,
            AzureConnection connection,
            MessageHandler handler,
            Duration shutdownTimeout) {
        this.subscription = subscription;
        this.connection = connection;
        this.handler = handler;
        this.shutdownTimeout = checkShutdownTimeout(shutdownTimeout);
    }

    /**
     * Creates the consumer with the default {@code string-variable-limit} (2000) and no engine configuration: a text
     * over the limit is then poison, because without the configuration the consumer cannot tell whether the engine could
     * store a JSON object value. Use the overload with the limit and the configuration.
     *
     * @param subscription the subscription
     * @param connection the Azure Service Bus connection the subscription receives through
     * @param runtimeService the engine's runtime service
     * @param shutdownTimeout how long {@link #close()} waits for the handlers
     * @return the consumer
     */
    public static ServiceBusProcessConsumer create(
            InboundSubscription subscription,
            AzureConnection connection,
            RuntimeService runtimeService,
            Duration shutdownTimeout) {
        return create(
                subscription,
                connection,
                runtimeService,
                LongText.DEFAULT_STRING_VARIABLE_LIMIT,
                null,
                shutdownTimeout);
    }

    /**
     * Creates the consumer; nothing is started yet.
     *
     * @param subscription the subscription
     * @param connection the Azure Service Bus connection the subscription receives through
     * @param runtimeService the engine's runtime service
     * @param stringVariableLimit the longest mapped text stored as a string variable, 1 to 4000; a longer one becomes a
     *     JSON object value
     * @param engineConfiguration the configuration of that engine, which says whether it can store such a value
     * @param shutdownTimeout how long {@link #close()} waits for the handlers
     * @return the consumer
     * @throws AzureServiceBusException when the limit is outside 1 to 4000
     */
    public static ServiceBusProcessConsumer create(
            InboundSubscription subscription,
            AzureConnection connection,
            RuntimeService runtimeService,
            int stringVariableLimit,
            ProcessEngineConfigurationImpl engineConfiguration,
            Duration shutdownTimeout) {
        Objects.requireNonNull(subscription, "subscription");
        Objects.requireNonNull(connection, "connection");
        Objects.requireNonNull(runtimeService, "runtimeService");
        return create(
                subscription,
                connection,
                new MessageHandler(subscription, runtimeService, stringVariableLimit, engineConfiguration),
                shutdownTimeout);
    }

    /** For tests: the same with another handler. */
    static ServiceBusProcessConsumer create(
            InboundSubscription subscription,
            AzureConnection connection,
            MessageHandler handler,
            Duration shutdownTimeout) {
        return new ServiceBusProcessConsumer(subscription, connection, handler, shutdownTimeout);
    }

    public InboundSubscription subscription() {
        return subscription;
    }

    /**
     * Checks that the queue or subscription exists and starts receiving.
     *
     * @throws IllegalStateException when already started or closed
     * @throws AzureServiceBusException when the entity does not exist, access is denied, or the processor does not
     *     start
     */
    public synchronized void start() {
        if (started || closed) {
            throw new IllegalStateException(
                    "Service Bus subscription '%s' is already started or closed".formatted(subscription.name()));
        }
        // a correlating subscription needs a non-public engine method: an engine without it fails here, not per message
        handler.verifyEngine();
        connection.requireReadable(
                subscription.topic(),
                subscription.queue() != null ? subscription.queue() : subscription.subscription(),
                connection.config().getStartupTimeout());
        ServiceBusProcessorClient created = null;
        try {
            created = subscription.sessions() ? buildSessionProcessor() : buildProcessor();
            created.start();
            if (!created.isRunning()) {
                throw new AzureServiceBusException("the processor is not running after start");
            }
        } catch (RuntimeException e) {
            if (created != null) {
                closeQuietly(created);
            }
            throw new AzureServiceBusException(
                    "Service Bus subscription '%s': the processor for %s did not start: %s"
                            .formatted(subscription.name(), subscription.entity(), Failures.reason(e)),
                    e);
        }
        processor = created;
        started = true;
        LOG.info(
                "Service Bus subscription '{}' started: '{}', {} handler thread(s){}",
                subscription.name(),
                subscription.entity(),
                subscription.concurrency(),
                subscription.sessions() ? ", " + subscription.maxConcurrentSessions() + " session(s)" : "");
    }

    private ServiceBusProcessorClient buildProcessor() {
        ServiceBusClientBuilder.ServiceBusProcessorClientBuilder builder = connection
                .clientBuilder()
                .processor()
                .receiveMode(ServiceBusReceiveMode.PEEK_LOCK)
                .disableAutoComplete()
                .maxConcurrentCalls(subscription.concurrency())
                .prefetchCount(subscription.prefetchCount())
                .maxAutoLockRenewDuration(subscription.maxLockRenewal())
                .drainTimeout(CLIENT_DRAIN_TIMEOUT)
                .processMessage(this::receive)
                .processError(this::onError);
        if (subscription.queue() != null) {
            builder.queueName(subscription.queue());
        } else {
            builder.topicName(subscription.topic()).subscriptionName(subscription.subscription());
        }
        return builder.buildProcessorClient();
    }

    private ServiceBusProcessorClient buildSessionProcessor() {
        ServiceBusClientBuilder.ServiceBusSessionProcessorClientBuilder builder = connection
                .clientBuilder()
                .sessionProcessor()
                .receiveMode(ServiceBusReceiveMode.PEEK_LOCK)
                .disableAutoComplete()
                .maxConcurrentSessions(subscription.maxConcurrentSessions())
                .maxConcurrentCalls(subscription.concurrency())
                .prefetchCount(subscription.prefetchCount())
                .maxAutoLockRenewDuration(subscription.maxLockRenewal())
                .drainTimeout(CLIENT_DRAIN_TIMEOUT)
                .processMessage(this::receive)
                .processError(this::onError);
        if (subscription.queue() != null) {
            builder.queueName(subscription.queue());
        } else {
            builder.topicName(subscription.topic()).subscriptionName(subscription.subscription());
        }
        return builder.buildProcessorClient();
    }

    private void closeQuietly(ServiceBusProcessorClient client) {
        try {
            client.close();
        } catch (RuntimeException e) {
            LOG.warn(
                    "Service Bus subscription '{}': the processor of a failed start did not close cleanly: {}",
                    subscription.name(),
                    Failures.reason(e));
        }
    }

    /** Whether the processor is running and not being stopped; it stops by itself only on an unrecoverable error. */
    public boolean isRunning() {
        ServiceBusProcessorClient current = processor;
        return !stopping && current != null && current.isRunning();
    }

    /**
     * The last error the client reported that it does not recover from by itself (an entity that was deleted, a
     * credential that was revoked). Also logged at ERROR.
     *
     * @return the errors, empty while the processor runs normally
     */
    public List<Throwable> failures() {
        Throwable current = failure;
        return current == null ? List.of() : List.of(current);
    }

    /**
     * Stops the processor gracefully, see the class documentation. Idempotent. An interrupt of the calling thread does
     * not shorten the waits (they keep their bounds and order); it is restored when this method returns.
     *
     * @throws IllegalStateException when called on one of this consumer's handler threads before it was closed: it
     *     would wait for its own handler until the shutdown timeout. The consumer is left running then.
     */
    @Override
    public void close() {
        ServiceBusProcessorClient current;
        synchronized (this) {
            if (closed) {
                return;
            }
            if (HANDLING.get() == this) {
                throw new IllegalStateException(("Service Bus subscription '%s': close() was called on one of its own"
                                + " handler threads, where it would wait for itself; close it from another thread")
                        .formatted(subscription.name()));
            }
            closed = true;
            stopping = true;
            current = processor;
        }
        stopSignal.countDown();
        // an interrupt must not skip the waits: parked handlers released while the client still receives, or a close
        // that returns before its handlers finished, would break the order described above. It is kept for the caller.
        Interrupts interrupts = new Interrupts(Thread.interrupted());
        try {
            if (current != null) {
                long deadline = System.nanoTime() + shutdownTimeout.toNanos();
                try {
                    // the handlers settle or hold their messages (a backoff ends at once) and park; a stuck engine call
                    // is waited for up to the deadline
                    awaitSettled(deadline, interrupts);
                    // ends the receiving while the handlers are parked, so the client asks for no further message; its
                    // own wait for the handlers ends at once (CLIENT_DRAIN_TIMEOUT). Bounded: a stuck client must not
                    // hang
                    runBounded(
                            "stop",
                            current::stop,
                            Math.max(
                                    deadline,
                                    System.nanoTime() + Duration.ofSeconds(5).toNanos()),
                            interrupts);
                } finally {
                    receivingEnded.countDown();
                }
                awaitHandlers(
                        Math.max(
                                deadline,
                                System.nanoTime() + Duration.ofSeconds(1).toNanos()),
                        interrupts);
                runBounded(
                        "close",
                        current::close,
                        Math.max(
                                deadline,
                                System.nanoTime() + Duration.ofSeconds(5).toNanos()),
                        interrupts);
            }
            if (started) {
                LOG.info("Service Bus subscription '{}' stopped", subscription.name());
            }
        } finally {
            if (interrupts.seen) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** Whether the closing thread was interrupted; the waits of {@link #close()} go on regardless. */
    private static final class Interrupts {
        boolean seen;

        Interrupts(boolean seen) {
            this.seen = seen;
        }
    }

    /** Runs the action on its own thread and waits for it until the deadline (System.nanoTime based). */
    private void runBounded(String what, Runnable action, long deadlineNanos, Interrupts interrupts) {
        long startNanos = System.nanoTime();
        Thread thread = new Thread(
                () -> {
                    try {
                        action.run();
                    } catch (RuntimeException e) {
                        LOG.warn(
                                "Service Bus subscription '{}': the processor did not {} cleanly",
                                subscription.name(),
                                what,
                                e);
                    }
                },
                "operaton-servicebus-" + what + "-" + subscription.name());
        thread.setDaemon(true);
        thread.start();
        long left;
        while (thread.isAlive() && (left = deadlineNanos - System.nanoTime()) > 0) {
            try {
                thread.join(Math.max(1, left / 1_000_000));
            } catch (InterruptedException e) {
                interrupts.seen = true;
            }
        }
        if (thread.isAlive()) {
            LOG.warn(
                    "Service Bus subscription '{}': the processor did not {} within {} ms; it goes on in the background",
                    subscription.name(),
                    what,
                    Duration.ofNanos(deadlineNanos - startNanos).toMillis());
        }
    }

    /** Waits until every handler in progress has settled or held its message and parked, or the deadline passed. */
    private void awaitSettled(long deadline, Interrupts interrupts) {
        synchronized (inFlightLock) {
            while (inFlight > parked) {
                long left = deadline - System.nanoTime();
                if (left <= 0) {
                    // awaitHandlers() logs the handlers that still have not finished
                    return;
                }
                try {
                    inFlightLock.wait(Math.max(1, left / 1_000_000));
                } catch (InterruptedException e) {
                    interrupts.seen = true;
                }
            }
        }
    }

    /**
     * Called on the handler thread after its message was settled (or held, when it arrived while stopping) while
     * stopping: holds the client's thread until the client no longer receives. A handler that returned earlier would
     * let the closing client take one more message (often the one just abandoned) that it never hands to a handler, so
     * it would only come back when its lock expires.
     */
    private void park() {
        synchronized (inFlightLock) {
            parked++;
            inFlightLock.notifyAll();
        }
        try {
            // bounded: close() releases it in any case; the margin covers the client's stop after the deadline
            if (!receivingEnded.await(
                    shutdownTimeout.plusSeconds(10).toNanos(), java.util.concurrent.TimeUnit.NANOSECONDS)) {
                LOG.warn(
                        "Service Bus subscription '{}': the processor did not stop receiving within {}; the handler"
                                + " returns",
                        subscription.name(),
                        shutdownTimeout.plusSeconds(10));
            }
        } catch (InterruptedException e) {
            // the client's stop cancels its receiving and may interrupt the handler threads: that is the end of the
            // wait; the flag is cleared by receive()
            Thread.currentThread().interrupt();
        } finally {
            synchronized (inFlightLock) {
                parked--;
            }
        }
    }

    private void awaitHandlers(long deadline, Interrupts interrupts) {
        synchronized (inFlightLock) {
            while (inFlight > 0) {
                long left = deadline - System.nanoTime();
                if (left <= 0) {
                    LOG.warn(
                            "Service Bus subscription '{}': {} handler(s) did not finish within the shutdown timeout"
                                    + " ({}) and the processor's stop; their messages are delivered again when their"
                                    + " locks expire",
                            subscription.name(),
                            inFlight,
                            shutdownTimeout);
                    return;
                }
                try {
                    inFlightLock.wait(Math.max(1, left / 1_000_000));
                } catch (InterruptedException e) {
                    interrupts.seen = true;
                }
            }
        }
    }

    /** Called by the processor on a handler thread, once per delivery. */
    private void receive(ServiceBusReceivedMessageContext context) {
        synchronized (inFlightLock) {
            inFlight++;
        }
        ServiceBusProcessConsumer outer = HANDLING.get();
        HANDLING.set(this);
        try {
            handle(context);
            if (stopping) {
                park();
            }
        } finally {
            if (outer == null) {
                HANDLING.remove();
            } else {
                HANDLING.set(outer);
            }
            clearInterrupt("returning to the client");
            synchronized (inFlightLock) {
                inFlight--;
                inFlightLock.notifyAll();
            }
        }
    }

    /**
     * Clears the interrupt flag of the handler thread, which belongs to the client. An interrupt asks the handler to
     * end its wait (the retry backoff, the parking); once it has, the flag must not reach the client: its blocking
     * settlement would throw at once, and its AMQP I/O, signalled through an NIO pipe, closes the pipe on an interrupted
     * thread ({@code ClosedByInterruptException}), which tears down the whole connection; every message then waits
     * for the reconnect.
     */
    private void clearInterrupt(String where) {
        if (Thread.interrupted()) {
            // the client's stop interrupts every parked handler: expected then, so only DEBUG
            String text = "Service Bus subscription '{}': the handler thread was interrupted; the interrupt ended its"
                    + " wait and is cleared before {}";
            if (stopping) {
                LOG.debug(text, subscription.name(), where);
            } else {
                LOG.info(text, subscription.name(), where);
            }
        }
    }

    private void handle(ServiceBusReceivedMessageContext context) {
        ServiceBusReceivedMessage message = context.getMessage();
        if (stopping) {
            // held, never abandoned: an idle handler slot would receive an abandoned message again at once, and each
            // pass counts a delivery. Its lock is dropped when the client closes (see the class documentation)
            LOG.debug(
                    "Service Bus subscription '{}': message {} arrived while stopping; it is not handled and comes back"
                            + " when its lock expires",
                    subscription.name(),
                    message.getMessageId());
            return;
        }
        InboundMessage inbound = null;
        try {
            try {
                inbound = decode(message);
                handler.handle(inbound);
            } catch (MappingException e) {
                poison(message, e, context);
                return;
            }
        } catch (Exception e) {
            // also a checked exception thrown sneakily (from a script or a delegate): handled like a runtime failure.
            // The stack trace (passed last) starts with the exception's message, which may name the message name or
            // business key but is never built from the payload by this connector
            LOG.warn(
                    "Service Bus subscription '{}': message {} failed in the engine ({}), it is abandoned after the"
                            + " retry backoff ({}, at once when stopping) and will be delivered again",
                    subscription.name(),
                    message.getMessageId(),
                    e.getClass().getName(),
                    subscription.retryBackoff(),
                    e);
            abandonAfterBackoff(message, context);
            return;
        } catch (VirtualMachineError e) {
            // the JVM is broken: never leave the message unsettled (it would only come back after its lock
            // expired), then let the error end the thread
            settle(message, "abandoned", context::abandon);
            throw e;
        } catch (Error e) {
            // Any other Error (a LinkageError or NoClassDefFoundError of a delegate, an AssertionError) must not reach
            // the client: Reactor treats a LinkageError as fatal and kills the scheduler worker, so the consumer would
            // stop receiving. Logged at ERROR and handled like an engine failure.
            LOG.error(
                    "Service Bus subscription '{}': message {} failed in the engine with an error ({}), it is"
                            + " abandoned after the retry backoff ({}) and will be delivered again",
                    subscription.name(),
                    message.getMessageId(),
                    e.getClass().getName(),
                    subscription.retryBackoff(),
                    e);
            abandonAfterBackoff(message, context);
            return;
        }
        settle(message, "completed", context::complete);
    }

    /** Waits the retry backoff and abandons the message. */
    private void abandonAfterBackoff(ServiceBusReceivedMessage message, ServiceBusReceivedMessageContext context) {
        backoff();
        settle(message, "abandoned", context::abandon);
    }

    /**
     * Holds the message of a failed engine call for the retry backoff; the client renews its lock meanwhile, so the
     * message is not delivered to anyone else. A stop or an interrupt ends the wait at once; the interrupt is consumed
     * here (see {@link #clearInterrupt}).
     */
    private void backoff() {
        if (subscription.retryBackoff().isZero()) {
            return;
        }
        try {
            if (stopSignal.await(subscription.retryBackoff().toNanos(), java.util.concurrent.TimeUnit.NANOSECONDS)) {
                LOG.debug("Service Bus subscription '{}': retry backoff ended by stop", subscription.name());
            }
        } catch (InterruptedException e) {
            String text =
                    "Service Bus subscription '{}': retry backoff ended by an interrupt of the handler thread; the"
                            + " message is abandoned now";
            if (stopping) {
                LOG.debug(text, subscription.name());
            } else {
                LOG.info(text, subscription.name());
            }
        }
    }

    /**
     * Settles a message. A settlement that fails (the lock expired, the link broke) is not an engine failure: the
     * message is delivered again, which at-least-once processing allows; it is logged and never thrown, as the
     * processor would only report it again. It never runs with the interrupt flag set: the client's blocking call would
     * throw at once and the message would only come back when its lock expires.
     */
    private void settle(ServiceBusReceivedMessage message, String what, Runnable settlement) {
        clearInterrupt("the settlement");
        try {
            settlement.run();
        } catch (RuntimeException e) {
            LOG.warn(
                    "Service Bus subscription '{}': message {} could not be {} ({}); it will be delivered again",
                    subscription.name(),
                    message.getMessageId(),
                    what,
                    Failures.reason(e),
                    e);
        }
    }

    private void onError(ServiceBusErrorContext context) {
        Throwable error = context.getException();
        boolean transientFailure = error instanceof ServiceBusException sb && sb.isTransient();
        if (stopping) {
            LOG.debug(
                    "Service Bus subscription '{}': error while stopping: {}",
                    subscription.name(),
                    Failures.reason(error));
            return;
        }
        if (transientFailure) {
            LOG.warn(
                    "Service Bus subscription '{}': transient error ({}), the client retries",
                    subscription.name(),
                    Failures.reason(error));
        } else {
            failure = error;
            LOG.error(
                    "Service Bus subscription '{}': error from the Service Bus client in {} ({})",
                    subscription.name(),
                    context.getErrorSource(),
                    Failures.reason(error),
                    error);
        }
    }

    private InboundMessage decode(ServiceBusReceivedMessage message) {
        Long declaredLength = message.getBody().getLength();
        byte[] bytes = null;
        if (declaredLength == null) {
            bytes = message.getBody().toBytes();
            declaredLength = (long) bytes.length;
        }
        if (declaredLength > subscription.maxBodyBytes()) {
            // checked before decoding; the message names the cap and the size, never the body
            throw new MappingException("message %s/%s: the body has %d bytes, more than max-body-bytes (%d)"
                    .formatted(
                            subscription.entity(),
                            message.getMessageId(),
                            declaredLength,
                            subscription.maxBodyBytes()));
        }
        if (bytes == null) {
            bytes = message.getBody().toBytes();
        }
        String body;
        try {
            body = StandardCharsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (CharacterCodingException e) {
            throw new MappingException(
                    "message %s/%s: the body is not valid UTF-8 text"
                            .formatted(subscription.entity(), message.getMessageId()),
                    e);
        }
        Map<String, String> properties = new LinkedHashMap<>();
        message.getApplicationProperties().forEach((name, value) -> {
            if (value != null) {
                properties.put(name, String.valueOf(value));
            }
        });
        return new InboundMessage(
                subscription.entity(),
                message.getMessageId(),
                body,
                properties,
                message.getSubject(),
                message.getContentType(),
                message.getCorrelationId(),
                message.getSessionId(),
                message.getEnqueuedTime() == null
                        ? null
                        : message.getEnqueuedTime().toInstant(),
                message.getDeliveryCount());
    }

    private void poison(
            ServiceBusReceivedMessage message, RuntimeException reason, ServiceBusReceivedMessageContext context) {
        switch (subscription.onPoison()) {
            case DROP -> {
                LOG.error(
                        "Service Bus subscription '{}': message {} dropped as poison: {}",
                        subscription.name(),
                        message.getMessageId(),
                        reason.toString());
                settle(message, "completed", context::complete);
            }
            case ABANDON -> {
                LOG.error(
                        "Service Bus subscription '{}': message {} is poison and abandoned: {}",
                        subscription.name(),
                        message.getMessageId(),
                        reason.toString());
                settle(message, "abandoned", context::abandon);
            }
            case DEAD_LETTER -> {
                String description = reason.toString();
                if (description.length() > MAX_DESCRIPTION) {
                    description = description.substring(0, MAX_DESCRIPTION);
                }
                DeadLetterOptions options = new DeadLetterOptions()
                        .setDeadLetterReason(DEAD_LETTER_REASON)
                        .setDeadLetterErrorDescription(description);
                LOG.error(
                        "Service Bus subscription '{}': message {} is poison and moved to the dead-letter queue: {}",
                        subscription.name(),
                        message.getMessageId(),
                        reason.toString());
                settle(message, "dead-lettered", () -> context.deadLetter(options));
            }
        }
    }
}
