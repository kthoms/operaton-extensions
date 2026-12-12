/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub.inbound;

import com.google.api.core.ApiService;
import com.google.api.gax.batching.FlowControlSettings;
import com.google.api.gax.batching.FlowController;
import com.google.api.gax.core.FixedExecutorProvider;
import com.google.cloud.pubsub.v1.AckReplyConsumer;
import com.google.cloud.pubsub.v1.Publisher;
import com.google.cloud.pubsub.v1.Subscriber;
import com.google.pubsub.v1.ProjectSubscriptionName;
import com.google.pubsub.v1.PubsubMessage;
import com.google.pubsub.v1.TopicName;
import io.github.kthoms.operaton.connector.gcppubsub.GcpConnection;
import io.github.kthoms.operaton.connector.gcppubsub.GcpPubSubException;
import io.github.kthoms.operaton.connector.gcppubsub.internal.Failures;
import io.github.kthoms.operaton.connector.gcppubsub.internal.LongText;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Pulls the subscription of one {@link InboundSubscription} and applies each message to the engine (start a process,
 * correlate a message).
 *
 * <p>Threading: the Pub/Sub {@link Subscriber} streams the messages and hands each one to one of {@code concurrency}
 * handler threads; a message is handled by exactly one thread, and messages that carry the same ordering key are
 * handled one after the other in publish order when the subscription has message ordering enabled. The instance
 * itself is thread-safe for {@link #start()}, {@link #close()} and the status methods.
 *
 * <p><b>Acknowledgement.</b> A message is acknowledged only after the engine call succeeded (or the message was
 * dead-lettered or dropped as poison). When the engine call fails, the message is negatively acknowledged ({@code
 * nack}): Pub/Sub redelivers it according to the subscription's retry policy and, when the subscription has a
 * dead-letter policy, moves it to the dead-letter topic after {@code maxDeliveryAttempts}. This yields at-least-once
 * processing: a crash after the engine call and before the acknowledgement was delivered processes the message again,
 * and Pub/Sub may redeliver a message even after it was acknowledged. While a message is handled, the client extends
 * its acknowledgement deadline up to {@code maxAckExtension}; an engine call that takes longer is redelivered and
 * runs twice.
 *
 * <p><b>Shutdown</b> ({@link #close()}): no new messages are pulled; messages that were received but not yet handled
 * are negatively acknowledged, the message in progress finishes first.
 */
public final class PubSubProcessConsumer implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(PubSubProcessConsumer.class);

    /** Default time {@link #close()} waits for the handlers. */
    public static final Duration DEFAULT_SHUTDOWN_TIMEOUT = Duration.ofSeconds(30);

    /** Message attributes added to a dead-lettered message. */
    public static final String DLQ_REASON = "x-dlq-reason";

    public static final String DLQ_SUBSCRIPTION = "x-dlq-subscription";
    public static final String DLQ_MESSAGE_ID = "x-dlq-message-id";

    private static final String DELETED_SCHEMA = "_deleted-schema_";
    private static final long START_TIMEOUT_SECONDS = 60;
    private static final long DEAD_LETTER_PUBLISH_SECONDS = 30;

    private final InboundSubscription subscription;
    private final GcpConnection connection;
    private final MessageHandler handler;
    private final Duration shutdownTimeout;
    private volatile boolean stopping;
    // started, starting and closed are guarded by this object's monitor, which is never held across a network call or a
    // wait: a close() must be able to reach a start() that is still running
    private boolean started;
    private boolean starting;
    private boolean closed;

    private volatile ProjectSubscriptionName subscriptionName;
    private volatile TopicName deadLetterTopic;
    private volatile Subscriber subscriber;
    private volatile ScheduledExecutorService executor;
    private volatile Throwable failure;

    private PubSubProcessConsumer(
            InboundSubscription subscription,
            GcpConnection connection,
            MessageHandler handler,
            Duration shutdownTimeout) {
        this.subscription = subscription;
        this.connection = connection;
        this.handler = handler;
        this.shutdownTimeout = shutdownTimeout;
    }

    /**
     * Creates the consumer with the default {@code string-variable-limit} (2000) and no engine configuration: a mapped
     * text over the limit is poison, because without the configuration the consumer cannot tell that the engine can
     * store a JSON object value. Use the overload with the limit and the configuration for that.
     */
    public static PubSubProcessConsumer create(
            InboundSubscription subscription,
            GcpConnection connection,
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
     * @param connection the Google Cloud connection the subscription pulls through
     * @param runtimeService the engine's runtime service
     * @param stringVariableLimit the longest mapped text stored as a string variable, 1 to 4000; a longer one is stored
     *     as a JSON object value (needs Spin JSON in the engine)
     * @param engineConfiguration the configuration of that engine, which says whether it can store a JSON object value
     * @param shutdownTimeout how long {@link #close()} waits for the handlers
     * @return the consumer
     */
    public static PubSubProcessConsumer create(
            InboundSubscription subscription,
            GcpConnection connection,
            RuntimeService runtimeService,
            int stringVariableLimit,
            ProcessEngineConfigurationImpl engineConfiguration,
            Duration shutdownTimeout) {
        Objects.requireNonNull(subscription, "subscription");
        Objects.requireNonNull(connection, "connection");
        Objects.requireNonNull(runtimeService, "runtimeService");
        Objects.requireNonNull(shutdownTimeout, "shutdownTimeout");
        return new PubSubProcessConsumer(
                subscription,
                connection,
                new MessageHandler(subscription, runtimeService, stringVariableLimit, engineConfiguration),
                shutdownTimeout);
    }

    public InboundSubscription subscription() {
        return subscription;
    }

    /**
     * Checks that the subscription (and the dead-letter topic) exist and starts pulling.
     *
     * @throws IllegalStateException when already started or closed
     * @throws GcpPubSubException when a subscription or topic does not exist, access is denied, or the subscriber
     *     does not start
     */
    public void start() {
        synchronized (this) {
            if (started || starting || closed) {
                throw new IllegalStateException(
                        "Pub/Sub subscription '%s' is already started or closed".formatted(subscription.name()));
            }
            starting = true;
        }
        try {
            doStart();
        } finally {
            synchronized (this) {
                starting = false;
            }
        }
    }

    private void doStart() {
        handler.verifyEngine();
        subscriptionName = connection.subscription(subscription.subscription());
        com.google.pubsub.v1.Subscription remote = connection.readSubscription(subscriptionName);
        if (subscription.onPoison() == PoisonHandling.DEAD_LETTER) {
            deadLetterTopic = connection.topic(subscription.deadLetterTopic());
            if (deadLetterTopic.toString().equals(remote.getTopic())) {
                // the consumer would receive its own dead letters again, forever
                throw new GcpPubSubException(
                        "Pub/Sub subscription '%s': the dead-letter topic '%s' is the topic that subscription '%s' is attached to"
                                .formatted(subscription.name(), deadLetterTopic, subscriptionName));
            }
            checkNoSchema(subscription.name(), deadLetterTopic, connection.requireTopic(deadLetterTopic));
        }
        AtomicInteger threadNumber = new AtomicInteger();
        ScheduledThreadPoolExecutor pool = new ScheduledThreadPoolExecutor(subscription.concurrency(), runnable -> {
            Thread thread = new Thread(
                    runnable, "operaton-pubsub-" + subscription.name() + "-" + threadNumber.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        });
        executor = pool;
        try {
            FlowControlSettings flowControl = FlowControlSettings.newBuilder()
                    .setMaxOutstandingElementCount((long) subscription.maxOutstandingMessages())
                    .setLimitExceededBehavior(FlowController.LimitExceededBehavior.Block)
                    .build();
            subscriber = connection.newSubscriber(
                    subscriptionName,
                    this::receive,
                    builder -> builder.setExecutorProvider(FixedExecutorProvider.create(pool))
                            .setFlowControlSettings(flowControl)
                            .setMaxAckExtensionPeriodDuration(subscription.maxAckExtension()));
            subscriber.addListener(
                    new ApiService.Listener() {
                        @Override
                        public void failed(ApiService.State from, Throwable error) {
                            failure = error;
                            if (stopping) {
                                LOG.warn(
                                        "Pub/Sub subscription '{}': the subscriber failed while stopping",
                                        subscription.name(),
                                        error);
                            } else {
                                LOG.error(
                                        "Pub/Sub subscription '{}': the subscriber stopped after an unrecoverable"
                                                + " error",
                                        subscription.name(),
                                        error);
                            }
                        }
                    },
                    Runnable::run);
            subscriber.startAsync().awaitRunning(START_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (TimeoutException | RuntimeException e) {
            abandonStart();
            throw new GcpPubSubException(
                    "Pub/Sub subscription '%s': the subscriber for '%s' did not start: %s"
                            .formatted(subscription.name(), subscriptionName, Failures.reason(e)),
                    e);
        }
        boolean closedMeanwhile;
        synchronized (this) {
            closedMeanwhile = closed;
            started = !closed;
        }
        if (closedMeanwhile) {
            // close() ran while this start was running and may have missed the subscriber created since
            abandonStart();
            throw new IllegalStateException(
                    "Pub/Sub subscription '%s' was stopped while it started".formatted(subscription.name()));
        }
        LOG.info(
                "Pub/Sub subscription '{}' started: '{}', {} handler thread(s), at most {} outstanding message(s)",
                subscription.name(),
                subscriptionName,
                subscription.concurrency(),
                subscription.maxOutstandingMessages());
    }

    /**
     * A dead-letter topic with a schema rejects the messages that do not conform, and poison messages are malformed by
     * definition: every dead-letter publish would fail.
     */
    static void checkNoSchema(String subscriptionName, TopicName deadLetterTopic, com.google.pubsub.v1.Topic topic) {
        String schema = topic.getSchemaSettings().getSchema();
        if (!schema.isBlank() && !schema.equals(DELETED_SCHEMA)) {
            throw new GcpPubSubException(
                    "Pub/Sub subscription '%s': the dead-letter topic '%s' has the schema '%s'; poison messages do not conform to a schema, use a topic without one"
                            .formatted(subscriptionName, deadLetterTopic, schema));
        }
    }

    /** Undoes a start that failed, so that {@link #start()} can be called again without a second subscriber. */
    private void abandonStart() {
        Subscriber failed = subscriber;
        subscriber = null;
        if (failed != null) {
            try {
                failed.stopAsync().awaitTerminated(shutdownTimeout.toMillis(), TimeUnit.MILLISECONDS);
            } catch (TimeoutException | IllegalStateException e) {
                LOG.warn(
                        "Pub/Sub subscription '{}': the subscriber of a failed start did not stop cleanly: {}",
                        subscription.name(),
                        Failures.reason(e));
            }
        }
        shutdownExecutor();
        executor = null;
        failure = null;
    }

    /** Whether the subscriber is running; it stops by itself only on an unrecoverable error. */
    public boolean isRunning() {
        Subscriber current = subscriber;
        return current != null && current.isRunning();
    }

    /**
     * The unrecoverable error that stopped the subscriber, if any. Also logged at ERROR.
     *
     * @return the errors, empty while the subscriber runs normally
     */
    public java.util.List<Throwable> failures() {
        Throwable current = failure;
        return current == null ? java.util.List.of() : java.util.List.of(current);
    }

    /** Stops the subscriber gracefully, see the class documentation. Idempotent. */
    @Override
    public void close() {
        boolean wasStarted;
        synchronized (this) {
            if (closed) {
                return;
            }
            closed = true;
            stopping = true;
            wasStarted = started;
        }
        Subscriber current = subscriber;
        if (current != null) {
            try {
                current.stopAsync().awaitTerminated(shutdownTimeout.toMillis(), TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                LOG.warn(
                        "Pub/Sub subscription '{}': the subscriber did not stop within {}",
                        subscription.name(),
                        shutdownTimeout);
            } catch (IllegalStateException e) {
                LOG.warn(
                        "Pub/Sub subscription '{}': the subscriber had failed before it was stopped",
                        subscription.name(),
                        e);
            }
        }
        shutdownExecutor();
        if (wasStarted) {
            LOG.info("Pub/Sub subscription '{}' stopped", subscription.name());
        }
    }

    private void shutdownExecutor() {
        ScheduledExecutorService pool = executor;
        if (pool == null) {
            return;
        }
        pool.shutdown();
        try {
            if (!pool.awaitTermination(shutdownTimeout.toMillis(), TimeUnit.MILLISECONDS)) {
                LOG.warn(
                        "Pub/Sub subscription '{}': a handler did not finish within {}, interrupting",
                        subscription.name(),
                        shutdownTimeout);
                pool.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            pool.shutdownNow();
        }
    }

    /** Called by the subscriber on a handler thread, once per delivery. */
    private void receive(PubsubMessage message, AckReplyConsumer consumer) {
        if (stopping) {
            consumer.nack();
            return;
        }
        try {
            InboundMessage inbound;
            try {
                inbound = decode(message);
                handler.handle(inbound);
            } catch (MappingException e) {
                poison(message, e, consumer);
                return;
            }
            consumer.ack();
        } catch (RuntimeException e) {
            // the stack trace (passed last) starts with the exception's message, which may name the message name or
            // business key but is never built from the payload by this connector
            LOG.warn(
                    "Pub/Sub subscription '{}': message {} failed in the engine ({}), it is negatively acknowledged and"
                            + " will be redelivered",
                    subscription.name(),
                    message.getMessageId(),
                    e.getClass().getName(),
                    e);
            consumer.nack();
        } catch (Error e) {
            // never leave the message unanswered, it would only be redelivered after the deadline
            consumer.nack();
            throw e;
        }
    }

    private InboundMessage decode(PubsubMessage message) {
        String body;
        try {
            body = StandardCharsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(message.getData().toByteArray()))
                    .toString();
        } catch (CharacterCodingException e) {
            throw new MappingException(
                    "message %s/%s: the data is not valid UTF-8 text"
                            .formatted(subscriptionName.getSubscription(), message.getMessageId()),
                    e);
        }
        Instant publishTime = message.hasPublishTime()
                ? Instant.ofEpochSecond(
                        message.getPublishTime().getSeconds(),
                        message.getPublishTime().getNanos())
                : null;
        return new InboundMessage(
                subscriptionName.toString(),
                message.getMessageId(),
                body,
                message.getAttributesMap(),
                message.getOrderingKey(),
                publishTime);
    }

    private void poison(PubsubMessage message, RuntimeException reason, AckReplyConsumer consumer) {
        switch (subscription.onPoison()) {
            case DROP -> {
                LOG.error(
                        "Pub/Sub subscription '{}': message {} dropped as poison: {}",
                        subscription.name(),
                        message.getMessageId(),
                        reason.toString());
                consumer.ack();
            }
            case NACK -> {
                LOG.error(
                        "Pub/Sub subscription '{}': message {} is poison and negatively acknowledged: {}",
                        subscription.name(),
                        message.getMessageId(),
                        reason.toString());
                consumer.nack();
            }
            case DEAD_LETTER -> deadLetter(message, reason, consumer);
        }
    }

    private static String publishTime(PubsubMessage message) {
        return message.hasPublishTime()
                ? Instant.ofEpochSecond(
                                message.getPublishTime().getSeconds(),
                                message.getPublishTime().getNanos())
                        .toString()
                : "unknown";
    }

    /**
     * The copy can never be built (it exceeds the message size limit): retrying would redeliver the message in a
     * loop, so it is acknowledged and lost, loudly. The full subscription name and the publish time are what a seek
     * on a subscription with retain-acked-messages needs to recover it; the payload is never logged.
     */
    void acknowledgeUncopyable(
            PubsubMessage message, RuntimeException reason, RuntimeException buildFailure, AckReplyConsumer consumer) {
        LOG.error(
                "Pub/Sub subscription '{}' ({}): message {} (published {}) is poison ({}) and cannot be copied to"
                        + " the dead-letter topic '{}' ({}); it is acknowledged and lost",
                subscription.name(),
                subscriptionName,
                message.getMessageId(),
                publishTime(message),
                reason.toString(),
                deadLetterTopic,
                Failures.reason(buildFailure),
                buildFailure);
        consumer.ack();
    }

    private void deadLetter(PubsubMessage message, RuntimeException reason, AckReplyConsumer consumer) {
        DeadLetterMessage.Built built;
        try {
            built = DeadLetterMessage.build(message, reason.toString(), subscriptionName.toString());
        } catch (RuntimeException e) {
            acknowledgeUncopyable(message, reason, e, consumer);
            return;
        }
        if (built.dropped() > 0 || built.shortened() > 0) {
            LOG.warn(
                    "Pub/Sub subscription '{}': the dead letter of message {} is incomplete: {} attribute(s) not"
                            + " copied, {} value(s) shortened (see attribute {})",
                    subscription.name(),
                    message.getMessageId(),
                    built.dropped(),
                    built.shortened(),
                    DeadLetterMessage.DLQ_TRUNCATED);
        }
        try {
            Publisher publisher = connection.publisher(deadLetterTopic);
            publisher.publish(built.message()).get(DEAD_LETTER_PUBLISH_SECONDS, TimeUnit.SECONDS);
        } catch (ExecutionException | TimeoutException | RuntimeException e) {
            // every failure of the publish is retried by redelivery, bounded by the subscription's own retry and
            // dead-letter policy: a rejection by the topic (permissions, schema) is fixed on the topic, and the
            // message must still be there then
            LOG.error(
                    "Pub/Sub subscription '{}': message {} is poison ({}) but could not be published to the"
                            + " dead-letter topic '{}' ({}, {}); it is negatively acknowledged",
                    subscription.name(),
                    message.getMessageId(),
                    reason.toString(),
                    deadLetterTopic,
                    Failures.reason(e),
                    Failures.cause(e).getClass().getName(),
                    e);
            consumer.nack();
            return;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOG.warn(
                    "Pub/Sub subscription '{}': interrupted while publishing the dead letter of message {} to '{}';"
                            + " it is negatively acknowledged",
                    subscription.name(),
                    message.getMessageId(),
                    deadLetterTopic);
            consumer.nack();
            return;
        }
        LOG.error(
                "Pub/Sub subscription '{}': message {} dead-lettered to '{}': {}",
                subscription.name(),
                message.getMessageId(),
                deadLetterTopic,
                reason.toString());
        consumer.ack();
    }
}
