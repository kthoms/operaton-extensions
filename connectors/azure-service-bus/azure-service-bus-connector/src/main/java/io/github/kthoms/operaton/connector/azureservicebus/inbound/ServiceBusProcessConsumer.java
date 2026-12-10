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
 * <p><b>Shutdown</b> ({@link #close()}): no new messages are received; messages that were received but not yet handled
 * are abandoned, the messages in progress finish first (up to the shutdown timeout).
 */
public final class ServiceBusProcessConsumer implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(ServiceBusProcessConsumer.class);

    /** Default time {@link #close()} waits for the handlers. */
    public static final Duration DEFAULT_SHUTDOWN_TIMEOUT = Duration.ofSeconds(30);

    /** The dead-letter reason of a poison message. */
    public static final String DEAD_LETTER_REASON = "operaton-mapping-failure";

    private static final int MAX_DESCRIPTION = 1000;

    private final InboundSubscription subscription;
    private final AzureConnection connection;
    private final MessageHandler handler;
    private final Duration shutdownTimeout;
    private final Object inFlightLock = new Object();
    private int inFlight;
    private volatile boolean stopping;
    /** Released by {@link #close()}: ends every retry backoff at once. */
    private final java.util.concurrent.CountDownLatch stopSignal = new java.util.concurrent.CountDownLatch(1);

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
        this.shutdownTimeout = shutdownTimeout;
    }

    /**
     * Creates the consumer; nothing is started yet.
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
        Objects.requireNonNull(subscription, "subscription");
        Objects.requireNonNull(connection, "connection");
        Objects.requireNonNull(runtimeService, "runtimeService");
        Objects.requireNonNull(shutdownTimeout, "shutdownTimeout");
        return create(subscription, connection, new MessageHandler(subscription, runtimeService), shutdownTimeout);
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

    /** Stops the processor gracefully, see the class documentation. Idempotent. */
    @Override
    public void close() {
        ServiceBusProcessorClient current;
        synchronized (this) {
            if (closed) {
                return;
            }
            closed = true;
            stopping = true;
            current = processor;
        }
        stopSignal.countDown();
        if (current != null) {
            long deadline = System.nanoTime() + shutdownTimeout.toNanos();
            // stop() of the client may wait for the handlers, which a stuck engine call never ends: bound it
            runBounded("stop", current::stop, deadline);
            awaitHandlers(deadline);
            runBounded(
                    "close",
                    current::close,
                    Math.max(deadline, System.nanoTime() + Duration.ofSeconds(5).toNanos()));
        }
        if (started) {
            LOG.info("Service Bus subscription '{}' stopped", subscription.name());
        }
    }

    /** Runs the action on its own thread and waits for it until the deadline (System.nanoTime based). */
    private void runBounded(String what, Runnable action, long deadlineNanos) {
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
        try {
            thread.join(Math.max(1, (deadlineNanos - System.nanoTime()) / 1_000_000));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        if (thread.isAlive()) {
            LOG.warn(
                    "Service Bus subscription '{}': the processor did not {} within {}; it goes on in the background",
                    subscription.name(),
                    what,
                    shutdownTimeout);
        }
    }

    private void awaitHandlers(long deadline) {
        synchronized (inFlightLock) {
            while (inFlight > 0) {
                long left = deadline - System.nanoTime();
                if (left <= 0) {
                    LOG.warn(
                            "Service Bus subscription '{}': {} handler(s) did not finish within {}; their messages"
                                    + " are delivered again",
                            subscription.name(),
                            inFlight,
                            shutdownTimeout);
                    return;
                }
                try {
                    inFlightLock.wait(Math.max(1, left / 1_000_000));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    /** Called by the processor on a handler thread, once per delivery. */
    private void receive(ServiceBusReceivedMessageContext context) {
        synchronized (inFlightLock) {
            inFlight++;
        }
        try {
            handle(context);
        } finally {
            synchronized (inFlightLock) {
                inFlight--;
                inFlightLock.notifyAll();
            }
        }
    }

    private void handle(ServiceBusReceivedMessageContext context) {
        ServiceBusReceivedMessage message = context.getMessage();
        if (stopping) {
            settle(message, "abandoned (stopping)", context::abandon);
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

    /**
     * Waits the retry backoff and abandons the message. The blocking abandon must not run with the interrupt flag set
     * (the client's blocking call would throw at once and the message would only come back when its lock expires), so
     * the flag is cleared for it and restored afterwards.
     */
    private void abandonAfterBackoff(ServiceBusReceivedMessage message, ServiceBusReceivedMessageContext context) {
        boolean interrupted = backoff();
        interrupted |= Thread.interrupted();
        try {
            settle(message, "abandoned", context::abandon);
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /**
     * Holds the message of a failed engine call for the retry backoff; the client renews its lock meanwhile, so the
     * message is not delivered to anyone else. A stop ends the wait at once.
     *
     * @return whether the thread was interrupted during the wait (the flag is cleared; the caller restores it)
     */
    private boolean backoff() {
        if (subscription.retryBackoff().isZero()) {
            return false;
        }
        try {
            if (stopSignal.await(subscription.retryBackoff().toNanos(), java.util.concurrent.TimeUnit.NANOSECONDS)) {
                LOG.debug("Service Bus subscription '{}': retry backoff ended by stop", subscription.name());
            }
            return false;
        } catch (InterruptedException e) {
            // abandon now; the thread's owner asked it to end
            return true;
        }
    }

    /**
     * Settles a message. A settlement that fails (the lock expired, the link broke) is not an engine failure: the
     * message is delivered again, which at-least-once processing allows; it is logged and never thrown, as the
     * processor would only report it again.
     */
    private void settle(ServiceBusReceivedMessage message, String what, Runnable settlement) {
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
        String body;
        try {
            body = StandardCharsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(message.getBody().toBytes()))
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
