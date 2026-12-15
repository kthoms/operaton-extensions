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
package io.github.kthoms.operaton.connector.nats.consumer;

import io.github.kthoms.operaton.connector.nats.internal.HeaderValues;
import io.github.kthoms.operaton.connector.nats.internal.LongText;
import io.github.kthoms.operaton.connector.nats.internal.Values;
import io.github.kthoms.operaton.connector.nats.server.NatsConnectionException;
import io.github.kthoms.operaton.connector.nats.server.NatsServer;
import io.nats.client.Connection;
import io.nats.client.ConsumerContext;
import io.nats.client.JetStream;
import io.nats.client.JetStreamApiException;
import io.nats.client.JetStreamManagement;
import io.nats.client.JetStreamOptions;
import io.nats.client.JetStreamStatusCheckedException;
import io.nats.client.Message;
import io.nats.client.PublishOptions;
import io.nats.client.StreamContext;
import io.nats.client.api.AckPolicy;
import io.nats.client.api.ConsumerConfiguration;
import io.nats.client.api.DeliverPolicy;
import io.nats.client.impl.Headers;
import io.nats.client.impl.NatsJetStreamMetaData;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Pulls the durable JetStream consumer of one {@link NatsSubscription} and applies each message to the engine (start
 * a process, correlate a message).
 *
 * <p>Threading: {@code concurrency} workers, each with its own thread and consumer context on the server's shared,
 * self-reconnecting connection; a message is handled by exactly one thread. The instance is thread-safe for
 * {@link #start()}, {@link #close()} and the status methods.
 *
 * <p>Acknowledgement: a message is acknowledged (and the acknowledgement confirmed by the server) only after the
 * engine call succeeded, or after it was dead-lettered as poison. An engine failure is retried in place with
 * exponential back-off while the message stays unacknowledged (the consumer sends {@code in progress} signals so
 * that the server does not redeliver it meanwhile); after {@code maxAttempts} the message is poison: published to the
 * dead-letter subject with {@code Dlt-*} headers, terminated, or negatively acknowledged for the consumer's own
 * redelivery limit. A crash between the engine commit and the acknowledgement, or an acknowledgement that the server
 * did not confirm, redelivers the message, so processing is at-least-once: make starts idempotent (business key) and
 * correlation tolerant. A message that fails unexpectedly (not an engine failure) is negatively acknowledged and,
 * once the server's delivery count reaches {@code maxAttempts}, is poison too. A worker reopens its consumer after a
 * failure (the {@code recoveryInterval} of the server), also when the server was unreachable at {@link #start()};
 * it stops for good after a failure that retrying does not fix (unknown stream or consumer, rejected consumer
 * configuration, rejected credentials), which is logged at ERROR and shown by {@link #failures()}.
 *
 * <p>Shutdown ({@link #close()}): the workers finish the message in progress and acknowledge it; a message that has
 * been pulled but not started is negatively acknowledged.
 */
public final class NatsProcessConsumer implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(NatsProcessConsumer.class);

    /** Default time {@link #close()} waits for the messages in progress. */
    public static final Duration DEFAULT_SHUTDOWN_TIMEOUT = Duration.ofSeconds(15);

    /** Header names added to a dead-lettered message. */
    public static final String DLT_REASON = "Dlt-Reason";

    public static final String DLT_SUBSCRIPTION = "Dlt-Subscription";
    public static final String DLT_ORIGINAL_SUBJECT = "Dlt-Original-Subject";
    public static final String DLT_ORIGINAL_STREAM = "Dlt-Original-Stream";
    public static final String DLT_ORIGINAL_SEQUENCE = "Dlt-Original-Sequence";

    /**
     * Comma-separated names of the copied original headers whose values the connector had to percent-encode (a
     * value the client library refuses, such as raw non-ASCII bytes from another publisher). Absent when none.
     */
    public static final String DLT_ENCODED_HEADERS = "Dlt-Encoded-Headers";

    /**
     * Names the parts of a dead letter that were shrunk to fit ({@code headers}: the copied original headers were
     * dropped; {@code values}: a Dlt value or the {@code Dlt-Encoded-Headers} list was cut), comma-separated. Absent
     * when nothing was shrunk.
     */
    public static final String DLT_TRUNCATED = "Dlt-Truncated";

    /** JetStream API error code: the message is larger than the stream's {@code max_msg_size}. */
    private static final int JS_MESSAGE_EXCEEDS_MAXIMUM = 10054;

    /** Longest part of the subscription name in the dead letter's {@code Nats-Msg-Id}. */
    private static final int MSG_ID_NAME_LENGTH = 64;

    /** Room for the {@code Nats-Msg-Id} header and protocol framing in the size check of a dead letter. */
    private static final int DEAD_LETTER_SLACK = 512;

    /** How long a pull waits for a message; the client library does not accept less than one second. */
    private static final Duration POLL = Duration.ofSeconds(1);

    /** A pull that returns without a message faster than this is paused, so a failing pull cannot spin. */
    private static final long MIN_POLL_NANOS = TimeUnit.MILLISECONDS.toNanos(200);

    /** How long to wait for the server to confirm an acknowledgement or a dead letter. */
    private static final Duration CONFIRM_TIMEOUT = Duration.ofSeconds(5);

    private final NatsSubscription subscription;
    private final NatsServer server;
    private final MessageHandler handler;
    private final Duration shutdownTimeout;
    private final List<Worker> workers = new CopyOnWriteArrayList<>();
    private final ScheduledExecutorService keepAlive;

    private boolean started;
    private boolean closed;

    private NatsProcessConsumer(
            NatsSubscription subscription,
            NatsServer server,
            RuntimeService runtimeService,
            Duration shutdownTimeout,
            int stringVariableLimit,
            ProcessEngineConfigurationImpl configuration) {
        this.subscription = subscription;
        this.server = server;
        this.handler = new MessageHandler(subscription, runtimeService, stringVariableLimit, configuration);
        this.shutdownTimeout = shutdownTimeout;
        ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1, runnable -> {
            Thread thread = new Thread(runnable, "nats-" + subscription.name() + "-keepalive");
            thread.setDaemon(true);
            return thread;
        });
        executor.setRemoveOnCancelPolicy(true);
        this.keepAlive = executor;
    }

    /**
     * Creates the consumer; nothing is started yet.
     *
     * @param subscription the subscription
     * @param server the server the subscription consumes from; also used to publish dead letters
     * @param runtimeService the engine's runtime service
     * @param shutdownTimeout how long {@link #close()} waits for the messages in progress
     */
    public static NatsProcessConsumer create(
            NatsSubscription subscription, NatsServer server, RuntimeService runtimeService, Duration shutdownTimeout) {
        return create(
                subscription, server, runtimeService, shutdownTimeout, LongText.DEFAULT_STRING_VARIABLE_LIMIT, null);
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
    public static NatsProcessConsumer create(
            NatsSubscription subscription,
            NatsServer server,
            RuntimeService runtimeService,
            Duration shutdownTimeout,
            int stringVariableLimit,
            ProcessEngineConfigurationImpl configuration) {
        Objects.requireNonNull(subscription, "subscription");
        Objects.requireNonNull(server, "server");
        Objects.requireNonNull(runtimeService, "runtimeService");
        Objects.requireNonNull(shutdownTimeout, "shutdownTimeout");
        if (shutdownTimeout.isZero() || shutdownTimeout.isNegative()) {
            throw new IllegalArgumentException(
                    "NATS subscription '%s': the shutdown timeout must be positive".formatted(subscription.name()));
        }
        return new NatsProcessConsumer(
                subscription, server, runtimeService, shutdownTimeout, stringVariableLimit, configuration);
    }

    public NatsSubscription subscription() {
        return subscription;
    }

    /**
     * Creates or binds the durable consumer (which verifies the connection, the credentials, the stream and the
     * consumer configuration), checks that a stream stores the dead-letter subject, and starts the workers.
     *
     * <p>A server that is unreachable (or fails for a reason that may pass) does not fail the start: the workers keep
     * trying every {@code recoveryInterval}. A failure that retrying does not fix does.
     *
     * @throws IllegalStateException when already started or closed, or the stream, the consumer or the dead-letter
     *     subject is not usable
     * @throws NatsConnectionException when the credentials are rejected
     */
    public synchronized void start() {
        if (started || closed) {
            throw new IllegalStateException(
                    "NATS subscription '%s' is already started or closed".formatted(subscription.name()));
        }
        // a correlating subscription needs a non-public engine method: an engine without it fails here, not per message
        handler.verifyEngine();
        try {
            checkDeadLetterSubject();
            for (int i = 0; i < subscription.concurrency(); i++) {
                Worker worker = new Worker(i);
                workers.add(worker);
                try {
                    worker.open();
                } catch (NatsConnectionException | IOException | JetStreamApiException | IllegalStateException e) {
                    if (isFatal(e)) {
                        throw e;
                    }
                    LOG.warn(
                            "NATS subscription '{}': server {} is not usable now, consumer {} keeps trying every {}: {}",
                            subscription.name(),
                            server.config().describe(),
                            i,
                            server.config().recoveryInterval(),
                            e.getMessage());
                }
            }
        } catch (IOException | JetStreamApiException e) {
            abortWorkers();
            throw cannotConsume(e);
        } catch (RuntimeException e) {
            abortWorkers();
            throw e;
        }
        workers.forEach(Worker::startThread);
        started = true;
        LOG.info(
                "NATS subscription '{}' started: stream '{}', durable consumer '{}' on server {}, {} worker(s)",
                subscription.name(),
                subscription.stream(),
                subscription.durable(),
                server.config().describe(),
                workers.size());
    }

    private void abortWorkers() {
        workers.forEach(Worker::abort);
        workers.clear();
    }

    private IllegalStateException cannotConsume(Exception cause) {
        return new IllegalStateException(
                "NATS subscription '%s': cannot consume durable consumer '%s' of stream '%s' on server %s: %s"
                        .formatted(
                                subscription.name(),
                                subscription.durable(),
                                subscription.stream(),
                                server.config().describe(),
                                cause.getMessage()),
                cause);
    }

    /**
     * A dead letter that no stream stores would fail only when the first poison message arrives; fail at the start.
     * An unreachable server skips the check (the worker retries opening, a failing dead letter is logged then).
     */
    private void checkDeadLetterSubject() throws JetStreamApiException {
        if (subscription.onPoison() != PoisonHandling.DEAD_LETTER) {
            return;
        }
        JetStreamManagement management;
        try {
            management = server.connection().jetStreamManagement();
        } catch (NatsConnectionException e) {
            if (e.isFatal()) {
                throw e;
            }
            LOG.warn(
                    "NATS subscription '{}': cannot check the dead-letter subject now: {}",
                    subscription.name(),
                    e.getMessage());
            return;
        } catch (IOException e) {
            LOG.warn(
                    "NATS subscription '{}': cannot check the dead-letter subject now: {}",
                    subscription.name(),
                    e.toString());
            return;
        }
        checkDeadLetterSubject(management);
    }

    /**
     * Asks the server which stream stores the dead-letter subject. A failure of the JetStream API that retrying may
     * fix (a 5xx: leader election, JetStream not yet ready) is logged and passes, like an unreachable server; a 4xx
     * is a client error and fails.
     */
    void checkDeadLetterSubject(JetStreamManagement management) throws JetStreamApiException {
        try {
            if (management.getStreamNames(subscription.deadLetterSubject()).isEmpty()) {
                throw new IllegalStateException(
                        "NATS subscription '%s': no stream stores the dead-letter subject '%s' on server %s; create one or choose onPoison TERMINATE or REJECT"
                                .formatted(
                                        subscription.name(),
                                        subscription.deadLetterSubject(),
                                        server.config().describe()));
            }
        } catch (JetStreamApiException e) {
            if (isFatal(e)) {
                throw e;
            }
            LOG.warn(
                    "NATS subscription '{}': cannot check the dead-letter subject now: JetStream error code {}, api error {}",
                    subscription.name(),
                    e.getErrorCode(),
                    e.getApiErrorCode());
        } catch (IOException e) {
            LOG.warn(
                    "NATS subscription '{}': cannot check the dead-letter subject now: {}",
                    subscription.name(),
                    e.toString());
        }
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
                        "NATS subscription '{}': worker {} still processes a message after {}; interrupting it, the"
                                + " message is redelivered after ackWait",
                        subscription.name(),
                        worker.index,
                        shutdownTimeout);
                worker.abort();
            }
        }
        keepAlive.shutdownNow();
        if (started) {
            LOG.info("NATS subscription '{}' stopped", subscription.name());
        }
    }

    /** A failure that retrying does not fix: rejected credentials, or a client error from the JetStream API. */
    private static boolean isFatal(Throwable e) {
        if (e instanceof NatsConnectionException connection) {
            return connection.isFatal();
        }
        if (e instanceof InvalidConsumerException) {
            return true;
        }
        return e instanceof JetStreamApiException api && api.getErrorCode() >= 400 && api.getErrorCode() < 500;
    }

    private enum Settlement {
        ACK,
        NAK,
        TERM
    }

    /** One worker: a consumer context and a thread. */
    private final class Worker implements Runnable {
        final int index;
        final CountDownLatch stopSignal = new CountDownLatch(1);
        private volatile ConsumerContext context;
        private Thread thread;
        private volatile boolean stopping;
        volatile Throwable failure;

        Worker(int index) {
            this.index = index;
        }

        /** Creates or binds the consumer; used by {@link #start()} and to reconnect. */
        void open() throws IOException, JetStreamApiException {
            Connection connection = connected();
            StreamContext stream = connection.getStreamContext(subscription.stream());
            ConsumerContext opened = subscription.bind()
                    ? stream.getConsumerContext(subscription.durable())
                    : stream.createOrUpdateConsumer(consumerConfiguration());
            if (subscription.bind() && subscription.deadLetterSubject() != null) {
                checkBoundFilter(opened);
            }
            context = opened;
        }

        /** A bound consumer's filter must not match the dead-letter subject: dead letters would be consumed again. */
        private void checkBoundFilter(ConsumerContext opened) throws IOException, JetStreamApiException {
            ConsumerConfiguration configuration = opened.getConsumerInfo().getConsumerConfiguration();
            List<String> filters = configuration.getFilterSubjects();
            if (filters == null || filters.isEmpty()) {
                filters = List.of(">");
            }
            for (String filter : filters) {
                if (NatsSubscription.matches(filter, subscription.deadLetterSubject())) {
                    throw new InvalidConsumerException(
                            "NATS subscription '%s': the filter '%s' of the bound consumer '%s' matches the deadLetterSubject '%s': a dead letter would be consumed again"
                                    .formatted(
                                            subscription.name(),
                                            filter,
                                            subscription.durable(),
                                            subscription.deadLetterSubject()));
                }
            }
        }

        private ConsumerConfiguration consumerConfiguration() {
            return ConsumerConfiguration.builder()
                    .durable(subscription.durable())
                    .ackPolicy(AckPolicy.Explicit)
                    .ackWait(subscription.ackWait())
                    .maxDeliver(subscription.maxDeliver())
                    .filterSubject(subscription.filterSubject())
                    .deliverPolicy(
                            switch (subscription.deliverFrom()) {
                                case ALL -> DeliverPolicy.All;
                                case NEW -> DeliverPolicy.New;
                                case LAST -> DeliverPolicy.Last;
                            })
                    .build();
        }

        private Connection connected() {
            Connection connection = server.connection();
            if (connection.getStatus() != Connection.Status.CONNECTED) {
                throw new NatsConnectionException(
                        "the connection to NATS server %s is %s"
                                .formatted(
                                        server.config().describe(),
                                        connection.getStatus().name().toLowerCase(Locale.ROOT)),
                        null,
                        false);
            }
            return connection;
        }

        void startThread() {
            thread = new Thread(this, "nats-" + subscription.name() + "-" + index);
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

        /** Stops the worker from any thread; an unacknowledged message is redelivered by the server. */
        void abort() {
            stopping = true;
            stopSignal.countDown();
            context = null;
            if (thread != null) {
                thread.interrupt();
            }
        }

        @Override
        public void run() {
            try {
                while (!stopping) {
                    try {
                        if (context == null) {
                            open();
                            LOG.info("NATS subscription '{}': worker {} reconnected", subscription.name(), index);
                        }
                        long started = System.nanoTime();
                        Message message = context.next(POLL);
                        if (message == null) {
                            connected();
                            if (System.nanoTime() - started < MIN_POLL_NANOS && waitBackoff(Duration.ofMillis(200))) {
                                return;
                            }
                            continue;
                        }
                        handle(message);
                    } catch (InterruptedException e) {
                        if (!stopping) {
                            Thread.currentThread().interrupt();
                            failure = e;
                            LOG.error(
                                    "NATS subscription '{}': worker {} was interrupted and stops",
                                    subscription.name(),
                                    index,
                                    e);
                        }
                        return;
                    } catch (NatsConnectionException
                            | IOException
                            | JetStreamApiException
                            | JetStreamStatusCheckedException
                            | IllegalStateException e) {
                        if (stopping) {
                            return;
                        }
                        context = null;
                        if (isFatal(e)) {
                            failure = e;
                            LOG.error(
                                    "NATS subscription '{}': worker {} stopped, retrying will not help",
                                    subscription.name(),
                                    index,
                                    e);
                            return;
                        }
                        Duration pause = server.config().recoveryInterval();
                        LOG.warn(
                                "NATS subscription '{}': worker {} lost its consumer on server {} ({}); unacknowledged messages are redelivered, reconnecting in {}",
                                subscription.name(),
                                index,
                                server.config().describe(),
                                e.toString(),
                                pause);
                        if (waitBackoff(pause)) {
                            return;
                        }
                    } catch (RuntimeException e) {
                        failure = e;
                        LOG.error(
                                "NATS subscription '{}': worker {} stopped on an unexpected error",
                                subscription.name(),
                                index,
                                e);
                        return;
                    }
                }
            } catch (Error e) {
                // an Error (out of memory) ends the thread: record it, so that failures() and the log show why
                failure = e;
                LOG.error("NATS subscription '{}': worker {} died", subscription.name(), index, e);
                throw e;
            }
        }

        /** Sleeps; returns {@code true} when the worker is stopping (or interrupted) and the wait was cut short. */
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
                settle(message, Settlement.NAK);
                return;
            }
            long interval = Math.max(1, subscription.ackWait().toMillis() / 3);
            ScheduledFuture<?> signal =
                    keepAlive.scheduleAtFixedRate(() -> inProgress(message), interval, interval, TimeUnit.MILLISECONDS);
            Settlement settlement;
            try {
                settlement = process(message);
            } catch (RuntimeException e) {
                settlement = unexpected(message, e);
            } finally {
                signal.cancel(false);
            }
            settle(message, settlement);
        }

        private void inProgress(Message message) {
            try {
                message.inProgress();
            } catch (RuntimeException e) {
                LOG.warn(
                        "NATS subscription '{}': cannot extend the acknowledgement deadline: {}",
                        subscription.name(),
                        e.toString());
            }
        }

        private void settle(Message message, Settlement settlement) {
            try {
                switch (settlement) {
                    case ACK -> message.ackSync(CONFIRM_TIMEOUT);
                    case NAK -> message.nakWithDelay(subscription.initialBackoff());
                    case TERM -> message.term();
                }
            } catch (TimeoutException | RuntimeException e) {
                LOG.warn(
                        "NATS subscription '{}': the server did not confirm {} of a message on subject '{}'; the message is redelivered after ackWait (processing is at-least-once): {}",
                        subscription.name(),
                        settlement,
                        message.getSubject(),
                        e.toString());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                LOG.warn(
                        "NATS subscription '{}': interrupted before {} of a message was confirmed; it is redelivered after ackWait",
                        subscription.name(),
                        settlement);
            }
        }

        /**
         * An error that is neither an engine failure nor a decoding problem: the message is negatively acknowledged
         * and redelivered, but once the server's delivery count reaches {@code maxAttempts} it is poison.
         */
        private Settlement unexpected(Message message, RuntimeException e) {
            OptionalLong known = deliveryCount(subscription, message);
            if (known.isPresent() && known.getAsLong() >= subscription.maxAttempts()) {
                return poison(
                        message,
                        new IllegalStateException(
                                "unexpected error, delivered %d times, last: %s".formatted(known.getAsLong(), e), e));
            }
            LOG.error(
                    "NATS subscription '{}': unexpected error handling a message on subject '{}' (delivery {} of {}); negatively acknowledged",
                    subscription.name(),
                    message.getSubject(),
                    known.isPresent() ? Long.toString(known.getAsLong()) : "unknown",
                    subscription.maxAttempts(),
                    e);
            return Settlement.NAK;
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
                    return Settlement.ACK;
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
                            "NATS subscription '{}': message {} failed in the engine (attempt {} of {}), not"
                                    + " acknowledged, retrying in {}: {}",
                            subscription.name(),
                            inbound.describe(),
                            attempt,
                            subscription.maxAttempts(),
                            backoff,
                            e.toString());
                    if (waitBackoff(backoff)) {
                        return Settlement.NAK;
                    }
                    attempt++;
                }
            }
        }

        private InboundMessage decode(Message message) {
            NatsJetStreamMetaData meta;
            try {
                meta = message.metaData();
            } catch (RuntimeException e) {
                throw new DecodingException("the message is not a JetStream message", e);
            }
            String where = "%s#%d".formatted(meta.getStream(), meta.streamSequence());
            byte[] data = message.getData() == null ? new byte[0] : message.getData();
            if (data.length > subscription.maxBodyBytes()) {
                throw new DecodingException(
                        "message %s: the body has %d bytes, more than maxBodyBytes (%d)"
                                .formatted(where, data.length, subscription.maxBodyBytes()),
                        null);
            }
            String body;
            try {
                body = Values.decodeUtf8(data);
            } catch (IllegalArgumentException e) {
                throw new DecodingException("message %s: the body is not valid UTF-8 text".formatted(where), e);
            }
            Map<String, String> headers = new LinkedHashMap<>();
            if (message.hasHeaders()) {
                Headers received = message.getHeaders();
                for (String name : received.keySet()) {
                    headers.put(name, String.join(",", received.get(name)));
                }
            }
            return new InboundMessage(
                    message.getSubject(),
                    meta.getStream(),
                    meta.getConsumer(),
                    meta.streamSequence(),
                    meta.consumerSequence(),
                    meta.deliveredCount(),
                    meta.timestamp().toInstant().toEpochMilli(),
                    headers.get("Nats-Msg-Id"),
                    headers,
                    body);
        }

        private Settlement poison(Message message, RuntimeException reason) {
            String where = describe(message);
            switch (subscription.onPoison()) {
                case REJECT -> {
                    LOG.error(
                            "NATS subscription '{}': message {} is poison and negatively acknowledged for the consumer's redelivery limit: {}",
                            subscription.name(),
                            where,
                            reason.toString());
                    return Settlement.NAK;
                }
                case TERMINATE -> {
                    LOG.error(
                            "NATS subscription '{}': message {} is poison and terminated, it is not redelivered: {}",
                            subscription.name(),
                            where,
                            reason.toString());
                    return Settlement.TERM;
                }
                case DEAD_LETTER -> {
                    return deadLetter(message, where, reason);
                }
                default -> throw new IllegalStateException("unknown poison handling " + subscription.onPoison());
            }
        }

        private Settlement deadLetter(Message message, String where, RuntimeException reason) {
            try {
                NatsJetStreamMetaData meta = message.metaData();
                Connection connection = server.connection();
                byte[] data = message.getData() == null ? new byte[0] : message.getData();
                String messageId = deadLetterMessageId(subscription, meta);
                List<Headers> candidates = deadLetterCandidates(
                        subscription, message, meta, reason, data.length, connection.getMaxPayload(), messageId);
                JetStream js = connection.jetStream(JetStreamOptions.builder()
                        .requestTimeout(CONFIRM_TIMEOUT)
                        .build());
                for (int i = 0; i < candidates.size(); i++) {
                    Headers headers = candidates.get(i);
                    try {
                        js.publish(
                                subscription.deadLetterSubject(),
                                headers,
                                data,
                                PublishOptions.builder().messageId(messageId).build());
                    } catch (JetStreamApiException e) {
                        // decided by the error code, not the text: the dead-letter stream's max_msg_size refused it
                        if (e.getApiErrorCode() == JS_MESSAGE_EXCEEDS_MAXIMUM && i + 1 < candidates.size()) {
                            continue;
                        }
                        if (e.getApiErrorCode() == JS_MESSAGE_EXCEEDS_MAXIMUM) {
                            return tooLarge(where, reason, data.length, "the dead-letter stream's max_msg_size");
                        }
                        throw e;
                    }
                    if (headers.containsKey(DLT_TRUNCATED)) {
                        LOG.warn(
                                "NATS subscription '{}': the dead letter of message {} was shrunk to fit ({}: {})",
                                subscription.name(),
                                where,
                                DLT_TRUNCATED,
                                headers.getFirst(DLT_TRUNCATED));
                    }
                    LOG.error(
                            "NATS subscription '{}': message {} dead-lettered to subject '{}': {}",
                            subscription.name(),
                            where,
                            subscription.deadLetterSubject(),
                            reason.toString());
                    return Settlement.ACK;
                }
                return tooLarge(
                        where, reason, data.length, "the server's max_payload of " + connection.getMaxPayload());
            } catch (IOException | JetStreamApiException | RuntimeException e) {
                LOG.error(
                        "NATS subscription '{}': message {} is poison ({}) but could not be published to the dead-letter subject '{}'; negatively acknowledged",
                        subscription.name(),
                        where,
                        reason.toString(),
                        subscription.deadLetterSubject(),
                        e);
                return Settlement.NAK;
            }
        }

        /** Retrying cannot make the body smaller: terminated and logged, never negatively acknowledged forever. */
        private Settlement tooLarge(String where, RuntimeException reason, int bodyLength, String limit) {
            LOG.error(
                    "NATS subscription '{}': message {} is poison ({}) and a dead letter does not fit {} (body {} bytes); terminated, it is not redelivered and not dead-lettered",
                    subscription.name(),
                    where,
                    reason.toString(),
                    limit,
                    bodyLength);
            return Settlement.TERM;
        }

        private String describe(Message message) {
            try {
                NatsJetStreamMetaData meta = message.metaData();
                return "%s#%d".formatted(meta.getStream(), meta.streamSequence());
            } catch (RuntimeException e) {
                return "(unknown stream sequence)";
            }
        }
    }

    /** Longest {@code Dlt-Reason}: the reason is diagnostic text, so it is cut rather than refused. */
    static final int MAX_REASON_LENGTH = 1024;

    /** Longest Dlt value when a dead letter has to be shortened to fit {@code max_payload}. */
    private static final int SHORT_VALUE_LENGTH = 128;

    /**
     * The headers of a dead letter, see {@link #deadLetterHeaders(NatsSubscription, Message, NatsJetStreamMetaData,
     * RuntimeException, boolean, int)}, with the original headers and the full value lengths.
     */
    static Headers deadLetterHeaders(
            NatsSubscription subscription, Message message, NatsJetStreamMetaData meta, RuntimeException reason) {
        return deadLetterHeaders(subscription, message, meta, reason, true, MAX_REASON_LENGTH);
    }

    /**
     * The headers of a dead letter: the original headers (without the server's {@code Nats-*}) when
     * {@code withOriginals}, plus the {@code Dlt-*} headers. Every value the connector writes of its own accord goes
     * through {@link HeaderValues#encode}: the client library accepts printable ASCII only, and a reason that names a
     * non-ASCII mapping source must not stop the message from being dead-lettered. A copied original value that the
     * library would refuse is encoded too, and its header name is listed in {@code Dlt-Encoded-Headers}. Read a
     * {@code Dlt-*} value back with {@code NatsHeaderCodec.decode}.
     *
     * @param valueCap the longest encoded Dlt value
     */
    static Headers deadLetterHeaders(
            NatsSubscription subscription,
            Message message,
            NatsJetStreamMetaData meta,
            RuntimeException reason,
            boolean withOriginals,
            int valueCap) {
        Headers headers = new Headers();
        List<String> encodedNames = new ArrayList<>();
        if (withOriginals && message.hasHeaders()) {
            for (String name : message.getHeaders().keySet()) {
                if (name.toLowerCase(Locale.ROOT).startsWith("nats-")) {
                    continue;
                }
                List<String> values = new ArrayList<>();
                boolean encoded = false;
                for (String value : message.getHeaders().get(name)) {
                    // copied through: only a value the library would refuse again is encoded
                    if (HeaderValues.isRepresentable(value)) {
                        values.add(value);
                    } else {
                        values.add(HeaderValues.encode(value));
                        encoded = true;
                    }
                }
                headers.add(name, values);
                if (encoded) {
                    encodedNames.add(name);
                }
            }
        }
        boolean cut = false;
        String reasonText = reason.toString();
        int reasonCap = Math.min(valueCap, MAX_REASON_LENGTH);
        headers.put(DLT_REASON, HeaderValues.encode(reasonText, reasonCap));
        cut |= HeaderValues.encode(reasonText, reasonCap).length()
                < HeaderValues.encode(reasonText, MAX_REASON_LENGTH).length();
        headers.put(DLT_SUBSCRIPTION, HeaderValues.encode(subscription.name(), valueCap));
        cut |= HeaderValues.encode(subscription.name(), valueCap).length()
                < HeaderValues.encode(subscription.name()).length();
        headers.put(DLT_ORIGINAL_SUBJECT, HeaderValues.encode(message.getSubject(), valueCap));
        cut |= HeaderValues.encode(message.getSubject(), valueCap).length()
                < HeaderValues.encode(message.getSubject()).length();
        headers.put(DLT_ORIGINAL_STREAM, HeaderValues.encode(meta.getStream()));
        headers.put(DLT_ORIGINAL_SEQUENCE, Long.toString(meta.streamSequence()));
        if (!encodedNames.isEmpty()) {
            // whole names only: a name cut in the middle would name a header that does not exist
            StringBuilder names = new StringBuilder();
            for (String name : encodedNames) {
                String next = names.isEmpty() ? name : "," + name;
                if (names.length() + next.length() > valueCap) {
                    cut = true;
                    continue;
                }
                names.append(next);
            }
            if (!names.isEmpty()) {
                headers.put(DLT_ENCODED_HEADERS, names.toString());
            }
        }
        if (cut) {
            headers.put(DLT_TRUNCATED, "values");
        }
        return headers;
    }

    /** {@code dlt-<name, at most 64 characters>-<stream>-<sequence>}; the name part is encoded and cut. */
    static String deadLetterMessageId(NatsSubscription subscription, NatsJetStreamMetaData meta) {
        String name = subscription.name();
        String part = HeaderValues.encode(name, MSG_ID_NAME_LENGTH);
        if (part.length() < HeaderValues.encode(name).length()) {
            // a cut name must still tell subscriptions apart
            part = part + "." + Integer.toHexString(name.hashCode());
        }
        return "dlt-%s-%s-%d".formatted(part, meta.getStream(), meta.streamSequence());
    }

    /**
     * The first of {@link #deadLetterCandidates} that fits, or {@code null}; see there.
     */
    static Headers fittingDeadLetterHeaders(
            NatsSubscription subscription,
            Message message,
            NatsJetStreamMetaData meta,
            RuntimeException reason,
            int bodyLength,
            long maxPayload) {
        List<Headers> candidates = deadLetterCandidates(
                subscription, message, meta, reason, bodyLength, maxPayload, deadLetterMessageId(subscription, meta));
        return candidates.isEmpty() ? null : candidates.get(0);
    }

    /**
     * The dead letter headers that fit {@code maxPayload} with the body and the {@code Nats-Msg-Id}, largest first:
     * all of them; without the copied original headers ({@code Dlt-Truncated: headers}); with the Dlt values
     * shortened ({@code values}). Empty when even the last does not fit. The caller tries them in turn, because a
     * dead-letter stream can have a smaller {@code max_msg_size} than the server's {@code max_payload}.
     */
    static List<Headers> deadLetterCandidates(
            NatsSubscription subscription,
            Message message,
            NatsJetStreamMetaData meta,
            RuntimeException reason,
            int bodyLength,
            long maxPayload,
            String messageId) {
        List<Headers> candidates = new ArrayList<>();
        Headers full = deadLetterHeaders(subscription, message, meta, reason);
        if (maxPayload <= 0 || fits(full, bodyLength, maxPayload, messageId)) {
            candidates.add(full);
        }
        boolean hasOriginals = false;
        if (message.hasHeaders()) {
            for (String name : message.getHeaders().keySet()) {
                hasOriginals |= !name.toLowerCase(Locale.ROOT).startsWith("nats-");
            }
        }
        Headers withoutOriginals = deadLetterHeaders(subscription, message, meta, reason, false, MAX_REASON_LENGTH);
        if (hasOriginals) {
            markTruncated(withoutOriginals, "headers");
        }
        if (maxPayload <= 0 || fits(withoutOriginals, bodyLength, maxPayload, messageId)) {
            candidates.add(withoutOriginals);
        }
        Headers shortened = deadLetterHeaders(subscription, message, meta, reason, false, SHORT_VALUE_LENGTH);
        if (hasOriginals) {
            markTruncated(shortened, "headers");
        }
        markTruncated(shortened, "values");
        if (maxPayload <= 0 || fits(shortened, bodyLength, maxPayload, messageId)) {
            candidates.add(shortened);
        }
        return candidates;
    }

    private static void markTruncated(Headers headers, String what) {
        String existing = headers.getFirst(DLT_TRUNCATED);
        if (existing == null) {
            headers.put(DLT_TRUNCATED, what);
        } else if (!List.of(existing.split(",")).contains(what)) {
            headers.put(DLT_TRUNCATED, existing + "," + what);
        }
    }

    private static boolean fits(Headers headers, int bodyLength, long maxPayload, String messageId) {
        // the Nats-Msg-Id header is added by the publish: its name, value and framing
        long idHeader = "Nats-Msg-Id".length() + messageId.length() + 4L;
        return (long) headers.serializedLength() + idHeader + bodyLength + DEAD_LETTER_SLACK <= maxPayload;
    }

    /**
     * The server's delivery count of a message, or empty when the message carries no JetStream metadata. Never a
     * default: the caller treats an unknown count as unknown (the message cannot be judged poison by its count), and
     * the reason is logged at WARN (never the payload).
     */
    static OptionalLong deliveryCount(NatsSubscription subscription, Message message) {
        try {
            return OptionalLong.of(message.metaData().deliveredCount());
        } catch (RuntimeException e) {
            LOG.warn(
                    "NATS subscription '{}': the delivery count of a message is unknown ({}); it cannot be judged poison by its count",
                    subscription.name(),
                    e.getClass().getSimpleName());
            return OptionalLong.empty();
        }
    }

    /** The existing consumer cannot be used as configured; retrying does not help. */
    private static final class InvalidConsumerException extends IllegalStateException {
        private static final long serialVersionUID = 1L;

        InvalidConsumerException(String message) {
            super(message);
        }
    }

    /** The message cannot be read as text within the limits. */
    private static final class DecodingException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        DecodingException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
