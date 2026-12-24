/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.inbound;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.kthoms.operaton.connector.awskinesis.AwsConnection;
import io.github.kthoms.operaton.connector.awskinesis.AwsKinesisException;
import io.github.kthoms.operaton.connector.awskinesis.internal.Failures;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.kinesis.model.ExpiredIteratorException;
import software.amazon.awssdk.services.kinesis.model.GetRecordsRequest;
import software.amazon.awssdk.services.kinesis.model.GetRecordsResponse;
import software.amazon.awssdk.services.kinesis.model.GetShardIteratorRequest;
import software.amazon.awssdk.services.kinesis.model.ListShardsRequest;
import software.amazon.awssdk.services.kinesis.model.ListShardsResponse;
import software.amazon.awssdk.services.kinesis.model.ProvisionedThroughputExceededException;
import software.amazon.awssdk.services.kinesis.model.Record;
import software.amazon.awssdk.services.kinesis.model.Shard;
import software.amazon.awssdk.services.kinesis.model.ShardIteratorType;

/**
 * Reads the shards of one Kinesis stream for one {@link InboundSubscription} and hands every record to the engine, on a
 * thread of its own. Kinesis has no consumer groups: this class does what the Kinesis Client Library does in its
 * simplest form. A node reads a shard only while it holds the shard's lease in the {@link CheckpointStore}, so several
 * engine nodes with the same subscription share the shards; after each batch the sequence number of the last handled
 * record is stored as the checkpoint, and a restart (or another node) goes on after it.
 *
 * <p><b>Delivery.</b> At least once: a crash between the engine call and the checkpoint delivers the record again. A
 * starting subscription drops a record it already started an instance for (see {@link InboundSubscription#deduplicate});
 * a correlating subscription cannot, and the second delivery of a record whose first correlation succeeded fails as "no
 * waiting instance" (see {@link FailureHandling}). Records of a shard are handled in order, one at a time; shards are
 * served one after the other by the single consumer thread.
 *
 * <p><b>Failures.</b> A record the engine cannot take follows {@link FailureHandling}: {@code BLOCK} holds only its
 * shard (backoff, same record again), {@code SKIP} gives it up after {@code maxAttempts}. A failing AWS call (reading,
 * the checkpoint store) is logged and retried with a growing backoff; the consumer never gives up silently. An
 * unreachable checkpoint store pauses the shard after the records of the batch were handled, until the checkpoint
 * could be written.
 *
 * <p><b>Resharding.</b> The shard list is read again every {@code shardRefreshInterval}. A child shard is read only after
 * its parents were read to their end. A shard that appeared after the consumer started, and a child of a parent whose
 * end was recorded, starts at the oldest record ({@code TRIM_HORIZON}) so that none is missed; closed shards that exist
 * at the first start without a checkpoint are not read under {@code LATEST}.
 *
 * <p>Thread-safety: the shard state is confined to the consumer thread; {@link #start()} and {@link #close()} may be
 * called from any thread, the counters are atomic.
 */
public final class KinesisProcessConsumer implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(KinesisProcessConsumer.class);

    /** The default time {@link #close()} waits for the round in progress. */
    public static final Duration DEFAULT_SHUTDOWN_TIMEOUT = Duration.ofSeconds(30);

    private static final int LOUD_AFTER_FAILURES = 5;

    private final InboundSubscription subscription;
    private final AwsConnection connection;
    private final CheckpointStore store;
    private final MessageHandler handler;
    private final ObjectMapper jsonMapper;
    private final Duration shutdownTimeout;
    private final String owner;
    private final CountDownLatch stopSignal = new CountDownLatch(1);
    private final CountDownLatch stopped = new CountDownLatch(1);
    private final AtomicLong handled = new AtomicLong();
    private final AtomicLong skipped = new AtomicLong();
    private final Map<String, ShardState> shards = new LinkedHashMap<>();
    private volatile Set<String> ownedShards = Set.of();
    private volatile boolean stopping;
    private boolean initialized;
    private long lastRefresh;
    private Thread thread;
    private boolean started;

    private KinesisProcessConsumer(
            InboundSubscription subscription,
            AwsConnection connection,
            MessageHandler handler,
            Duration shutdownTimeout) {
        this.subscription = subscription;
        this.connection = connection;
        this.store = connection.checkpointStore();
        this.handler = handler;
        this.shutdownTimeout = shutdownTimeout;
        this.owner = connection.workerId();
        JsonFactory factory = JsonFactory.builder()
                .streamReadConstraints(StreamReadConstraints.builder()
                        .maxNestingDepth(subscription.maxJsonDepth())
                        .build())
                .build();
        this.jsonMapper = new ObjectMapper(factory);
    }

    /**
     * Builds a consumer; it does nothing until {@link #start()}.
     *
     * @throws IllegalArgumentException when a deduplicating route's record id could exceed the string-variable-limit
     */
    public static KinesisProcessConsumer create(
            InboundSubscription subscription,
            AwsConnection connection,
            RuntimeService runtimeService,
            HistoryService historyService,
            int stringVariableLimit,
            ProcessEngineConfigurationImpl configuration,
            Duration shutdownTimeout) {
        MessageHandler handler =
                new MessageHandler(subscription, runtimeService, historyService, stringVariableLimit, configuration);
        return new KinesisProcessConsumer(subscription, connection, handler, shutdownTimeout);
    }

    public InboundSubscription subscription() {
        return subscription;
    }

    /** The number of records handed to the engine successfully. */
    public long handledCount() {
        return handled.get();
    }

    /** The number of records given up under {@link FailureHandling#SKIP}. */
    public long skippedCount() {
        return skipped.get();
    }

    /** The shards this consumer holds the lease of, for status and tests. */
    public Set<String> ownedShards() {
        return ownedShards;
    }

    /**
     * Checks the engine, prepares the checkpoint store, reads the shard list once and starts the consumer thread.
     *
     * @throws AwsKinesisException when the stream does not exist, the checkpoint store cannot be used or AWS cannot be
     *     reached
     * @throws IllegalStateException when already started
     */
    public synchronized void start() {
        if (started) {
            throw new IllegalStateException("Kinesis subscription '" + subscription.name() + "' is already started");
        }
        started = true;
        handler.verifyEngine();
        store.prepare();
        refreshShards();
        thread = new Thread(this::run, "aws-kinesis-consumer-" + subscription.name());
        thread.setDaemon(true);
        thread.start();
        LOG.info(
                "Kinesis subscription '{}' started: stream '{}', {} shard(s), owner {}",
                subscription.name(),
                subscription.stream(),
                shards.size(),
                owner);
    }

    /**
     * Stops reading: lets the round in progress finish (at most the shutdown timeout, then the thread is interrupted),
     * releases the leases. Idempotent.
     */
    @Override
    public void close() {
        stopping = true;
        stopSignal.countDown();
        Thread running;
        synchronized (this) {
            running = thread;
        }
        if (running == null || running == Thread.currentThread()) {
            return;
        }
        try {
            if (!stopped.await(shutdownTimeout.toMillis(), TimeUnit.MILLISECONDS)) {
                LOG.warn(
                        "Kinesis subscription '{}' did not stop within {}: interrupting it",
                        subscription.name(),
                        shutdownTimeout);
                running.interrupt();
                if (!stopped.await(10, TimeUnit.SECONDS)) {
                    LOG.error(
                            "Kinesis subscription '{}' still runs after the interrupt; it releases its leases when it ends",
                            subscription.name());
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOG.warn("Interrupted while Kinesis subscription '{}' stops", subscription.name());
        }
    }

    // ---- consumer thread -------------------------------------------------------------------------------------

    private void run() {
        try {
            while (!stopping) {
                long now = System.nanoTime();
                if (now - lastRefresh >= subscription.shardRefreshInterval().toNanos()) {
                    try {
                        refreshShards();
                    } catch (RuntimeException e) {
                        LOG.warn(
                                "Kinesis subscription '{}': reading the shard list failed, the known shards go on: {}",
                                subscription.name(),
                                e.getMessage());
                        lastRefresh = now;
                    }
                }
                boolean busy = false;
                for (ShardState shard : new ArrayList<>(shards.values())) {
                    if (stopping) {
                        break;
                    }
                    try {
                        busy |= service(shard);
                    } catch (RuntimeException e) {
                        failShard(shard, "serving the shard", e);
                    }
                }
                ownedShards = Set.copyOf(owned());
                if (!busy && !stopping) {
                    sleep(subscription.pollInterval());
                }
            }
        } catch (Error e) {
            LOG.error("Kinesis subscription '{}' stopped by an error", subscription.name(), e);
            throw e;
        } catch (RuntimeException e) {
            LOG.error("Kinesis subscription '{}' stopped by an unexpected failure", subscription.name(), e);
            throw e;
        } finally {
            releaseAll();
            ownedShards = Set.of();
            stopped.countDown();
        }
    }

    private void sleep(Duration duration) {
        try {
            stopSignal.await(duration.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            // close() interrupts after the shutdown timeout: the loop ends
            stopping = true;
            Thread.currentThread().interrupt();
        }
    }

    private Set<String> owned() {
        Set<String> ids = new TreeSet<>();
        shards.values().stream().filter(s -> s.owned).forEach(s -> ids.add(s.id));
        return ids;
    }

    private void releaseAll() {
        for (ShardState shard : shards.values()) {
            if (shard.owned) {
                try {
                    store.release(key(shard.id), owner);
                } catch (RuntimeException e) {
                    LOG.warn(
                            "Kinesis subscription '{}': the lease of shard {} could not be released, it expires on its"
                                    + " own: {}",
                            subscription.name(),
                            shard.id,
                            e.getMessage());
                }
                shard.owned = false;
            }
        }
    }

    private String key(String shardId) {
        return subscription.name() + "#" + subscription.stream() + "#" + shardId;
    }

    // ---- shards ----------------------------------------------------------------------------------------------

    /**
     * Reads the shard list (all pages) and updates the known shards.
     *
     * @throws AwsKinesisException when the stream cannot be listed or has more than {@code max-shards} shards
     */
    private void refreshShards() {
        List<Shard> all = new ArrayList<>();
        String token = null;
        try {
            do {
                ListShardsRequest.Builder request = ListShardsRequest.builder();
                if (token == null) {
                    request.streamName(subscription.stream());
                } else {
                    request.nextToken(token);
                }
                ListShardsResponse response = connection.kinesis().listShards(request.build());
                all.addAll(response.shards());
                if (all.size() > subscription.maxShards()) {
                    throw new AwsKinesisException("Kinesis subscription '" + subscription.name()
                            + "': the stream has more than " + subscription.maxShards()
                            + " shards (max-shards); raise the limit if that is intended");
                }
                token = response.nextToken();
            } while (token != null);
        } catch (SdkException e) {
            throw new AwsKinesisException(
                    "Kinesis subscription '%s': cannot list the shards of stream '%s': %s"
                            .formatted(subscription.name(), subscription.stream(), Failures.reason(e)),
                    Failures.withoutMessages(e));
        }
        Map<String, Shard> listed = new HashMap<>();
        all.forEach(s -> listed.put(s.shardId(), s));
        for (Shard listedShard : all) {
            ShardState state = shards.get(listedShard.shardId());
            if (state == null) {
                state = new ShardState(listedShard.shardId());
                state.appearedLater = initialized;
                shards.put(state.id, state);
            }
            state.parents = new ArrayList<>();
            if (listedShard.parentShardId() != null) {
                state.parents.add(listedShard.parentShardId());
            }
            if (listedShard.adjacentParentShardId() != null) {
                state.parents.add(listedShard.adjacentParentShardId());
            }
            state.closed = listedShard.sequenceNumberRange() != null
                    && listedShard.sequenceNumberRange().endingSequenceNumber() != null;
        }
        // a shard that is no longer listed was trimmed away with its retention: nothing is left to read
        for (ShardState state : new ArrayList<>(shards.values())) {
            if (!listed.containsKey(state.id)) {
                if (state.owned) {
                    try {
                        store.release(key(state.id), owner);
                    } catch (RuntimeException e) {
                        LOG.warn("Kinesis subscription '{}': releasing a trimmed shard failed", subscription.name(), e);
                    }
                }
                shards.remove(state.id);
            }
        }
        initialized = true;
        lastRefresh = System.nanoTime();
    }

    /** Serves one shard once; returns whether it did work that makes another round useful at once. */
    private boolean service(ShardState shard) {
        if (shard.finished) {
            return false;
        }
        long now = System.nanoTime();
        Duration lease = subscription.leaseDuration();
        if (!shard.owned) {
            if (now < shard.nextAcquireAt || !eligible(shard)) {
                return false;
            }
            CheckpointStore.Acquisition acquisition = store.tryAcquire(key(shard.id), owner, lease);
            if (!acquisition.acquired()) {
                shard.nextAcquireAt = now + lease.toNanos() / 3;
                return false;
            }
            shard.owned = true;
            shard.leaseRenewedAt = now;
            shard.checkpoint = acquisition.checkpoint();
            shard.iterator = null;
            shard.pendingCheckpoint = null;
            if (CheckpointStore.SHARD_END.equals(shard.checkpoint)) {
                shard.finished = true;
                return false;
            }
            if (shard.checkpoint == null
                    && shard.closed
                    && !shard.horizon
                    && !shard.appearedLater
                    && subscription.startPosition() == StartPosition.LATEST) {
                // a shard that was closed before this subscription ever read: LATEST means "from now on", and a
                // closed shard has nothing newer. Not recorded in the store, so a restart decides the same way.
                LOG.info(
                        "Kinesis subscription '{}': shard {} is closed and has no checkpoint; start position LATEST"
                                + " skips it",
                        subscription.name(),
                        shard.id);
                shard.finished = true;
                release(shard);
                return false;
            }
        } else if (now - shard.leaseRenewedAt >= lease.toNanos() / 3) {
            if (!store.renew(key(shard.id), owner, lease)) {
                lose(shard);
                return false;
            }
            shard.leaseRenewedAt = now;
        }
        if (now < shard.retryAt) {
            return false;
        }
        if (shard.pendingCheckpoint != null && !writeCheckpoint(shard, shard.pendingCheckpoint)) {
            return false;
        }
        return poll(shard);
    }

    /** Whether the parents of the shard were read to their end (or are gone), so the shard may be read. */
    private boolean eligible(ShardState shard) {
        for (String parentId : shard.parents) {
            ShardState parent = shards.get(parentId);
            if (parent == null || parent.finished) {
                continue;
            }
            if (CheckpointStore.SHARD_END.equals(store.read(key(parentId)))) {
                parent.finished = true;
                shard.horizon = true;
                continue;
            }
            return false;
        }
        return true;
    }

    private void lose(ShardState shard) {
        LOG.warn(
                "Kinesis subscription '{}': the lease of shard {} was taken over by another node (or expired); this"
                        + " node stops reading it",
                subscription.name(),
                shard.id);
        shard.owned = false;
        shard.iterator = null;
        shard.pendingCheckpoint = null;
        shard.nextAcquireAt = System.nanoTime() + subscription.leaseDuration().toNanos();
    }

    private void release(ShardState shard) {
        try {
            store.release(key(shard.id), owner);
        } catch (RuntimeException e) {
            LOG.warn(
                    "Kinesis subscription '{}': releasing shard {} failed: {}",
                    subscription.name(),
                    shard.id,
                    e.getMessage());
        }
        shard.owned = false;
    }

    /**
     * Reads one batch of the shard and hands its records to the engine in order.
     *
     * @return whether more records are probably waiting (the batch was full)
     */
    private boolean poll(ShardState shard) {
        long now = System.nanoTime();
        GetRecordsResponse response;
        try {
            if (shard.iterator == null) {
                shard.iterator = iteratorFor(shard);
            }
            response = connection
                    .kinesis()
                    .getRecords(GetRecordsRequest.builder()
                            .shardIterator(shard.iterator)
                            .limit(subscription.maxRecords())
                            .build());
        } catch (ExpiredIteratorException e) {
            // the iterator lived more than 5 minutes (a blocked shard): read from the checkpoint again
            shard.iterator = null;
            return true;
        } catch (ProvisionedThroughputExceededException e) {
            shard.retryAt = now + subscription.pollInterval().toNanos();
            return false;
        } catch (SdkException e) {
            shard.iterator = null;
            failShard(shard, "reading the shard", e);
            return false;
        }
        shard.errors = 0;
        List<Record> records = response.records();
        String lastDone = null;
        boolean blocked = false;
        for (Record record : records) {
            if (stopping) {
                blocked = true;
                break;
            }
            if (alreadyCheckpointed(shard, record.sequenceNumber())) {
                // sequence numbers of a shard only grow: a record at or before the checkpoint was handled already
                LOG.debug(
                        "Kinesis subscription '{}': record {} is at or before the checkpoint, not handled again",
                        subscription.name(),
                        record.sequenceNumber());
                continue;
            }
            if (!process(shard, record)) {
                blocked = true;
                break;
            }
            lastDone = record.sequenceNumber();
        }
        if (blocked) {
            shard.iterator = null;
            if (lastDone != null) {
                writeCheckpoint(shard, lastDone);
            }
            return false;
        }
        if (response.nextShardIterator() == null) {
            // the shard is closed and read to its end: its children may start
            if (writeCheckpoint(shard, CheckpointStore.SHARD_END)) {
                shard.finished = true;
                release(shard);
                LOG.info("Kinesis subscription '{}': shard {} was read to its end", subscription.name(), shard.id);
            }
            return false;
        }
        shard.iterator = response.nextShardIterator();
        if (lastDone != null && !writeCheckpoint(shard, lastDone)) {
            return false;
        }
        return records.size() >= subscription.maxRecords();
    }

    /** Whether the sequence number is not after the checkpoint of the shard (both are decimal numbers up to 129 digits). */
    private static boolean alreadyCheckpointed(ShardState shard, String sequenceNumber) {
        String checkpoint = shard.checkpoint;
        if (checkpoint == null
                || !checkpoint.chars().allMatch(Character::isDigit)
                || sequenceNumber == null
                || sequenceNumber.length() > 129
                || !sequenceNumber.chars().allMatch(Character::isDigit)) {
            return false;
        }
        return new java.math.BigInteger(sequenceNumber).compareTo(new java.math.BigInteger(checkpoint)) <= 0;
    }

    private String iteratorFor(ShardState shard) {
        GetShardIteratorRequest.Builder request = GetShardIteratorRequest.builder()
                .streamName(subscription.stream())
                .shardId(shard.id);
        if (shard.checkpoint != null) {
            request.shardIteratorType(ShardIteratorType.AFTER_SEQUENCE_NUMBER).startingSequenceNumber(shard.checkpoint);
        } else if (shard.horizon || shard.appearedLater || subscription.startPosition() == StartPosition.EARLIEST) {
            request.shardIteratorType(ShardIteratorType.TRIM_HORIZON);
        } else {
            request.shardIteratorType(ShardIteratorType.LATEST);
        }
        GetShardIteratorRequest built = request.build();
        LOG.info(
                "Kinesis subscription '{}': shard {} is read from {}",
                subscription.name(),
                shard.id,
                built.shardIteratorTypeAsString());
        return connection.kinesis().getShardIterator(built).shardIterator();
    }

    /**
     * Stores the checkpoint. A store that cannot be reached keeps the checkpoint pending: the shard reads nothing more
     * until it could be written.
     */
    private boolean writeCheckpoint(ShardState shard, String sequenceNumber) {
        try {
            if (store.checkpoint(key(shard.id), owner, sequenceNumber, subscription.leaseDuration())) {
                shard.checkpoint = sequenceNumber;
                shard.pendingCheckpoint = null;
                shard.leaseRenewedAt = System.nanoTime();
                return true;
            }
            lose(shard);
            return false;
        } catch (RuntimeException e) {
            shard.pendingCheckpoint = sequenceNumber;
            failShard(shard, "storing the checkpoint", e);
            return false;
        }
    }

    // ---- one record ------------------------------------------------------------------------------------------

    /**
     * Hands one record to the engine, applying {@link FailureHandling}.
     *
     * @return {@code true} when the record is done (handled or given up), {@code false} when the shard must wait and
     *     read the record again
     */
    private boolean process(ShardState shard, Record record) {
        String coordinates = subscription.stream() + "/" + shard.id + "/" + record.sequenceNumber();
        try {
            handler.handle(toMessage(shard, record));
            shard.attempts = 0;
            handled.incrementAndGet();
            return true;
        } catch (MappingException e) {
            shard.attempts++;
            LOG.error(
                    "Kinesis subscription '{}': record {} does not fit the mapping: {}",
                    subscription.name(),
                    coordinates,
                    e.getMessage());
            LOG.debug("Mapping failure of record {}", coordinates, e);
            if (subscription.onFailure() == FailureHandling.SKIP) {
                LOG.error(
                        "Kinesis subscription '{}': record {} is SKIPPED and lost (on-failure SKIP)",
                        subscription.name(),
                        coordinates);
                skipped.incrementAndGet();
                shard.attempts = 0;
                return true;
            }
            return blocked(shard, coordinates);
        } catch (RuntimeException e) {
            shard.attempts++;
            LOG.error(
                    "Kinesis subscription '{}': the engine could not take record {} (attempt {}): {}",
                    subscription.name(),
                    coordinates,
                    shard.attempts,
                    e.getClass().getName());
            LOG.debug("Engine failure for record {}", coordinates, e);
            if (subscription.onFailure() == FailureHandling.SKIP && shard.attempts >= subscription.maxAttempts()) {
                LOG.error(
                        "Kinesis subscription '{}': record {} is SKIPPED and lost after {} attempts (on-failure SKIP)",
                        subscription.name(),
                        coordinates,
                        shard.attempts);
                skipped.incrementAndGet();
                shard.attempts = 0;
                return true;
            }
            return blocked(shard, coordinates);
        }
    }

    private boolean blocked(ShardState shard, String coordinates) {
        shard.attempts = Math.max(shard.attempts, 1);
        long backoff = backoff(shard.attempts);
        shard.retryAt = System.nanoTime() + backoff;
        LOG.error(
                "Kinesis subscription '{}': shard {} waits {} ms before it reads record {} again (on-failure BLOCK)",
                subscription.name(),
                shard.id,
                TimeUnit.NANOSECONDS.toMillis(backoff),
                coordinates);
        return false;
    }

    private long backoff(int failures) {
        long base = subscription.retryBackoff().toNanos();
        long max = subscription.maxRetryBackoff().toNanos();
        long wait = base;
        for (int i = 1; i < failures && wait < max; i++) {
            wait = Math.min(max, wait * 2);
        }
        return Math.min(max, wait);
    }

    private InboundMessage toMessage(ShardState shard, Record record) {
        String coordinates = subscription.stream() + "/" + shard.id + "/" + record.sequenceNumber();
        byte[] data = record.data().asByteArrayUnsafe();
        if (data.length > subscription.maxBodyBytes()) {
            throw new MappingException("record %s: the data has %d bytes, the limit is %d (max-body-bytes)"
                    .formatted(coordinates, data.length, subscription.maxBodyBytes()));
        }
        String body;
        if (subscription.bodyFormat() == BodyFormat.BASE64) {
            body = Base64.getEncoder().encodeToString(data);
        } else {
            try {
                body = StandardCharsets.UTF_8
                        .newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(data))
                        .toString();
            } catch (CharacterCodingException e) {
                throw new MappingException(
                        "record %s: the data is not valid UTF-8 (use body-format BASE64 for binary data)"
                                .formatted(coordinates),
                        Failures.withoutMessages(e));
            }
        }
        return new InboundMessage(
                subscription.stream(),
                shard.id,
                record.sequenceNumber(),
                record.partitionKey(),
                body,
                data.length,
                record.approximateArrivalTimestamp(),
                jsonMapper);
    }

    private void failShard(ShardState shard, String what, RuntimeException e) {
        shard.errors++;
        String reason =
                e instanceof SdkException ? Failures.reason(e) : e.getClass().getSimpleName() + ": " + e.getMessage();
        long backoff = backoff(shard.errors);
        shard.retryAt = System.nanoTime() + backoff;
        if (shard.errors >= LOUD_AFTER_FAILURES) {
            LOG.error(
                    "Kinesis subscription '{}': {} of shard {} failed {} times in a row, next attempt in {} ms: {}",
                    subscription.name(),
                    what,
                    shard.id,
                    shard.errors,
                    TimeUnit.NANOSECONDS.toMillis(backoff),
                    reason);
        } else {
            LOG.warn(
                    "Kinesis subscription '{}': {} of shard {} failed, next attempt in {} ms: {}",
                    subscription.name(),
                    what,
                    shard.id,
                    TimeUnit.NANOSECONDS.toMillis(backoff),
                    reason);
        }
        LOG.debug("Failure of subscription '{}', shard {}", subscription.name(), shard.id, e);
    }

    /** The state of one shard; touched by the consumer thread only. */
    private static final class ShardState {
        final String id;
        List<String> parents = List.of();
        boolean closed;
        boolean appearedLater;
        boolean horizon;
        boolean owned;
        boolean finished;
        String checkpoint;
        String pendingCheckpoint;
        String iterator;
        long leaseRenewedAt;
        long nextAcquireAt;
        long retryAt;
        int attempts;
        int errors;

        ShardState(String id) {
            this.id = id;
        }
    }
}
