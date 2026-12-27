/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub.outbound;

import com.google.api.core.ApiFuture;
import com.google.api.core.ApiFutureCallback;
import com.google.api.core.ApiFutures;
import com.google.cloud.pubsub.v1.Publisher;
import com.google.common.util.concurrent.MoreExecutors;
import com.google.protobuf.ByteString;
import com.google.pubsub.v1.PubsubMessage;
import com.google.pubsub.v1.TopicName;
import io.github.kthoms.operaton.connector.gcppubsub.GcpConnection;
import io.github.kthoms.operaton.connector.gcppubsub.GcpPubSubException;
import io.github.kthoms.operaton.connector.gcppubsub.internal.Failures;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.operaton.bpm.engine.impl.cfg.TransactionState;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Publishes messages to Pub/Sub, immediately or after the engine transaction committed.
 *
 * <p>Thread-safe: holds only the thread-safe failure handler and the per-key queues; the publishers are those of the
 * {@link GcpConnection}. One sender serves one connection registry: a second sender on the same connection would not
 * share the per-key queues and so would not keep the order of an ordering key across the two.
 *
 * <p><b>Delivery semantics.</b> {@link #sendAfterCommit} registers the publish as a transaction listener on {@code
 * COMMITTED}: nothing is published when the transaction rolls back, and a message is only published for a state that
 * is durable in the engine database. The publish is handed to the client library without waiting (the listener runs
 * while the engine still holds its database connection and job thread); its outcome is reported to the {@link
 * DeliveryFailureHandler} on a client thread, which must therefore not block. For a message without an ordering key
 * the outcome arrives at most {@code publish-timeout} (plus a 2 second margin) later; for a message with an ordering key it arrives after the
 * outcomes of all messages ahead of it on the same key, so at most (messages ahead + 1) x ({@code publish-timeout}
 * + 2 s) later. The commit and the publish are not atomic: if the JVM dies between them, or Pub/Sub is unavailable beyond the
 * publish timeout, the message is lost (reported to the {@link DeliveryFailureHandler}); the client retries transient
 * errors, so a message may also be delivered although the call reported a timeout. Use an outbox table when that is
 * not acceptable.
 *
 * <p><b>Ordering keys.</b> Messages with the same ordering key published through the same connection are handed to
 * Pub/Sub one at a time, in the order their publish calls were made: the next one is published when the previous one
 * has completed (a publish with a key therefore costs one round trip per key at a time). The messages waiting for
 * their turn are held here, at most {@code max-queued-messages-per-key} per key; a message that finds the queue full
 * fails at once. When a publish with an ordering key fails, the client library pauses that key; this class resumes it
 * right away, so the next message with that key is published normally; its batch is sent at once rather than after the
 * client's batching delay, because the client may still count the key as in flight right after reporting the failure
 * and would then never send a batch left for later. The failed message is not retried by this class and is reported
 * with its own failure. That is a gap, not a guarantee: a failed {@link #sendNow} fails the engine job,
 * and the engine's retry publishes the message again after the messages that went out behind it, so after a failure
 * the order of that key may be broken and a message may arrive twice. The client's own queueing of messages behind a
 * failed one is not used; a cancellation that still reaches this class (the client pausing the key just after the
 * previous message completed) is resent, at most {@link #MAX_RESENDS} times.
 *
 * <p><b>The failure handler delays its key.</b> The outcome of a message is reported (the handler runs) before the next
 * message of the same key is handed to the client, on the thread that completed the publish. A slow handler therefore
 * delays every later message of that key; a handler that waits for another publish of the same key from that thread
 * waits for its own timeout. Hand slow work (an outbox write) to another thread. Draining a closed connection reports
 * the waiting messages without stack traces and logs one summary line with one.
 *
 * <p>The resend of a cancellation that still reaches this class is covered by {@code OrderedPublishFailureTest} and
 * {@code OrderedPublishResumeRaceTest}: right after a failure the client usually still cancels the next message of the
 * key (see {@link #publishAtOnce}), before sending it, so the resend is the normal path after a failed keyed publish.
 *
 * <p><b>A publish that never completes.</b> The client library bounds a publish by {@code publish-timeout}, but a
 * future that stays incomplete beyond that (a library defect) would keep its ordering key busy for ever. Every publish
 * handed to the client is therefore watched: if it has not completed {@value #IN_FLIGHT_GRACE_SECONDS} seconds after
 * {@code publish-timeout}, its message fails with "no answer from Pub/Sub", the messages waiting behind it on the key
 * fail with an explicit "not sent" error (they are never published out of order behind the message the library still
 * holds), the stuck {@code Publisher} is taken out of use and shut down on its own thread (that thread may stay blocked
 * as long as the library holds the message; it is a daemon thread and ends when the JVM does), and the key is released:
 * the next message of the key is published on a new publisher. The stuck message may still be delivered later. The
 * failures are reported on the thread of the watchdog (one daemon thread, started on demand), so a {@link
 * DeliveryFailureHandler} must not block, as stated above. A message without an ordering key is only failed (nothing
 * else waits behind it).
 *
 * <p>When the connection is closed, a keyed publish that fails cannot resume its key (the client refuses once it shut
 * down): every message still waiting for that key then fails with "connection closed before the message was sent".
 */
public final class MessageSender {

    private static final Logger LOG = LoggerFactory.getLogger(MessageSender.class);

    /** Seconds a publish may take beyond {@code publish-timeout} before it counts as never completing. */
    static final int IN_FLIGHT_GRACE_SECONDS = 2;

    /** Starts the publish of one message; the real one is {@link Publisher#publish}. A seam for tests only. */
    @FunctionalInterface
    interface PublishCall {
        ApiFuture<String> publish(Publisher publisher, PubsubMessage message);
    }

    private final DeliveryFailureHandler failureHandler;
    private final PublishCall publishCall;
    private final Duration inFlightGrace;
    private final ScheduledThreadPoolExecutor watchdog = newWatchdog();

    private static ScheduledThreadPoolExecutor newWatchdog() {
        ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1, runnable -> {
            Thread thread = new Thread(runnable, "operaton-pubsub-publish-watchdog");
            thread.setDaemon(true);
            return thread;
        });
        // started on demand, gone when idle: a sender has no lifecycle of its own
        executor.setKeepAliveTime(30, TimeUnit.SECONDS);
        executor.allowCoreThreadTimeOut(true);
        executor.setRemoveOnCancelPolicy(true);
        return executor;
    }

    /** An ordering key of a publisher. */
    private record KeyOnPublisher(Publisher publisher, String orderingKey) {}

    /**
     * How often a message that the client cancelled before sending it is published again. Each cancellation comes from
     * the client's bookkeeping of one earlier failure of the key; that bookkeeping can reach a resend once more when the
     * resend lands while the client still holds the failed task (it marks the key as failed before it takes the key's
     * lock), so a single resend is not enough. The bound keeps a defect in the client from looping.
     */
    static final int MAX_RESENDS = 2;

    /** A message of a key waiting for its turn or in flight; {@code resends} counts its resends after a cancellation. */
    private record Pending(OutboundMessage message, CompletableFuture<String> result, int resends) {}

    /**
     * The messages of one ordering key on one publisher: at most one is handed to the client library at a time, the
     * rest wait here in publish order. Guarded by its own monitor.
     */
    private static final class KeyQueue {
        final ArrayDeque<Pending> waiting = new ArrayDeque<>();
        final String description;
        final int maxWaiting;
        final TopicName topic;
        boolean busy;
        boolean retired;
        Throwable lastFailure;

        KeyQueue(String description, int maxWaiting, TopicName topic) {
            this.description = description;
            this.maxWaiting = maxWaiting;
            this.topic = topic;
        }
    }

    private final ConcurrentMap<KeyOnPublisher, KeyQueue> queues = new ConcurrentHashMap<>();

    /** A failure whose text is the reason (written by this class, never carrying the payload). */
    private static final class Described extends RuntimeException {
        private static final long serialVersionUID = 1L;

        /** Without a stack trace: one of many identical failures that are reported together. */
        final boolean quiet;

        Described(String reason) {
            super(reason);
            this.quiet = false;
        }

        Described(String reason, Throwable cause) {
            super(reason, cause);
            this.quiet = false;
        }

        private Described(String reason, boolean quiet) {
            super(reason, null, true, !quiet);
            this.quiet = quiet;
        }

        static Described quiet(String reason) {
            return new Described(reason, true);
        }
    }

    /** A message handed to {@link #submit}: its outcome and a way to withdraw it while it still waits. */
    private record Submission(CompletableFuture<String> result, Runnable withdraw) {}

    public MessageSender(DeliveryFailureHandler failureHandler) {
        this(failureHandler, MessageSender::publishAtOnce, Duration.ofSeconds(IN_FLIGHT_GRACE_SECONDS));
    }

    /**
     * Hands the message to the client and, for a message with an ordering key, sends its batch right away instead of
     * leaving it to the client's batching alarm.
     *
     * <p>Why (google-cloud-pubsub 1.161.0, {@code SequentialExecutorService.CallbackExecutor}): the client reports the
     * failure of a keyed publish to its caller before it has finished its own bookkeeping of that failure (it pauses
     * the key and forgets the key's in-flight task only afterwards, on the thread that completed the call). The next
     * message of the key, which this class publishes from that report, can therefore be batched while the key still
     * counts as in flight; the batching alarm skips such a key and nothing ever sends the batch again, so the message
     * would never complete. Sending the batch at once hands it to the client's per-key queue instead, where the late
     * bookkeeping cancels it (it is then resent, see {@link #failed}) or it is sent normally. A keyed message
     * travels alone anyway (one per key at a time), so its batching delay buys nothing.
     */
    static ApiFuture<String> publishAtOnce(Publisher publisher, PubsubMessage message) {
        ApiFuture<String> future = publisher.publish(message);
        if (!message.getOrderingKey().isEmpty()) {
            try {
                publisher.publishAllOutstanding();
            } catch (RuntimeException e) {
                // the client accepted the message, so its future reports what becomes of it (a publisher that is
                // shutting down flushes or fails it); losing the future here would report it failed while it may
                // still be delivered, and would publish the next message of the key ahead of it
                LOG.error(
                        "Sending the batch of a message with ordering key '{}' to '{}' at once failed; its outcome is"
                                + " reported when the client completes it",
                        message.getOrderingKey(),
                        publisher.getTopicNameString(),
                        e);
            }
        }
        return future;
    }

    MessageSender(DeliveryFailureHandler failureHandler, PublishCall publishCall, Duration inFlightGrace) {
        this.failureHandler = Objects.requireNonNull(failureHandler, "failureHandler");
        this.publishCall = Objects.requireNonNull(publishCall, "publishCall");
        this.inFlightGrace = Objects.requireNonNull(inFlightGrace, "inFlightGrace");
    }

    /**
     * Registers the publish to run after the current engine transaction committed. Must be called from within an
     * engine command (a delegate, listener, connector).
     *
     * @throws IllegalStateException when there is no current engine command
     */
    public void sendAfterCommit(GcpConnection connection, OutboundMessage message) {
        Objects.requireNonNull(connection, "connection");
        Objects.requireNonNull(message, "message");
        // Operaton 2.2 throws when there is no command, older versions return null
        CommandContext commandContext;
        try {
            commandContext = Context.getCommandContext();
        } catch (IllegalStateException e) {
            throw noCommand(message, e);
        }
        if (commandContext == null) {
            throw noCommand(message, null);
        }
        // fail the process step, not the commit, for a connection or topic name that cannot work
        connection.publisher(connection.topic(message.topic()));
        commandContext.getTransactionContext().addTransactionListener(TransactionState.COMMITTED, ctx -> {
            // Runs before the command context closes its sessions, i.e. while the database connection and the job
            // thread are still held: never block here. The publish is handed to the client's own threads and its
            // outcome is reported to the failure handler when it arrives.
            // report() logs whatever the handler throws and never lets the outcome vanish
            sendAsync(connection, message).whenComplete((result, failure) -> {
                if (failure != null) {
                    report(connection, message, failure);
                }
            });
        });
    }

    /**
     * Publishes the message without waiting. The returned future completes with the result, or exceptionally with a
     * {@link GcpDeliveryException} (never with the payload in its message).
     */
    public CompletableFuture<PublishResult> sendAsync(GcpConnection connection, OutboundMessage message) {
        Objects.requireNonNull(connection, "connection");
        Objects.requireNonNull(message, "message");
        CompletableFuture<PublishResult> outcome = new CompletableFuture<>();
        Publisher publisher;
        try {
            publisher = connection.publisher(connection.topic(message.topic()));
        } catch (RuntimeException e) {
            outcome.completeExceptionally(failure(connection, message, e, reasonOf(e)));
            return outcome;
        }
        submit(connection, publisher, message).result().whenComplete((messageId, t) -> {
            try {
                if (t == null) {
                    LOG.debug("Published message {} to '{}'", messageId, message.topic());
                    outcome.complete(new PublishResult(messageId));
                } else {
                    outcome.completeExceptionally(failure(connection, message, t, describe(t)));
                }
            } catch (Throwable e) {
                // never leave the caller's future incomplete
                outcome.completeExceptionally(e);
                LOG.error(
                        "Reporting the outcome of a message to topic '{}' (Google Cloud connection '{}') failed"
                                + " unexpectedly",
                        message.topic(),
                        connection.name(),
                        e);
            }
        });
        return outcome;
    }

    /** Reports a failure to the handler; a handler that throws is logged and does not stop the sender. */
    private void report(GcpConnection connection, OutboundMessage message, Throwable failure) {
        GcpDeliveryException delivery = failure instanceof GcpDeliveryException d
                ? d
                : failure(connection, message, failure, describe(failure));
        try {
            failureHandler.onFailure(message, delivery);
        } catch (Throwable e) {
            // also an Error (a NoClassDefFoundError from the handler's classloader) or a sneakily thrown checked
            // exception: the failure must not vanish, and the sender must go on with the next message of the key
            LOG.error(
                    "The delivery failure handler threw an exception for a message to topic '{}' (Google Cloud"
                            + " connection '{}'); the delivery failure itself was: {}",
                    message.topic(),
                    connection.name(),
                    delivery.getMessage(),
                    e);
            if (e instanceof VirtualMachineError vme) {
                throw vme;
            }
        }
    }

    private static IllegalStateException noCommand(OutboundMessage message, Throwable cause) {
        return new IllegalStateException(
                "Cannot publish to topic '%s' after commit: no engine command is active".formatted(message.topic()),
                cause);
    }

    /**
     * Hands the message to the publisher. Messages with an ordering key are handed over one at a time per key and
     * publisher: the client library cancels (with a bare {@code CancellationException}) every message queued behind a
     * failed message of a key, and it never completes its shutdown wait for the batches it cancelled that way. With
     * one message in flight per key nothing is queued inside the library, so every message reports its own outcome, in
     * publish order.
     */
    private Submission submit(GcpConnection connection, Publisher publisher, OutboundMessage message) {
        CompletableFuture<String> result = new CompletableFuture<>();
        if (message.orderingKey() == null) {
            run(connection, publisher, null, null, new Pending(message, result, 0));
            return new Submission(result, () -> {});
        }
        KeyOnPublisher key = new KeyOnPublisher(publisher, message.orderingKey());
        while (true) {
            KeyQueue queue = queues.computeIfAbsent(
                    key,
                    k -> new KeyQueue(
                            "topic '" + message.topic() + "' (Google Cloud connection '" + connection.name() + "')",
                            connection.config().getMaxQueuedMessagesPerKey(),
                            connection.topic(message.topic())));
            boolean start;
            synchronized (queue) {
                if (queue.retired) {
                    continue;
                }
                if (queue.busy) {
                    if (queue.waiting.size() >= queue.maxWaiting) {
                        result.completeExceptionally(new Described("the queue of its ordering key is full ("
                                + queue.maxWaiting + " messages waiting, see max-queued-messages-per-key)"));
                        return new Submission(result, () -> {});
                    }
                    queue.waiting.add(new Pending(message, result, 0));
                    start = false;
                } else {
                    queue.busy = true;
                    start = true;
                }
            }
            if (start) {
                run(connection, publisher, key, queue, new Pending(message, result, 0));
            }
            return new Submission(result, () -> {
                synchronized (queue) {
                    queue.waiting.removeIf(pending -> pending.result() == result);
                }
            });
        }
    }

    /** What the callback of one publish hands back to the loop in {@link #run}. */
    private static final class Step {
        boolean inline = true;
        boolean completedInline;
        Pending next;
    }

    /**
     * Publishes {@code current} and, as each publish completes, the messages waiting behind it. A loop, not a
     * recursion: a completion that arrives inside this call (a synchronous failure, an already completed future) is
     * handed back through {@link Step} instead of calling {@code run} again, so the stack stays flat however many
     * messages wait.
     */
    private void run(GcpConnection connection, Publisher publisher, KeyOnPublisher key, KeyQueue queue, Pending first) {
        Pending current = first;
        while (current != null) {
            Pending pending = current;
            ApiFuture<String> future;
            try {
                future = publishCall.publish(publisher, toPubsub(pending.message()));
            } catch (RuntimeException e) {
                // for example "Cannot publish on a shut-down publisher": nothing behind it can be sent either
                // Assumption (google-cloud-pubsub 1.161.0): the only IllegalStateException of publish() is "Cannot
                // publish on a shut-down publisher"; ordering is always enabled on our publishers
                boolean closed = e instanceof IllegalStateException;
                String why = connection.isClosed()
                        ? "connection closed before the message was sent"
                        : "the publisher was shut down before the message was sent (for example replaced after a"
                                + " publish that never completed); send it again";
                current = complete(key, queue, pending, null, closed ? new Described(why, e) : e, closed);
                continue;
            }
            Step step = new Step();
            // exactly one of the outcome and the watchdog settles this publish
            AtomicBoolean settled = new AtomicBoolean();
            long watchMillis =
                    connection.config().getPublishTimeout().plus(inFlightGrace).toMillis();
            ScheduledFuture<?> timer = watchdog.schedule(
                    () -> stalled(connection, publisher, key, queue, pending, settled, watchMillis),
                    watchMillis,
                    TimeUnit.MILLISECONDS);
            ApiFutures.addCallback(
                    future,
                    new ApiFutureCallback<String>() {
                        @Override
                        public void onFailure(Throwable t) {
                            if (!late(settled, timer, pending, t)) {
                                return;
                            }
                            Pending next = failed(publisher, key, queue, pending, t);
                            handBack(step, next, connection, publisher, key, queue);
                        }

                        @Override
                        public void onSuccess(String messageId) {
                            if (!late(settled, timer, pending, null)) {
                                return;
                            }
                            if (key != null) {
                                synchronized (queue) {
                                    queue.lastFailure = null;
                                }
                            }
                            handBack(
                                    step,
                                    complete(key, queue, pending, messageId, null, false),
                                    connection,
                                    publisher,
                                    key,
                                    queue);
                        }
                    },
                    MoreExecutors.directExecutor());
            synchronized (step) {
                if (!step.completedInline) {
                    step.inline = false;
                    return;
                }
                current = step.next;
            }
        }
    }

    /**
     * Claims the outcome of a publish for its callback. Returns {@code false} when the watchdog gave up on the publish
     * first: the message was reported as failed then, so a late outcome is only logged.
     */
    private static boolean late(AtomicBoolean settled, ScheduledFuture<?> timer, Pending pending, Throwable failure) {
        if (settled.compareAndSet(false, true)) {
            timer.cancel(false);
            return true;
        }
        if (failure == null) {
            LOG.warn(
                    "A publish to topic '{}' that was reported as failed (no answer in time) completed afterwards: the"
                            + " message was delivered although its failure was reported",
                    pending.message().topic());
        } else {
            LOG.debug(
                    "A publish to topic '{}' that was reported as failed (no answer in time) ended afterwards: {}",
                    pending.message().topic(),
                    Failures.reason(failure));
        }
        return false;
    }

    /**
     * The publish of {@code pending} got no answer in time. Releases its ordering key on a new publisher and fails the
     * message and the ones waiting behind it, loudly; see the class documentation.
     */
    private void stalled(
            GcpConnection connection,
            Publisher publisher,
            KeyOnPublisher key,
            KeyQueue queue,
            Pending pending,
            AtomicBoolean settled,
            long waitedMillis) {
        if (!settled.compareAndSet(false, true)) {
            return;
        }
        List<Pending> waiting = List.of();
        try {
            String reason = "no answer from Pub/Sub within " + waitedMillis + " ms: the publish never completed";
            if (key == null) {
                LOG.error(
                        "A publish to topic '{}' (Google Cloud connection '{}') got {}",
                        pending.message().topic(),
                        connection.name(),
                        reason);
                pending.result().completeExceptionally(new Described(reason));
                return;
            }
            synchronized (queue) {
                waiting = new ArrayList<>(queue.waiting);
                queue.waiting.clear();
                queue.busy = false;
                queue.retired = true;
                queues.remove(key, queue);
            }
            // before anything is reported: a caller that sends again from its failure handler must get a new publisher
            boolean replaced = connection.discardPublisher(queue.topic, publisher);
            String released = replaced
                    ? "the key was released on a new publisher"
                    : "the key was released (the connection is closed or the publisher was replaced already)";
            LOG.error(
                    "A publish with an ordering key to {} got {}; {} message(s) waiting behind it on the key were NOT"
                            + " sent; {}",
                    queue.description,
                    reason,
                    waiting.size(),
                    replaced ? "the stuck publisher was shut down, " + released : released);
            pending.result()
                    .completeExceptionally(
                            new Described(reason + "; " + released + ", the message may still be delivered"));
            failWaiting(waiting, waitedMillis, released);
        } catch (Throwable e) {
            // the watchdog thread must survive, and the messages must not stay without an outcome
            pending.result().completeExceptionally(e);
            failWaiting(waiting, waitedMillis, "the key was released");
            LOG.error("Handling a publish that never completed failed unexpectedly", e);
            if (e instanceof VirtualMachineError vme) {
                throw vme;
            }
        }
    }

    private static void failWaiting(List<Pending> waiting, long waitedMillis, String released) {
        for (Pending lost : waiting) {
            lost.result()
                    .completeExceptionally(new Described(
                            "not sent: an earlier message of the ordering key got no answer from Pub/Sub within "
                                    + waitedMillis + " ms, " + released));
        }
    }

    private void handBack(
            Step step,
            Pending next,
            GcpConnection connection,
            Publisher publisher,
            KeyOnPublisher key,
            KeyQueue queue) {
        synchronized (step) {
            if (step.inline) {
                step.completedInline = true;
                step.next = next;
                return;
            }
        }
        if (next != null) {
            run(connection, publisher, key, queue, next);
        }
    }

    /** The publish of {@code pending} failed: returns what is to be published next, if anything. */
    private Pending failed(Publisher publisher, KeyOnPublisher key, KeyQueue queue, Pending pending, Throwable t) {
        if (key == null) {
            return complete(null, null, pending, null, t, false);
        }
        boolean closed = false;
        try {
            // the failure paused the key; lift it so that the next message can be published
            publisher.resumePublish(key.orderingKey());
        } catch (RuntimeException e) {
            // the client refuses once it was shut down: the connection is closing, nothing can follow
            closed = true;
        }
        Throwable reported = t;
        if (t instanceof CancellationException) {
            if (pending.resends() < MAX_RESENDS && !closed) {
                // never sent: the client cancelled it while finishing the failure of the previous message of the key
                // (it pauses the key and cancels what is queued on it only after reporting that failure); the key is
                // resumed now, so send it again (at most MAX_RESENDS times)
                return new Pending(pending.message(), pending.result(), pending.resends() + 1);
            }
            Throwable known;
            synchronized (queue) {
                known = queue.lastFailure;
            }
            reported = new Described(
                    known != null
                            ? "not sent: an earlier message of the ordering key failed with " + Failures.reason(known)
                            : "cancelled behind an earlier failed message of the ordering key (that failure was not"
                                    + " seen)");
        } else {
            synchronized (queue) {
                queue.lastFailure = t;
            }
        }
        return complete(key, queue, pending, null, reported, closed);
    }

    /**
     * Completes the result of {@code pending} and returns the message to publish next. When the publisher is closed,
     * every waiting message of the key is failed instead.
     */
    private Pending complete(
            KeyOnPublisher key,
            KeyQueue queue,
            Pending pending,
            String messageId,
            Throwable failure,
            boolean publisherClosed) {
        if (failure == null) {
            pending.result().complete(messageId);
        } else {
            pending.result().completeExceptionally(failure);
        }
        if (key == null) {
            return null;
        }
        List<Pending> drained = List.of();
        Pending next = null;
        synchronized (queue) {
            if (publisherClosed) {
                drained = new ArrayList<>(queue.waiting);
                queue.waiting.clear();
            } else {
                next = queue.waiting.poll();
            }
            if (next == null) {
                queue.busy = false;
                queue.retired = true;
                queues.remove(key, queue);
            }
        }
        if (!drained.isEmpty()) {
            LOG.error(
                    "{} messages waiting for the ordering key on {} were NOT sent: the connection was closed before"
                            + " they could be published",
                    drained.size(),
                    queue.description,
                    // the one stack trace of this event: the failures below carry none
                    new Described("connection closed before the message was sent"));
            for (Pending lost : drained) {
                lost.result().completeExceptionally(Described.quiet("connection closed before the message was sent"));
            }
        }
        return next;
    }

    private static PubsubMessage toPubsub(OutboundMessage message) {
        PubsubMessage.Builder pubsub = PubsubMessage.newBuilder()
                .setData(ByteString.copyFromUtf8(message.body()))
                .putAllAttributes(message.attributes());
        if (message.orderingKey() != null) {
            pubsub.setOrderingKey(message.orderingKey());
        }
        return pubsub.build();
    }

    /**
     * Publishes the message now and waits for the server, at most the publish timeout plus a margin (this includes the
     * time a message with an ordering key waits behind earlier messages of the key). Not transactional: a rollback of
     * the current engine transaction does not recall it. A message that times out while it still waits behind others
     * is withdrawn and never published; once handed to the client it may still be delivered although the call
     * reported a timeout.
     *
     * @throws GcpDeliveryException when Pub/Sub rejects the message, cannot be reached within the publish timeout, the
     *     queue of its ordering key is full, or the thread is interrupted
     */
    public PublishResult sendNow(GcpConnection connection, OutboundMessage message) {
        Objects.requireNonNull(connection, "connection");
        return sendNow(
                connection, message, connection.config().getPublishTimeout().plusSeconds(5));
    }

    /** As {@link #sendNow(GcpConnection, OutboundMessage)} with an explicit upper bound for the whole wait. */
    public PublishResult sendNow(GcpConnection connection, OutboundMessage message, Duration maxWait) {
        Objects.requireNonNull(connection, "connection");
        Objects.requireNonNull(message, "message");
        Objects.requireNonNull(maxWait, "maxWait");
        TopicName topic = connection.topic(message.topic());
        Publisher publisher;
        try {
            publisher = connection.publisher(topic);
        } catch (RuntimeException e) {
            throw failure(connection, message, e, reasonOf(e));
        }
        Submission submission = submit(connection, publisher, message);
        try {
            String messageId = submission.result().get(maxWait.toMillis(), TimeUnit.MILLISECONDS);
            LOG.debug("Published message {} to '{}'", messageId, message.topic());
            return new PublishResult(messageId);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            throw failure(connection, message, cause, describe(cause));
        } catch (TimeoutException e) {
            submission.withdraw().run();
            throw failure(connection, message, e, "no answer within " + maxWait.toMillis() + " ms");
        } catch (InterruptedException e) {
            submission.withdraw().run();
            Thread.currentThread().interrupt();
            throw failure(connection, message, e, "interrupted");
        }
    }

    /** GcpPubSubException messages are written by this connector and never carry the payload. */
    private static String reasonOf(RuntimeException e) {
        return e instanceof GcpPubSubException ? String.valueOf(e.getMessage()) : Failures.reason(e);
    }

    private static String describe(Throwable failure) {
        return failure instanceof Described ? failure.getMessage() : Failures.reason(failure);
    }

    private static GcpDeliveryException failure(
            GcpConnection connection, OutboundMessage message, Throwable cause, String reason) {
        GcpDeliveryException exception = new GcpDeliveryException(
                "Publishing a message to topic '%s' via Google Cloud connection '%s' failed: %s"
                        .formatted(message.topic(), connection.name(), reason),
                cause);
        if (cause instanceof Described described && described.quiet) {
            exception.setStackTrace(new StackTraceElement[0]);
        }
        return exception;
    }
}
