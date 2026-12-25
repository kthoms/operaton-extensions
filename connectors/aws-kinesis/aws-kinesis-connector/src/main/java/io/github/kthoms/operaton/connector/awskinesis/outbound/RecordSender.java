/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.outbound;

import io.github.kthoms.operaton.connector.awskinesis.AwsConnection;
import io.github.kthoms.operaton.connector.awskinesis.internal.Failures;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.kinesis.model.PutRecordRequest;
import software.amazon.awssdk.services.kinesis.model.PutRecordResponse;
import software.amazon.awssdk.services.kinesis.model.PutRecordsRequest;
import software.amazon.awssdk.services.kinesis.model.PutRecordsRequestEntry;
import software.amazon.awssdk.services.kinesis.model.PutRecordsResponse;
import software.amazon.awssdk.services.kinesis.model.PutRecordsResultEntry;

/**
 * Puts records to Kinesis, immediately or after the engine transaction committed.
 *
 * <p>Thread-safe: holds only the thread-safe failure handler and the {@link AfterCommitDispatcher}; the SDK clients are
 * those of the {@link AwsConnection}.
 *
 * <p><b>Delivery semantics.</b> {@link #sendAfterCommit} registers the send as a transaction listener on {@code
 * COMMITTED}: nothing is sent when the transaction rolls back, and records are only sent for a state that is durable in
 * the engine database. The listener only queues the send on the bounded sender threads of an {@link
 * AfterCommitDispatcher} and returns: the engine fires {@code COMMITTED} before it closes the command's database
 * connection, so a send inside the listener would hold that connection and the job thread for as long as AWS is
 * unreachable. The commit and the send are not atomic: if the JVM dies between them, or AWS is unavailable, the records
 * are lost (reported to the {@link DeliveryFailureHandler}); the SDK retries transient errors, so records may also be
 * stored although the call reported a timeout (at-least-once). Records of one transaction are queued in order and put
 * in order when the dispatcher has a single thread. Use an outbox table when that is not acceptable.
 *
 * <p><b>PutRecords.</b> A {@code PutRecords} call can store some records and reject others (the service reports
 * {@code FailedRecordCount}). Only the rejected records are sent again, up to {@code put-records-max-attempts} times,
 * with a short growing wait, and never past {@code max-call-duration} (each attempt's api-call-timeout is cut to the
 * time left); when records are still rejected the call fails and the records that were stored stay stored, so a retry
 * of the job (or of the process step) puts them again.
 *
 * <p>{@link #close()} drains the queued sends (bounded by the dispatcher's shutdown timeout).
 */
public final class RecordSender implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(RecordSender.class);

    private static final int MAX_SHOWN_INDEXES = 50;
    private static final long RETRY_WAIT_MILLIS = 100;
    private static final long MAX_RETRY_WAIT_MILLIS = 2000;

    private final DeliveryFailureHandler failureHandler;
    private final AfterCommitDispatcher dispatcher;

    /** A sender with an {@link AfterCommitDispatcher} with the defaults. */
    public RecordSender(DeliveryFailureHandler failureHandler) {
        this(failureHandler, new AfterCommitDispatcher());
    }

    /**
     * @param failureHandler called when an after-commit send fails
     * @param dispatcher the sender threads of after-commit sends; owned by this sender from now on (closed by {@link
     *     #close()})
     */
    public RecordSender(DeliveryFailureHandler failureHandler, AfterCommitDispatcher dispatcher) {
        this.failureHandler = Objects.requireNonNull(failureHandler, "failureHandler");
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher");
    }

    /**
     * Registers the send to run after the current engine transaction committed. Must be called from within an engine
     * command (a delegate, listener, connector).
     *
     * @throws IllegalStateException when there is no current engine command
     */
    public void sendAfterCommit(AwsConnection connection, OutboundMessage message) {
        Objects.requireNonNull(connection, "connection");
        Objects.requireNonNull(message, "message");
        // Operaton 2.2 throws when there is no command, older versions return null
        CommandContext commandContext;
        try {
            commandContext = Context.getCommandContext();
        } catch (IllegalStateException e) {
            throw noCommand(e);
        }
        if (commandContext == null) {
            throw noCommand(null);
        }
        AfterCommitBatch.add(
                commandContext,
                new AfterCommitSend(connection, message).description(),
                () -> {
                    try {
                        dispatcher.submit(new AfterCommitSend(connection, message));
                    } catch (RejectedExecutionException e) {
                        failureHandler.onRejected(
                                message,
                                new AwsDeliveryException(
                                        "Records were not queued for sending: the after-commit queue is full or closed"));
                    }
                },
                reason -> failureHandler.onRejected(
                        message,
                        new AwsDeliveryException(
                                "Records were not delivered after the commit: the transaction did not complete"
                                        + " (details in the ERROR log)")));
    }

    /** One queued after-commit send; carries what is needed to report it when it cannot be sent. */
    private final class AfterCommitSend implements AfterCommitDispatcher.Task {
        private final AwsConnection connection;
        private final OutboundMessage message;

        AfterCommitSend(AwsConnection connection, OutboundMessage message) {
            this.connection = connection;
            this.message = message;
        }

        @Override
        public void run() {
            try {
                sendNow(connection, message);
            } catch (AwsDeliveryException e) {
                report(e);
            }
        }

        @Override
        public String description() {
            return "%s of %d record(s) to stream '%s' via AWS connection '%s'"
                    .formatted(message.operation(), message.records().size(), message.stream(), connection.name());
        }

        @Override
        public void onAbandoned(RuntimeException reason) {
            report(new AwsDeliveryException(
                    "Records were not sent: the engine shut down before they could be delivered"));
        }

        private void report(AwsDeliveryException failure) {
            try {
                failureHandler.onFailure(message, failure);
            } catch (RuntimeException | Error handlerFailure) {
                if (handlerFailure instanceof VirtualMachineError vme) {
                    // rethrown, not swallowed: on the abandon path the dispatcher logs it and close() rethrows it
                    // after the last abandoned message; on a sender thread the uncaught-exception handler prints it
                    throw vme;
                }
                // nobody is waiting on a sender thread: the failure of the handler itself must still be visible
                handlerFailure.addSuppressed(failure);
                LOG.error(
                        "The Kinesis failure handler failed for {} of {} record(s) to stream '{}'",
                        message.operation(),
                        message.records().size(),
                        message.stream(),
                        handlerFailure);
            }
        }
    }

    private static IllegalStateException noCommand(Throwable cause) {
        return new IllegalStateException("Cannot send to Kinesis after commit: no engine command is active", cause);
    }

    /**
     * Sends the records now. Not transactional: a rollback of the current engine transaction does not recall them.
     *
     * <p>Once Kinesis has confirmed the call, nothing that follows fails it (a retry would store the records again): an
     * answer that cannot be read leaves the shard and sequence number of the result unset and is logged at WARN.
     *
     * @throws AwsDeliveryException when AWS rejects the records or cannot be reached
     */
    public PutResult sendNow(AwsConnection connection, OutboundMessage message) {
        Objects.requireNonNull(connection, "connection");
        Objects.requireNonNull(message, "message");
        PutResult result = message.operation() == OutboundMessage.Operation.PUT_RECORD
                ? putRecord(connection, message)
                : putRecords(connection, message);
        LOG.debug("Sent {} record(s) to stream '{}'", result.recordCount(), message.stream());
        return result;
    }

    private static PutResult putRecord(AwsConnection connection, OutboundMessage message) {
        OutboundRecord record = message.records().get(0);
        PutRecordRequest.Builder request = PutRecordRequest.builder()
                .streamName(message.stream())
                .partitionKey(record.partitionKey())
                .data(SdkBytes.fromByteArray(record.data()));
        if (record.explicitHashKey() != null) {
            request.explicitHashKey(record.explicitHashKey());
        }
        PutRecordResponse response;
        try {
            response = connection.kinesis().putRecord(request.build());
        } catch (SdkException e) {
            throw new AwsDeliveryException(
                    "PutRecord on AWS connection '%s' failed: %s".formatted(connection.name(), Failures.reason(e)),
                    Failures.withoutMessages(e));
        }
        // from here on the record is stored: nothing may fail the call
        try {
            String shardId = response.shardId();
            String sequenceNumber = response.sequenceNumber();
            if (shardId == null || shardId.isBlank() || sequenceNumber == null || sequenceNumber.isBlank()) {
                LOG.warn(
                        "Kinesis accepted a record for stream '{}' (AWS connection '{}') but the answer has no readable"
                                + " shard id or sequence number; the result variables stay unset",
                        message.stream(),
                        connection.name());
                return new PutResult(1, null, null);
            }
            return new PutResult(1, shardId, sequenceNumber);
        } catch (RuntimeException e) {
            LOG.warn(
                    "Kinesis accepted a record for stream '{}' (AWS connection '{}') but its answer could not be read"
                            + " ({}); the result variables stay unset",
                    message.stream(),
                    connection.name(),
                    e.getClass().getSimpleName());
            return new PutResult(1, null, null);
        }
    }

    private static PutResult putRecords(AwsConnection connection, OutboundMessage message) {
        int maxAttempts = connection.config().getPutRecordsMaxAttempts();
        Duration maxCallDuration = connection.config().getMaxCallDuration();
        long deadline = System.nanoTime() + maxCallDuration.toNanos();
        List<OutboundRecord> pending = message.records();
        // the position of each pending record in the original call, for the failure message
        List<Integer> pendingIndexes = new ArrayList<>();
        for (int i = 0; i < pending.size(); i++) {
            pendingIndexes.add(i);
        }
        // the error codes of the last rejection, for the message when max-call-duration runs out
        Map<String, Integer> lastCodes = new TreeMap<>();
        for (int attempt = 1; ; attempt++) {
            List<PutRecordsRequestEntry> entries = new ArrayList<>();
            for (OutboundRecord record : pending) {
                PutRecordsRequestEntry.Builder entry = PutRecordsRequestEntry.builder()
                        .partitionKey(record.partitionKey())
                        .data(SdkBytes.fromByteArray(record.data()));
                if (record.explicitHashKey() != null) {
                    entry.explicitHashKey(record.explicitHashKey());
                }
                entries.add(entry.build());
            }
            // each attempt (with the SDK's own retries) ends by the deadline of the whole call
            Duration left = Duration.ofNanos(deadline - System.nanoTime());
            if (attempt > 1 && (left.isZero() || left.isNegative())) {
                throw stillRejected(
                        connection, message, pendingIndexes, attempt - 1, ranOut(maxCallDuration, lastCodes));
            }
            boolean cutToTimeLeft = left.compareTo(connection.config().getApiCallTimeout()) < 0;
            Duration callTimeout = min(connection.config().getApiCallTimeout(), left);
            Duration attemptTimeout = min(connection.config().getApiCallAttemptTimeout(), callTimeout);
            PutRecordsResponse response;
            try {
                response = connection
                        .kinesis()
                        .putRecords(PutRecordsRequest.builder()
                                .streamName(message.stream())
                                .records(entries)
                                .overrideConfiguration(
                                        o -> o.apiCallTimeout(callTimeout).apiCallAttemptTimeout(attemptTimeout))
                                .build());
            } catch (SdkException e) {
                if (cutToTimeLeft && "timeout".equals(Failures.reason(e))) {
                    // the attempt had only the time left of max-call-duration and used it up
                    if (attempt == 1) {
                        // nothing was rejected before: the answer to this attempt is unknown
                        throw new AwsDeliveryException(
                                ("PutRecords on AWS connection '%s' failed at attempt 1: max-call-duration (%s) ran out"
                                                + " during the attempt; none of the %d record(s) is confirmed (Kinesis may"
                                                + " have stored some or all of them: a retry of the job can put them"
                                                + " again, as duplicates)")
                                        .formatted(
                                                connection.name(),
                                                maxCallDuration,
                                                message.records().size()),
                                Failures.withoutMessages(e));
                    }
                    throw stillRejected(
                            connection,
                            message,
                            pendingIndexes,
                            attempt,
                            ranOut(maxCallDuration, lastCodes).replace("ran out", "ran out during the attempt"));
                }
                if (attempt == 1) {
                    throw new AwsDeliveryException(
                            "PutRecords on AWS connection '%s' failed: %s"
                                    .formatted(connection.name(), Failures.reason(e)),
                            Failures.withoutMessages(e));
                }
                throw new AwsDeliveryException(
                        ("PutRecords on AWS connection '%s' failed at attempt %d: %s; %d of %d record(s) rejected"
                                        + " before were not confirmed (rejected record indexes %s, counted from 0 in"
                                        + " this call); the other %d record(s) were stored and stay stored")
                                .formatted(
                                        connection.name(),
                                        attempt,
                                        Failures.reason(e),
                                        pendingIndexes.size(),
                                        message.records().size(),
                                        indexes(pendingIndexes),
                                        message.records().size() - pendingIndexes.size()),
                        Failures.withoutMessages(e));
            }
            Integer failed = response.failedRecordCount();
            if (failed == null || failed == 0) {
                // confirmed: the answer is only counted, nothing in it can fail the call
                return new PutResult(message.records().size(), null, null);
            }
            List<PutRecordsResultEntry> results = response.records();
            if (results == null || results.size() != pending.size()) {
                throw new AwsDeliveryException(
                        "PutRecords on AWS connection '%s': %d record(s) were rejected and the answer does not say which; records that were accepted stay stored"
                                .formatted(connection.name(), failed));
            }
            List<OutboundRecord> rejected = new ArrayList<>();
            List<Integer> rejectedIndexes = new ArrayList<>();
            Map<String, Integer> codes = new TreeMap<>();
            for (int i = 0; i < results.size(); i++) {
                String code = results.get(i).errorCode();
                if (code != null) {
                    rejected.add(pending.get(i));
                    rejectedIndexes.add(pendingIndexes.get(i));
                    codes.merge(code, 1, Integer::sum);
                }
            }
            if (rejected.isEmpty()) {
                // FailedRecordCount > 0 but no entry has an error code: nothing readable to retry
                throw new AwsDeliveryException(
                        "PutRecords on AWS connection '%s': %d record(s) were rejected and no entry has an error code; records that were accepted stay stored"
                                .formatted(connection.name(), failed));
            }
            if (attempt >= maxAttempts) {
                throw stillRejected(connection, message, rejectedIndexes, attempt, "error codes " + codes);
            }
            long wait = retryWaitMillis(attempt);
            if (deadline - System.nanoTime() <= TimeUnit.MILLISECONDS.toNanos(wait)) {
                throw stillRejected(
                        connection,
                        message,
                        rejectedIndexes,
                        attempt,
                        "error codes " + codes + "; max-call-duration (" + maxCallDuration
                                + ") leaves no time for another attempt");
            }
            LOG.warn(
                    "PutRecords to stream '{}' (AWS connection '{}'): {} record(s) rejected (error codes {}), attempt {}"
                            + " of {}: sending the rejected records again",
                    message.stream(),
                    connection.name(),
                    rejected.size(),
                    codes,
                    attempt,
                    maxAttempts);
            pending = rejected;
            pendingIndexes = rejectedIndexes;
            lastCodes = codes;
            pause(connection, wait);
        }
    }

    private static AwsDeliveryException stillRejected(
            AwsConnection connection,
            OutboundMessage message,
            List<Integer> rejectedIndexes,
            int attempts,
            String why) {
        return new AwsDeliveryException(
                ("PutRecords on AWS connection '%s': %d of %d record(s) were still rejected after %d attempt(s)"
                                + " (%s; rejected record indexes %s, counted from 0 in this call);"
                                + " the other %d record(s) were stored and stay stored")
                        .formatted(
                                connection.name(),
                                rejectedIndexes.size(),
                                message.records().size(),
                                attempts,
                                why,
                                indexes(rejectedIndexes),
                                message.records().size() - rejectedIndexes.size()));
    }

    private static String ranOut(Duration maxCallDuration, Map<String, Integer> lastCodes) {
        return "max-call-duration (" + maxCallDuration + ") ran out"
                + (lastCodes.isEmpty() ? "" : "; error codes " + lastCodes);
    }

    private static Duration min(Duration a, Duration b) {
        return a.compareTo(b) <= 0 ? a : b;
    }

    private static long retryWaitMillis(int attempt) {
        return Math.min(MAX_RETRY_WAIT_MILLIS, RETRY_WAIT_MILLIS << Math.min(attempt - 1, 10));
    }

    /** The indexes for a message: at most {@value #MAX_SHOWN_INDEXES}, then the count of the rest. */
    private static String indexes(List<Integer> indexes) {
        if (indexes.size() <= MAX_SHOWN_INDEXES) {
            return indexes.toString();
        }
        return indexes.subList(0, MAX_SHOWN_INDEXES) + " and " + (indexes.size() - MAX_SHOWN_INDEXES) + " more";
    }

    private static void pause(AwsConnection connection, long wait) {
        try {
            TimeUnit.MILLISECONDS.sleep(wait);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AwsDeliveryException(
                    "PutRecords on AWS connection '%s' was interrupted while it waited to send rejected records again"
                            .formatted(connection.name()),
                    e);
        }
    }

    /**
     * Sends the queued after-commit records (at most the dispatcher's shutdown timeout; the rest is reported to the
     * failure handler). Call before the AWS clients are closed.
     */
    @Override
    public void close() {
        dispatcher.close();
    }
}
