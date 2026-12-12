/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis.consumer;

import io.github.kthoms.operaton.connector.redis.connection.RedisConnection;
import io.github.kthoms.operaton.connector.redis.internal.LongText;
import io.lettuce.core.Consumer;
import io.lettuce.core.Limit;
import io.lettuce.core.Range;
import io.lettuce.core.RedisBusyException;
import io.lettuce.core.RedisException;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.StreamMessage;
import io.lettuce.core.XAutoClaimArgs;
import io.lettuce.core.XGroupCreateArgs;
import io.lettuce.core.XReadArgs;
import io.lettuce.core.XReadArgs.StreamOffset;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import io.lettuce.core.models.stream.ClaimedMessages;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Reads the stream of one {@link StreamSubscription} through a consumer group and applies each entry to the engine
 * (start a process, correlate a message).
 *
 * <p>Threading: {@code concurrency} worker threads, each a consumer of the group with its own connection (a blocking
 * read must not share one); an entry is handled by exactly one thread. The instance is thread-safe for
 * {@link #start()}, {@link #close()} and the status methods.
 *
 * <p>Entries are acknowledged ({@code XACK}) after the engine call, which commits its own transaction: only when it
 * succeeded (or the entry was dead-lettered or skipped as poison). An engine failure is retried in place with
 * exponential back-off while the entry stays pending; after {@code maxAttempts} the entry is poison: appended with
 * {@code dlt-*} fields to the dead-letter stream and then acknowledged, or logged and acknowledged
 * ({@link PoisonHandling#SKIP}). When the dead-letter append fails the entry stays pending and is claimed again. An
 * entry whose consumer died stays pending and is claimed by a live consumer after {@code claimIdle}. Processing is
 * at-least-once: make starts idempotent (business key) and correlation tolerant. A lost connection is re-established
 * by the client; the workers retry with back-off meanwhile.
 *
 * <p>Shutdown ({@link #close()}): the workers finish the entry in progress and acknowledge it; entries that were read
 * but not started stay pending for another consumer to claim; a consumer without pending entries is removed from the
 * group.
 */
public final class RedisStreamConsumer implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(RedisStreamConsumer.class);

    /** Default time {@link #close()} waits for the entries in progress. */
    public static final Duration DEFAULT_SHUTDOWN_TIMEOUT = Duration.ofSeconds(15);

    /** Fields added to a dead-lettered entry. */
    public static final String DLT_REASON = "dlt-reason";

    public static final String DLT_SUBSCRIPTION = "dlt-subscription";
    public static final String DLT_ORIGINAL_STREAM = "dlt-original-stream";
    public static final String DLT_ORIGINAL_ID = "dlt-original-id";
    public static final String DLT_GROUP = "dlt-group";

    private static final String NO_CURSOR = "0-0";

    // KEYS[1] stream, ARGV[1] group, ARGV[2] consumer, ARGV[3] entry id. Atomic: when the entry is pending for this
    // consumer, its idle clock is reset (XCLAIM ... JUSTID does not count a delivery) and the delivery count returned;
    // 0 when the entry is gone (acknowledged, deleted) or another consumer owns it.
    private static final String TAKE_SCRIPT = "local p = redis.call('XPENDING', KEYS[1], ARGV[1], ARGV[3], ARGV[3], 1) "
            + "if #p == 0 or p[1][2] ~= ARGV[2] then return 0 end "
            + "redis.call('XCLAIM', KEYS[1], ARGV[1], ARGV[2], 0, ARGV[3], 'JUSTID') "
            + "return p[1][4]";

    private final StreamSubscription subscription;
    private final RedisConnection connection;
    private final EntryHandler handler;
    private final Duration shutdownTimeout;
    private final List<Worker> workers = new CopyOnWriteArrayList<>();
    private boolean started;
    private boolean closed;

    private RedisStreamConsumer(
            StreamSubscription subscription,
            RedisConnection connection,
            RuntimeService runtimeService,
            int stringVariableLimit,
            ProcessEngineConfigurationImpl engineConfiguration,
            Duration shutdownTimeout) {
        this.subscription = subscription;
        this.connection = connection;
        this.handler = new EntryHandler(subscription, runtimeService, stringVariableLimit, engineConfiguration);
        this.shutdownTimeout = shutdownTimeout;
    }

    /**
     * Creates the consumer with the default {@code string-variable-limit} (2000) and no engine configuration: a mapped
     * text over the limit is poison, because without the configuration the consumer cannot tell that the engine can
     * store a JSON object value. Use the overload with the limit and the configuration for that.
     */
    public static RedisStreamConsumer create(
            StreamSubscription subscription,
            RedisConnection connection,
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
     * @param connection the connection the subscription reads from; also used to append dead letters
     * @param runtimeService the engine's runtime service
     * @param stringVariableLimit the longest mapped text stored as a string variable, 1 to 4000; a longer one is stored
     *     as a JSON object value (needs Spin JSON in the engine)
     * @param engineConfiguration the configuration of that engine, which says whether it can store a JSON object value
     * @param shutdownTimeout how long {@link #close()} waits for the entries in progress
     */
    public static RedisStreamConsumer create(
            StreamSubscription subscription,
            RedisConnection connection,
            RuntimeService runtimeService,
            int stringVariableLimit,
            ProcessEngineConfigurationImpl engineConfiguration,
            Duration shutdownTimeout) {
        Objects.requireNonNull(subscription, "subscription");
        Objects.requireNonNull(connection, "connection");
        Objects.requireNonNull(runtimeService, "runtimeService");
        Objects.requireNonNull(shutdownTimeout, "shutdownTimeout");
        return new RedisStreamConsumer(
                subscription, connection, runtimeService, stringVariableLimit, engineConfiguration, shutdownTimeout);
    }

    public StreamSubscription subscription() {
        return subscription;
    }

    /**
     * Creates or verifies the consumer group and starts the workers.
     *
     * @throws IllegalStateException when already started or closed, when the group does not exist (and is not
     *     created), or when the connection's command timeout is not longer than the poll timeout
     * @throws io.github.kthoms.operaton.connector.redis.connection.RedisOperationException when Redis is unreachable
     */
    public synchronized void start() {
        if (started || closed) {
            throw new IllegalStateException(
                    "Redis subscription '%s' is already started or closed".formatted(subscription.name()));
        }
        // a correlating subscription needs a non-public engine method: an engine without it fails here, not per message
        handler.verifyEngine();
        Duration commandTimeout = connection.config().commandTimeout();
        if (commandTimeout.compareTo(subscription.pollTimeout().plusSeconds(1)) < 0) {
            throw new IllegalStateException(
                    "Redis subscription '%s': the commandTimeout of connection %s (%s) must exceed the pollTimeout (%s) by at least one second: a blocking read would time out"
                            .formatted(
                                    subscription.name(),
                                    connection.config().describe(),
                                    commandTimeout,
                                    subscription.pollTimeout()));
        }
        prepareGroup();
        try {
            for (int i = 0; i < subscription.concurrency(); i++) {
                Worker worker = new Worker(i);
                workers.add(worker);
                worker.open();
            }
        } catch (RuntimeException e) {
            workers.forEach(Worker::closeConnection);
            workers.clear();
            throw e;
        }
        workers.forEach(Worker::begin);
        started = true;
        LOG.info(
                "Redis subscription '{}' started: stream '{}', group '{}' on connection {}, {} consumer(s)",
                subscription.name(),
                subscription.stream(),
                subscription.group(),
                connection.config().describe(),
                workers.size());
    }

    private void prepareGroup() {
        try {
            if (subscription.createGroup()) {
                createGroup();
            } else {
                connection.execute(c -> c.xpending(subscription.stream(), subscription.group()));
            }
        } catch (RuntimeException e) {
            if (e.getCause() != null && isNoGroup(e.getCause())) {
                throw new IllegalStateException(
                        "Redis subscription '%s': the consumer group '%s' does not exist on stream '%s' (connection %s); create it or set createGroup"
                                .formatted(
                                        subscription.name(),
                                        subscription.group(),
                                        subscription.stream(),
                                        connection.config().describe()),
                        e);
            }
            throw e;
        }
    }

    private void createGroup() {
        try {
            connection.execute(c -> c.xgroupCreate(
                    StreamOffset.from(subscription.stream(), subscription.groupStartId()),
                    subscription.group(),
                    new XGroupCreateArgs().mkstream(true)));
        } catch (RuntimeException e) {
            // BUSYGROUP: the group exists, which is the normal case after the first start
            if (e.getCause() instanceof RedisBusyException) {
                LOG.debug(
                        "Redis subscription '{}': group '{}' already exists",
                        subscription.name(),
                        subscription.group());
                return;
            }
            throw e;
        }
    }

    private static boolean isNoGroup(Throwable e) {
        return e instanceof RedisException
                && e.getMessage() != null
                && e.getMessage().startsWith("NOGROUP");
    }

    /** Whether at least one worker thread is running. */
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
            if (!worker.awaitEnd(deadline)) {
                LOG.warn(
                        "Redis subscription '{}': consumer {} still processes an entry after {}; closing its connection, the entry stays pending and is claimed again",
                        subscription.name(),
                        worker.index,
                        shutdownTimeout);
                worker.closeConnection();
            }
        }
        if (started) {
            LOG.info("Redis subscription '{}' stopped", subscription.name());
        }
    }

    private enum Settlement {
        ACK,
        LEAVE_PENDING
    }

    /** One consumer of the group, with its own thread and connection. */
    private final class Worker implements Runnable {
        final int index;
        final String consumerName;
        final Consumer<String> consumer;
        final CountDownLatch stopSignal = new CountDownLatch(1);
        final CountDownLatch ended = new CountDownLatch(1);
        Thread thread;
        StatefulRedisConnection<String, String> dedicated;
        RedisCommands<String, String> commands;
        volatile boolean stopping;
        volatile Throwable failure;
        long nextClaimNanos = System.nanoTime();

        Worker(int index) {
            this.index = index;
            // random per start on purpose: nodes sharing a group must not share a consumer identity
            this.consumerName = "%s-%d-%s"
                    .formatted(
                            subscription.name(),
                            index,
                            UUID.randomUUID().toString().substring(0, 8));
            this.consumer = Consumer.from(subscription.group(), consumerName);
        }

        void open() {
            dedicated = connection.openDedicated();
            commands = dedicated.sync();
        }

        void begin() {
            thread = new Thread(this, "redis-stream-" + subscription.name() + "-" + index);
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

        boolean awaitEnd(long deadlineNanos) {
            if (thread == null) {
                return true;
            }
            try {
                if (!ended.await(Math.max(0, deadlineNanos - System.nanoTime()), TimeUnit.NANOSECONDS)) {
                    return false;
                }
                // the latch fires inside run(), before the thread is dead: join, so isRunning() is false
                // for the caller as soon as close() returns
                long remainingMillis = Math.max(1, TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime()));
                thread.join(remainingMillis);
                return !thread.isAlive();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }

        void closeConnection() {
            try {
                if (dedicated != null) {
                    dedicated.close();
                }
            } catch (RuntimeException e) {
                LOG.debug("Closing a Redis stream connection failed: {}", e.toString());
            }
        }

        @Override
        public void run() {
            try {
                while (!stopping) {
                    try {
                        cycle();
                    } catch (RedisException e) {
                        if (!stopping) {
                            onRedisFailure(e);
                        }
                    }
                }
            } catch (RuntimeException | Error e) {
                failure = e;
                LOG.error(
                        "Redis subscription '{}': consumer {} stopped on an unexpected error",
                        subscription.name(),
                        index,
                        e);
            } finally {
                leaveGroup();
                closeConnection();
                ended.countDown();
            }
        }

        private void onRedisFailure(RedisException e) {
            if (isNoGroup(e)) {
                if (subscription.createGroup()) {
                    LOG.warn(
                            "Redis subscription '{}': group '{}' vanished (stream or group deleted?); creating it again",
                            subscription.name(),
                            subscription.group());
                    try {
                        createGroup();
                        return;
                    } catch (RuntimeException creating) {
                        LOG.error(
                                "Redis subscription '{}': cannot create group '{}'",
                                subscription.name(),
                                subscription.group(),
                                creating);
                    }
                } else {
                    LOG.error(
                            "Redis subscription '{}': group '{}' does not exist and createGroup is off",
                            subscription.name(),
                            subscription.group());
                }
            } else {
                LOG.warn(
                        "Redis subscription '{}': consumer {} cannot read stream '{}' on connection {}: {}; retrying in {}",
                        subscription.name(),
                        index,
                        subscription.stream(),
                        connection.config().describe(),
                        e.toString(),
                        subscription.initialBackoff());
            }
            waitBackoff(subscription.initialBackoff());
        }

        private void cycle() {
            if (System.nanoTime() - nextClaimNanos >= 0) {
                claim();
                long interval = Math.max(subscription.claimIdle().toNanos() / 2, TimeUnit.SECONDS.toNanos(1));
                nextClaimNanos = System.nanoTime() + interval;
            }
            List<StreamMessage<String, String>> messages = commands.xreadgroup(
                    consumer,
                    new XReadArgs().block(subscription.pollTimeout()).count(subscription.batchSize()),
                    StreamOffset.lastConsumed(subscription.stream()));
            for (StreamMessage<String, String> message : messages) {
                if (stopping) {
                    return; // the rest stays pending and is claimed later
                }
                handle(message);
            }
        }

        private void claim() {
            String cursor = NO_CURSOR;
            do {
                ClaimedMessages<String, String> claimed = commands.xautoclaim(
                        subscription.stream(),
                        new XAutoClaimArgs<String>()
                                .consumer(consumer)
                                .minIdleTime(subscription.claimIdle())
                                .startId(cursor)
                                .count(subscription.batchSize()));
                for (StreamMessage<String, String> message : claimed.getMessages()) {
                    if (stopping) {
                        return;
                    }
                    LOG.info(
                            "Redis subscription '{}': claimed pending entry {}@{} from another consumer",
                            subscription.name(),
                            subscription.stream(),
                            message.getId());
                    handle(message);
                }
                cursor = claimed.getId();
            } while (!NO_CURSOR.equals(cursor) && !stopping);
        }

        /**
         * Resets the idle clock of the entry and returns how often it was delivered; 0 when this consumer no longer
         * owns it (another consumer claimed it, or it is gone).
         */
        private long take(StreamMessage<String, String> message) {
            Long deliveries = commands.eval(
                    TAKE_SCRIPT,
                    ScriptOutputType.INTEGER,
                    new String[] {subscription.stream()},
                    subscription.group(),
                    consumerName,
                    message.getId());
            return deliveries == null ? 0 : deliveries;
        }

        private void handle(StreamMessage<String, String> message) {
            Settlement settlement;
            try {
                long deliveries = take(message);
                if (deliveries == 0) {
                    LOG.info(
                            "Redis subscription '{}': entry {}@{} is no longer pending for consumer {} (claimed by another consumer or acknowledged); skipped",
                            subscription.name(),
                            subscription.stream(),
                            message.getId(),
                            index);
                    return;
                }
                if (deliveries > subscription.maxAttempts()) {
                    // delivered maxAttempts times without being settled: its handling keeps killing consumers
                    settlement = poison(
                            message,
                            new IllegalStateException(
                                    "the entry was delivered %d times without being acknowledged (maxAttempts %d): a consumer died while handling it"
                                            .formatted(deliveries, subscription.maxAttempts())));
                } else {
                    settlement = process(message);
                }
            } catch (RuntimeException e) {
                if (e instanceof RedisException && stopping) {
                    return;
                }
                LOG.error(
                        "Redis subscription '{}': unexpected error handling entry {}@{}; it stays pending",
                        subscription.name(),
                        subscription.stream(),
                        message.getId(),
                        e);
                waitBackoff(subscription.initialBackoff());
                return;
            }
            if (settlement == Settlement.ACK) {
                try {
                    commands.xack(subscription.stream(), subscription.group(), message.getId());
                } catch (RedisException e) {
                    LOG.warn(
                            "Redis subscription '{}': could not acknowledge entry {}@{} (the connection is down); it is claimed and handled again: {}",
                            subscription.name(),
                            subscription.stream(),
                            message.getId(),
                            e.toString());
                }
            }
        }

        private Settlement process(StreamMessage<String, String> message) {
            if (message.getBody() == null || message.getBody().isEmpty()) {
                return poison(
                        message,
                        new MappingException(
                                "entry %s@%s has no fields".formatted(subscription.stream(), message.getId())));
            }
            InboundEntry entry = new InboundEntry(subscription.stream(), message.getId(), message.getBody());
            int attempt = 1;
            while (true) {
                if (attempt > 1 && take(message) == 0) {
                    LOG.info(
                            "Redis subscription '{}': entry {} was claimed by another consumer during its retries; dropped here",
                            subscription.name(),
                            entry.describe());
                    return Settlement.LEAVE_PENDING;
                }
                try {
                    handler.handle(entry);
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
                            "Redis subscription '{}': entry {} failed in the engine (attempt {} of {}), not acknowledged, retrying in {}: {}",
                            subscription.name(),
                            entry.describe(),
                            attempt,
                            subscription.maxAttempts(),
                            backoff,
                            e.toString());
                    if (waitBackoff(backoff)) {
                        return Settlement.LEAVE_PENDING;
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
                stopping = true;
                return true;
            }
        }

        private Settlement poison(StreamMessage<String, String> message, RuntimeException reason) {
            String where = "%s@%s".formatted(subscription.stream(), message.getId());
            if (subscription.onPoison() == PoisonHandling.SKIP) {
                LOG.error(
                        "Redis subscription '{}': entry {} is poison and skipped: {}",
                        subscription.name(),
                        where,
                        reason.toString());
                return Settlement.ACK;
            }
            Map<String, String> dead = new LinkedHashMap<>();
            if (message.getBody() != null) {
                dead.putAll(message.getBody());
            }
            dead.put(DLT_REASON, reason.toString());
            dead.put(DLT_SUBSCRIPTION, subscription.name());
            dead.put(DLT_ORIGINAL_STREAM, subscription.stream());
            dead.put(DLT_ORIGINAL_ID, message.getId());
            dead.put(DLT_GROUP, subscription.group());
            try {
                commands.xadd(subscription.deadLetterStream(), dead);
            } catch (RedisException e) {
                LOG.error(
                        "Redis subscription '{}': entry {} is poison ({}) but could not be appended to the dead-letter stream '{}'; it stays pending",
                        subscription.name(),
                        where,
                        reason.toString(),
                        subscription.deadLetterStream(),
                        e);
                waitBackoff(subscription.initialBackoff());
                return Settlement.LEAVE_PENDING;
            }
            LOG.error(
                    "Redis subscription '{}': entry {} dead-lettered to stream '{}': {}",
                    subscription.name(),
                    where,
                    subscription.deadLetterStream(),
                    reason.toString());
            return Settlement.ACK;
        }

        /** Removes this consumer from the group when nothing is pending for it. */
        private void leaveGroup() {
            try {
                if (commands.xpending(subscription.stream(), consumer, Range.create("-", "+"), Limit.from(1))
                        .isEmpty()) {
                    commands.xgroupDelconsumer(subscription.stream(), consumer);
                }
            } catch (RedisException e) {
                LOG.debug(
                        "Redis subscription '{}': consumer {} could not leave the group: {}",
                        subscription.name(),
                        index,
                        e.toString());
            }
        }
    }
}
