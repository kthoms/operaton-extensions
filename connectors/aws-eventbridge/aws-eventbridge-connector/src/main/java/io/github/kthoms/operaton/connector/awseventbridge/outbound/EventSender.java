/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge.outbound;

import io.github.kthoms.operaton.connector.awseventbridge.AwsEventbridgeConfig;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Supplier;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.eventbridge.EventBridgeClient;
import software.amazon.awssdk.services.eventbridge.model.PutEventsRequest;
import software.amazon.awssdk.services.eventbridge.model.PutEventsRequestEntry;
import software.amazon.awssdk.services.eventbridge.model.PutEventsResponse;
import software.amazon.awssdk.services.eventbridge.model.PutEventsResultEntry;
import software.amazon.awssdk.services.scheduler.SchedulerClient;
import software.amazon.awssdk.services.scheduler.model.ActionAfterCompletion;
import software.amazon.awssdk.services.scheduler.model.ConflictException;
import software.amazon.awssdk.services.scheduler.model.CreateScheduleRequest;
import software.amazon.awssdk.services.scheduler.model.CreateScheduleResponse;
import software.amazon.awssdk.services.scheduler.model.FlexibleTimeWindowMode;
import software.amazon.awssdk.services.scheduler.model.Target;

/**
 * Puts events and creates schedules, immediately or after the engine transaction committed.
 *
 * <p>Thread-safe: holds the immutable configuration snapshot, the thread-safe failure handler and the {@link
 * AfterCommitDispatcher}; the SDK clients are thread-safe.
 *
 * <p><b>Delivery semantics.</b> {@link #sendAfterCommit} registers the delivery as a transaction listener on {@code
 * COMMITTED}: nothing is sent when the transaction rolls back, and only for a state that is durable in the engine
 * database. The listener only queues the delivery on the bounded sender threads and returns, so an unreachable AWS never
 * holds the job thread or the database connection. The commit and the delivery are not atomic: if the JVM dies between
 * them, or AWS stays unavailable, the delivery is lost (reported to the {@link DeliveryFailureHandler}). The SDK retries
 * transient errors and a lost answer can follow an accepted call, so an event may be put twice: EventBridge delivers at
 * least once. Use an outbox table when that is not acceptable.
 *
 * <p><b>Failed entries.</b> {@code PutEvents} answers HTTP 200 although single entries failed. Entries that fail with
 * a retryable error code ({@code InternalFailure}, {@code ThrottlingException}) are sent again, only those, up to
 * {@code max-entry-attempts} times with a doubling wait, and never beyond {@code max-call-duration}: another attempt
 * starts only when the wait plus a full {@code api-call-timeout} still fit into the time left, so the call as a whole
 * (which holds the engine transaction and its database connection with {@code IMMEDIATE}) stays within the bound. What
 * still failed is reported in the {@link PutEventsResult}.
 */
public final class EventSender implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(EventSender.class);
    private static final Set<String> RETRYABLE = Set.of("InternalFailure", "ThrottlingException");
    private static final int MAX_EVENT_ID = 64;
    private static final int MAX_ARN = 512;

    private final AwsEventbridgeConfig config;
    private final Supplier<EventBridgeClient> events;
    private final Supplier<SchedulerClient> scheduler;
    private final DeliveryFailureHandler failureHandler;
    private final AfterCommitDispatcher dispatcher;
    private final Sleeper sleeper;

    /**
     * @param config the validated settings; the sender reads the retry and deadline settings
     * @param events the EventBridge client, created on first use
     * @param scheduler the Scheduler client, created on first use
     * @param failureHandler called when an after-commit delivery fails
     * @param dispatcher the sender threads; owned by this sender from now on (closed by {@link #close()})
     * @param sleeper the wait between retries
     */
    public EventSender(
            AwsEventbridgeConfig config,
            Supplier<EventBridgeClient> events,
            Supplier<SchedulerClient> scheduler,
            DeliveryFailureHandler failureHandler,
            AfterCommitDispatcher dispatcher,
            Sleeper sleeper) {
        this.config = Objects.requireNonNull(config, "config");
        this.events = Objects.requireNonNull(events, "events");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.failureHandler = Objects.requireNonNull(failureHandler, "failureHandler");
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher");
        this.sleeper = Objects.requireNonNull(sleeper, "sleeper");
    }

    /**
     * Registers the delivery to run after the current engine transaction committed. Must be called from within an
     * engine command.
     *
     * @throws IllegalStateException when there is no current engine command
     */
    public void sendAfterCommit(Outbound work) {
        Objects.requireNonNull(work, "work");
        // Operaton 2.2 throws when there is no command, older versions return null
        CommandContext commandContext;
        try {
            commandContext = Context.getCommandContext();
        } catch (IllegalStateException e) {
            throw noCommand(work, e);
        }
        if (commandContext == null) {
            throw noCommand(work, null);
        }
        AfterCommitBatch.add(
                commandContext,
                work.description(),
                () -> {
                    try {
                        dispatcher.submit(new AfterCommitDelivery(work));
                    } catch (RejectedExecutionException e) {
                        failureHandler.onRejected(
                                work,
                                new AwsDeliveryException(
                                        work.description()
                                                + " was not queued for sending: the after-commit queue is full or closed",
                                        e));
                    }
                },
                reason -> failureHandler.onRejected(work, new AwsDeliveryException(reason.getMessage(), reason)));
    }

    private static IllegalStateException noCommand(Outbound work, Throwable cause) {
        return new IllegalStateException(
                work.description() + " cannot be made after commit: no engine command is active", cause);
    }

    /** One queued after-commit delivery; knows what it is so shutdown can report it. */
    private final class AfterCommitDelivery implements AfterCommitDispatcher.Task {
        private final Outbound work;

        AfterCommitDelivery(Outbound work) {
            this.work = work;
        }

        @Override
        public void run() {
            try {
                if (work instanceof EventBatch batch) {
                    PutEventsResult result = putEventsNow(batch);
                    if (!result.failures().isEmpty()) {
                        report(partialFailure(result));
                    }
                } else if (work instanceof ScheduleSpec spec) {
                    scheduleNow(spec);
                }
            } catch (AwsDeliveryException e) {
                report(e);
            } catch (RuntimeException e) {
                report(new AwsDeliveryException(
                        work.description() + " failed with an unexpected "
                                + e.getClass().getSimpleName(),
                        Remote.redacted(e)));
            }
        }

        @Override
        public String description() {
            return work.description();
        }

        @Override
        public void onAbandoned(RuntimeException reason) {
            report(new AwsDeliveryException(reason.getMessage(), reason));
        }

        private void report(AwsDeliveryException failure) {
            try {
                failureHandler.onFailure(work, failure);
            } catch (RuntimeException | Error handlerFailure) {
                if (handlerFailure instanceof VirtualMachineError vme) {
                    throw vme;
                }
                handlerFailure.addSuppressed(failure);
                LOG.error("The failure handler failed for {}", work.logSummary(), handlerFailure);
            }
        }
    }

    /**
     * Puts the events now, and sends again the entries that failed with a retryable error. Not transactional: a
     * rollback of the current engine transaction does not recall what AWS accepted.
     *
     * @return what was accepted and what failed; failed entries do not throw, see {@link #partialFailure}
     * @throws AwsDeliveryException when AWS cannot be reached or answers an error for the whole call, or its answer
     *     reports failed entries without telling which; it carries what was accepted before, if anything
     */
    public PutEventsResult putEventsNow(EventBatch batch) {
        Objects.requireNonNull(batch, "batch");
        List<EventEntry> entries = batch.entries();
        int total = entries.size();
        long start = System.nanoTime();
        String[] ids = new String[total];
        boolean[] accepted = new boolean[total];
        TreeMap<Integer, String> failed = new TreeMap<>();
        boolean readable = true;
        List<Integer> pending = new ArrayList<>();
        for (int i = 0; i < total; i++) {
            pending.add(i);
        }
        int attempt = 0;
        while (true) {
            attempt++;
            List<PutEventsRequestEntry> requestEntries = new ArrayList<>();
            for (int index : pending) {
                requestEntries.add(toRequestEntry(entries.get(index)));
            }
            PutEventsResponse response;
            try {
                response = events.get()
                        .putEvents(PutEventsRequest.builder()
                                .entries(requestEntries)
                                .build());
            } catch (SdkException e) {
                PutEventsResult partial = attempt > 1 ? result(ids, accepted, failed, readable, attempt - 1) : null;
                throw new AwsDeliveryException(
                        "PutEvents failed: " + Remote.describe(e)
                                + (partial != null
                                        ? "; " + partial.acceptedCount() + " of " + total
                                                + " entries were accepted by an earlier attempt"
                                        : ""),
                        Remote.redacted(e),
                        partial);
            }
            List<PutEventsResultEntry> answers = response.entries();
            Integer failedCount = response.failedEntryCount();
            if (answers == null || answers.size() != pending.size()) {
                if (failedCount != null && failedCount == 0) {
                    LOG.warn(
                            "EventBridge confirmed {} event(s) without failed entries but its answer did not list one"
                                    + " entry per event: the events were accepted, their ids are unknown",
                            pending.size());
                    readable = false;
                    for (int index : pending) {
                        accepted[index] = true;
                        failed.remove(index);
                    }
                    pending = List.of();
                    break;
                }
                // not a confirmation: some or all of the events may exist at AWS although the answer does not say which
                throw new AwsDeliveryException(
                        "PutEvents failed: the answer of AWS did not list one result per event (FailedEntryCount: "
                                + (failedCount == null ? "absent" : failedCount.toString())
                                + "), so it is unknown which events were accepted; with IMMEDIATE a retry of the job"
                                + " puts all of them again, events AWS accepted may exist twice",
                        null,
                        attempt > 1 ? result(ids, accepted, failed, readable, attempt - 1) : null);
            }
            for (int k = 0; k < pending.size(); k++) {
                int index = pending.get(k);
                PutEventsResultEntry answer = answers.get(k);
                String id = answer.eventId();
                if (id != null && !id.isBlank()) {
                    accepted[index] = true;
                    failed.remove(index);
                    if (id.length() <= MAX_EVENT_ID && Remote.identifier(id) != null) {
                        ids[index] = id;
                    } else {
                        LOG.warn(
                                "EventBridge accepted event {} but returned an event id that is not a plain identifier",
                                index);
                        readable = false;
                    }
                } else {
                    failed.put(index, Remote.code(answer.errorCode()));
                }
            }
            List<Integer> retry = new ArrayList<>();
            for (int index : pending) {
                if (!accepted[index] && RETRYABLE.contains(failed.get(index))) {
                    retry.add(index);
                }
            }
            if (retry.isEmpty() || attempt >= config.getMaxEntryAttempts()) {
                pending = retry;
                break;
            }
            Duration wait = config.getEntryRetryBackoff().multipliedBy(1L << Math.min(attempt - 1, 20));
            if (wait.compareTo(Duration.ofSeconds(30)) > 0) {
                wait = Duration.ofSeconds(30);
            }
            Duration elapsed = Duration.ofNanos(System.nanoTime() - start);
            // the next attempt may take up to api-call-timeout: it starts only when wait and that timeout still fit,
            // so the whole call never lasts longer than max-call-duration
            if (elapsed.plus(wait).plus(config.getApiCallTimeout()).compareTo(config.getMaxCallDuration()) > 0) {
                LOG.warn(
                        "{} entry(ies) failed with a retryable error and are not sent again: the wait and a further"
                                + " attempt (api-call-timeout) would pass max-call-duration",
                        retry.size());
                pending = retry;
                break;
            }
            try {
                sleeper.sleep(wait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AwsDeliveryException(
                        "PutEvents was interrupted while waiting to send failed entries again; " + accepted(accepted)
                                + " of " + total + " entries were accepted",
                        null,
                        result(ids, accepted, failed, readable, attempt));
            }
            pending = retry;
        }
        return result(ids, accepted, failed, readable, attempt);
    }

    private static int accepted(boolean[] accepted) {
        int count = 0;
        for (boolean a : accepted) {
            if (a) {
                count++;
            }
        }
        return count;
    }

    private static PutEventsResult result(
            String[] ids, boolean[] accepted, TreeMap<Integer, String> failed, boolean readable, int attempts) {
        List<EntryFailure> failures = new ArrayList<>();
        for (int i = 0; i < ids.length; i++) {
            if (!accepted[i]) {
                failures.add(new EntryFailure(i, failed.getOrDefault(i, "Unknown")));
            }
        }
        List<String> eventIds = new ArrayList<>();
        for (String id : ids) {
            eventIds.add(readable || id != null ? id : null);
        }
        return new PutEventsResult(eventIds, failures, readable, attempts);
    }

    private PutEventsRequestEntry toRequestEntry(EventEntry entry) {
        PutEventsRequestEntry.Builder builder = PutEventsRequestEntry.builder()
                .source(entry.source())
                .detailType(entry.detailType())
                .detail(entry.detail());
        if (entry.eventBus() != null) {
            builder.eventBusName(entry.eventBus());
        }
        if (!entry.resources().isEmpty()) {
            builder.resources(entry.resources());
        }
        if (entry.time() != null) {
            builder.time(entry.time());
        }
        if (entry.traceHeader() != null) {
            builder.traceHeader(entry.traceHeader());
        }
        return builder.build();
    }

    /**
     * The exception for a result with failed entries: names the indexes and error codes, and says that the accepted
     * entries are put again by a retry of the job.
     */
    public static AwsDeliveryException partialFailure(PutEventsResult result) {
        StringBuilder failures = new StringBuilder();
        for (EntryFailure failure : result.failures()) {
            if (failures.length() > 0) {
                failures.append(", ");
            }
            failures.append("entry ").append(failure.index()).append(": ").append(failure.errorCode());
        }
        int accepted = result.acceptedCount();
        return new AwsDeliveryException(
                "PutEvents: " + result.failures().size() + " of "
                        + result.eventIds().size()
                        + " entries were not accepted after " + result.attempts() + " attempt(s) (" + failures + ")"
                        + (accepted > 0
                                ? "; the other " + accepted + " were accepted, a retry of the job puts them again"
                                : ""),
                null,
                result);
    }

    /**
     * Creates the schedule now. Not transactional.
     *
     * @throws AwsDeliveryException when AWS rejects the schedule (a name that exists already included) or cannot be
     *     reached
     */
    public ScheduleResult scheduleNow(ScheduleSpec spec) {
        Objects.requireNonNull(spec, "spec");
        CreateScheduleRequest.Builder request = CreateScheduleRequest.builder()
                .name(spec.name())
                .scheduleExpression(spec.expression())
                .scheduleExpressionTimezone("UTC")
                .flexibleTimeWindow(w -> w.mode(FlexibleTimeWindowMode.OFF))
                .actionAfterCompletion(
                        spec.afterCompletion() == ScheduleSpec.AfterCompletion.DELETE
                                ? ActionAfterCompletion.DELETE
                                : ActionAfterCompletion.NONE)
                .clientToken(spec.clientToken())
                .target(Target.builder()
                        .arn(spec.targetArn())
                        .roleArn(spec.roleArn())
                        .input(spec.input())
                        .build());
        if (spec.group() != null) {
            request.groupName(spec.group());
        }
        if (spec.scheduleDescription() != null) {
            request.description(spec.scheduleDescription());
        }
        CreateScheduleResponse response;
        try {
            response = scheduler.get().createSchedule(request.build());
        } catch (ConflictException e) {
            throw new AwsDeliveryException(
                    "CreateSchedule failed: a schedule of this name exists already in its group (" + Remote.describe(e)
                            + "); use a name that is unique per intended schedule",
                    Remote.redacted(e));
        } catch (SdkException e) {
            throw new AwsDeliveryException("CreateSchedule failed: " + Remote.describe(e), Remote.redacted(e));
        }
        String arn = response.scheduleArn();
        if (!Arns.isPlain(arn, MAX_ARN)) {
            LOG.warn(
                    "EventBridge Scheduler confirmed the schedule '{}' but its answer holds no plain ARN: the schedule"
                            + " exists, its ARN is unknown",
                    Remote.shown(spec.name()));
            return new ScheduleResult(null);
        }
        return new ScheduleResult(arn);
    }

    /** Sends the queued deliveries (at most the dispatcher's shutdown timeout; the rest is reported). */
    @Override
    public void close() {
        dispatcher.close();
    }
}
