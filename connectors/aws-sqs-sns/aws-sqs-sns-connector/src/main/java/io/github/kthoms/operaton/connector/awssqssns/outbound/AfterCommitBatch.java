/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns.outbound;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.operaton.bpm.engine.impl.cfg.TransactionState;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The after-commit deliveries of one engine transaction. The first {@link #add} of a command registers <em>one</em>
 * {@code COMMITTED} listener (and one {@code ROLLED_BACK} listener that discards the buffer); every later delivery of
 * the same command joins it, in order.
 *
 * <p>Why one listener: the engine fires the {@code COMMITTED} listeners of a transaction one after the other and stops
 * at the first that throws, so a {@code THROW} failure handler in a listener of its own would silently drop every
 * delivery registered after it. Here every {@link Entry} is delivered, in registration order, and only then the first
 * failure is thrown to the committing caller (the others attached as suppressed exceptions).
 */
public final class AfterCommitBatch {

    private static final Logger LOG = LoggerFactory.getLogger(AfterCommitBatch.class);
    private static final Map<CommandContext, List<Entry>> BATCHES = new ConcurrentHashMap<>();

    private AfterCommitBatch() {}

    /**
     * One delivery. {@link #deliver()} hands it to a sender thread (or, for work that must stay ordered with the rest
     * of the command, runs it) and reports a failure to the failure handler, which may throw.
     */
    @FunctionalInterface
    public interface Entry {
        /** Delivers the entry on the committing thread; an exception is thrown after the other entries were handled. */
        void deliver();
    }

    /** Adds a delivery to the {@code COMMITTED} listener of the command, registering the listener on first use. */
    public static void add(CommandContext commandContext, Entry entry) {
        BATCHES.computeIfAbsent(commandContext, AfterCommitBatch::register).add(entry);
    }

    private static List<Entry> register(CommandContext commandContext) {
        List<Entry> entries = new ArrayList<>();
        commandContext.getTransactionContext().addTransactionListener(TransactionState.COMMITTED, context -> {
            BATCHES.remove(commandContext);
            deliverAll(entries);
        });
        commandContext.getTransactionContext().addTransactionListener(TransactionState.ROLLED_BACK, context -> {
            BATCHES.remove(commandContext);
            LOG.debug("Transaction rolled back, discarding {} after-commit delivery(ies)", entries.size());
        });
        return entries;
    }

    private static void deliverAll(List<Entry> entries) {
        RuntimeException first = null;
        for (Entry entry : entries) {
            try {
                entry.deliver();
            } catch (RuntimeException e) {
                if (first == null) {
                    first = e;
                } else if (first != e) {
                    first.addSuppressed(e);
                }
            }
        }
        if (first != null) {
            throw first;
        }
    }
}
