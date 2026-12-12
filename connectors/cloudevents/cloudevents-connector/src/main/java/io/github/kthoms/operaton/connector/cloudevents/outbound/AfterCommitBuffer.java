/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.outbound;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicReference;
import org.operaton.bpm.engine.impl.cfg.TransactionState;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.operaton.bpm.engine.impl.interceptor.CommandContextListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The after-commit events of one engine command, in the order the process sent them. The engine stops firing the
 * listeners of a transaction at the first one that throws, so one listener per event would leave the events after a
 * rejected one (with {@code THROW}) neither queued nor reported. One {@code COMMITTED} listener per command queues
 * every event, reports every rejection to the failure handler, and only then throws the first failure (the others
 * suppressed).
 *
 * <p>Life cycle. The buffer is keyed weakly by its command context and removed when it is delivered, when the command
 * fails or when the transaction rolls back. The engine fires the close of the command context before the commit, so
 * the close does not remove it; a buffer whose listeners the engine never reaches goes with its command context. Events of a command
 * that rolls back are dropped: that is what a rollback means for them. If the transaction was already committing
 * (a {@code COMMITTING} listener ran) and then fails before our {@code COMMITTED} listener ran, for example because
 * another {@code COMMITTED} listener threw first, the commit stays but the events would be lost silently: that is
 * logged at ERROR naming each event and every one is reported to the failure handler. Once the events were handed over
 * (or the attempt was made), a later rollback event reports nothing, so nothing is discarded or counted twice.
 */
final class AfterCommitBuffer {

    private static final Logger LOG = LoggerFactory.getLogger(AfterCommitBuffer.class);

    private static final Map<CommandContext, AfterCommitBuffer> BUFFERS =
            Collections.synchronizedMap(new WeakHashMap<>());

    private enum State {
        OPEN,
        COMMITTING,
        SETTLED
    }

    private record Entry(
            AfterCommitDispatcher dispatcher,
            String targetName,
            String description,
            DeliveryFailureHandler failureHandler,
            AfterCommitDispatcher.Task task) {}

    private final List<Entry> entries = new ArrayList<>();
    private final AtomicReference<State> state = new AtomicReference<>(State.OPEN);

    private AfterCommitBuffer() {}

    /** The number of commands with buffered, not yet handed over events, for tests. */
    static int pending() {
        synchronized (BUFFERS) {
            return BUFFERS.size();
        }
    }

    /** Adds an event to the command's buffer; the first event of a command registers the listeners. */
    static void add(
            CommandContext commandContext,
            AfterCommitDispatcher dispatcher,
            String targetName,
            String description,
            DeliveryFailureHandler failureHandler,
            AfterCommitDispatcher.Task task) {
        AfterCommitBuffer buffer;
        boolean first = false;
        synchronized (BUFFERS) {
            buffer = BUFFERS.get(commandContext);
            if (buffer == null) {
                buffer = new AfterCommitBuffer();
                BUFFERS.put(commandContext, buffer);
                first = true;
            }
        }
        // a command context belongs to one thread
        buffer.entries.add(new Entry(dispatcher, targetName, description, failureHandler, task));
        if (first) {
            buffer.register(commandContext);
        }
    }

    private void register(CommandContext commandContext) {
        commandContext.registerCommandContextListener(new CommandContextListener() {
            @Override
            public void onCommandContextClose(CommandContext context) {
                // fires BEFORE the commit: the buffer must stay until the COMMITTED listener has delivered it
            }

            @Override
            public void onCommandFailed(CommandContext context, Throwable t) {
                BUFFERS.remove(context);
                abandonIfCommitting();
            }
        });
        var transaction = commandContext.getTransactionContext();
        transaction.addTransactionListener(
                TransactionState.COMMITTING, ctx -> state.compareAndSet(State.OPEN, State.COMMITTING));
        transaction.addTransactionListener(TransactionState.COMMITTED, ctx -> deliverAll(commandContext));
        transaction.addTransactionListener(TransactionState.ROLLED_BACK, ctx -> {
            BUFFERS.remove(commandContext);
            abandonIfCommitting();
        });
    }

    private void deliverAll(CommandContext commandContext) {
        BUFFERS.remove(commandContext);
        // settled first: a failure of this listener, and the rollback that follows it, must not report again
        if (state.getAndSet(State.SETTLED) == State.SETTLED) {
            return;
        }
        Throwable first = null;
        for (Entry entry : entries) {
            try {
                entry.dispatcher().submit(entry.task());
            } catch (RejectedExecutionException e) {
                try {
                    entry.failureHandler().onRejected(entry.description(), rejection(entry, e));
                } catch (RuntimeException | Error failure) {
                    first = keep(first, failure);
                }
            } catch (RuntimeException | Error failure) {
                // not a rejection: still no reason to skip the events after it
                first = keep(first, failure);
            }
        }
        entries.clear();
        if (first instanceof RuntimeException runtime) {
            throw runtime;
        }
        if (first instanceof Error error) {
            throw error;
        }
    }

    /**
     * The commit started and then failed before our listener ran: the transaction may be committed, the events are
     * lost. Say so loudly and tell the failure handler about each.
     */
    private void abandonIfCommitting() {
        if (!state.compareAndSet(State.COMMITTING, State.SETTLED)) {
            return;
        }
        for (Entry entry : entries) {
            LOG.error(
                    "{} was NOT sent: the transaction was committing when another after-commit listener or the"
                            + " commit itself failed, so the event was never queued although the commit may stand",
                    entry.description());
            try {
                entry.failureHandler()
                        .onRejected(
                                entry.description(),
                                new CloudEventDeliveryException(
                                        "%s was not queued for sending: the commit failed after it started"
                                                .formatted(entry.description()),
                                        entry.targetName(),
                                        0,
                                        0,
                                        null));
            } catch (RuntimeException e) {
                // the engine is already handling a failure: do not mask it, but do not lose this one either
                LOG.error("The CloudEvents failure handler failed for {}", entry.description(), e);
            }
        }
        entries.clear();
    }

    private static CloudEventDeliveryException rejection(Entry entry, RejectedExecutionException cause) {
        return new CloudEventDeliveryException(
                "%s was not queued for sending: the after-commit queue is full or closed"
                        .formatted(entry.description()),
                entry.targetName(),
                0,
                0,
                cause);
    }

    private static Throwable keep(Throwable first, Throwable next) {
        if (first == null) {
            return next;
        }
        first.addSuppressed(next);
        return first;
    }
}
