/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge.outbound;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Consumer;
import org.operaton.bpm.engine.impl.cfg.TransactionState;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.operaton.bpm.engine.impl.interceptor.CommandContextListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The after-commit deliveries of one engine transaction. The first {@link #add} of a command registers <em>one</em>
 * {@code COMMITTED} listener; every later delivery of the same command joins it, in order.
 *
 * <p>Why one listener: the engine fires the {@code COMMITTED} listeners of a transaction one after the other and stops
 * at the first that throws, so a {@code THROW} failure handler in a listener of its own would silently drop every
 * delivery registered after it. Here every {@link Entry} is delivered, in registration order, and only then the first
 * failure is thrown to the committing caller (the others attached as suppressed exceptions).
 *
 * <p>Deliveries that are never made are never silent. The buffer is released when the {@code COMMITTED} listener ran,
 * when the transaction is rolled back or the command fails; a transaction that began to commit ({@code COMMITTING})
 * but whose {@code COMMITTED} listener of ours did not run (another listener threw first, or the transaction was
 * rolled back after it began to commit) is logged at ERROR with the description of every undelivered entry, and each
 * entry is reported to its failure handler. The map holds its contexts weakly, so a context that no listener released
 * is not pinned. (The engine fires {@code onCommandContextClose} before the commit; it releases nothing undelivered.) A delivery added after the {@code COMMITTED} listener ran (a nested command from
 * another listener) is made at once.
 */
public final class AfterCommitBatch {

    private static final Logger LOG = LoggerFactory.getLogger(AfterCommitBatch.class);

    // Weak keys: a context that was never released by the listeners must not be pinned by this map. The values do not
    // refer to their context.
    private static final Map<CommandContext, Batch> BATCHES = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Set<CommandContext> COMMITTED_CONTEXTS =
            Collections.newSetFromMap(Collections.synchronizedMap(new WeakHashMap<>()));

    private AfterCommitBatch() {}

    /**
     * One delivery.
     *
     * @param description what is delivered, for the log; never the payload
     * @param deliver hands it to a sender thread (or, for work that must stay ordered with the rest of the command,
     *     runs it) and reports a failure to the failure handler, which may throw
     * @param undelivered reports that it was never delivered, to the failure handler; its exception is logged
     */
    public record Entry(String description, Runnable deliver, Consumer<RuntimeException> undelivered) {}

    /** Adds a delivery to the {@code COMMITTED} listener of the command, registering the listener on first use. */
    public static void add(
            CommandContext commandContext,
            String description,
            Runnable deliver,
            Consumer<RuntimeException> undelivered) {
        Entry entry = new Entry(description, deliver, undelivered);
        if (COMMITTED_CONTEXTS.contains(commandContext)) {
            // registered from another COMMITTED listener (or a command that reuses the finished context): the commit
            // is behind us and no listener of ours will run again
            LOG.warn(
                    "{} was registered after the transaction committed (from a transaction listener): it is delivered"
                            + " at once, not ordered against the earlier deliveries of this command",
                    description);
            deliver.run();
            return;
        }
        BATCHES.computeIfAbsent(commandContext, AfterCommitBatch::register)
                .entries
                .add(entry);
    }

    /** The number of commands with deliveries that are still waiting for their transaction; for tests. */
    static int pending() {
        return BATCHES.size();
    }

    private static Batch register(CommandContext commandContext) {
        Batch batch = new Batch();
        commandContext.getTransactionContext().addTransactionListener(TransactionState.COMMITTING, context -> {
            batch.committing = true;
        });
        commandContext.getTransactionContext().addTransactionListener(TransactionState.COMMITTED, context -> {
            BATCHES.remove(commandContext);
            COMMITTED_CONTEXTS.add(commandContext);
            batch.delivered = true;
            deliverAll(batch.entries);
        });
        commandContext.getTransactionContext().addTransactionListener(TransactionState.ROLLED_BACK, context -> {
            BATCHES.remove(commandContext);
            batch.settle("the transaction was rolled back after it began to commit");
        });
        // The listeners above do not always run (Spring skips the later afterCommit callbacks once one threw, and
        // reports the transaction as committed to the rest). This listener is the last word, but note the order of the
        // engine: onCommandContextClose fires BEFORE the commit, so it must not release or settle anything that has
        // not been delivered yet; onCommandFailed fires after a failed commit or a failed COMMITTED listener.
        commandContext.registerCommandContextListener(new CommandContextListener() {
            @Override
            public void onCommandContextClose(CommandContext context) {
                if (batch.delivered || batch.settled) {
                    BATCHES.remove(commandContext);
                }
            }

            @Override
            public void onCommandFailed(CommandContext context, Throwable t) {
                BATCHES.remove(commandContext);
                batch.settle("the command failed after the transaction began to commit ("
                        + t.getClass().getName() + ")");
            }
        });
        return batch;
    }

    /** Delivers every entry, whatever the earlier ones threw; then throws the first failure (an Error that is a VirtualMachineError wins). */
    static void deliverAll(List<Entry> entries) {
        Throwable first = null;
        VirtualMachineError fatal = null;
        for (Entry entry : entries) {
            try {
                entry.deliver().run();
            } catch (RuntimeException | Error e) {
                // every delivery is made, whatever the earlier ones threw
                if (e instanceof VirtualMachineError vme && fatal == null) {
                    fatal = vme;
                }
                if (first == null) {
                    first = e;
                } else if (first != e) {
                    first.addSuppressed(e);
                }
            }
        }
        if (fatal != null) {
            if (first != fatal) {
                fatal.addSuppressed(first);
            }
            throw fatal;
        }
        if (first instanceof RuntimeException runtime) {
            throw runtime;
        }
        if (first instanceof Error error) {
            throw error;
        }
    }

    private static final class Batch {
        final List<Entry> entries = new ArrayList<>();
        boolean committing;
        boolean delivered;
        boolean settled;

        /** Reports the entries that were never delivered, once, if the transaction began to commit. */
        void settle(String why) {
            if (settled || delivered) {
                return;
            }
            settled = true;
            if (!committing) {
                // the command failed or was rolled back before it began to commit: nothing was promised
                LOG.debug("Transaction rolled back, discarding {} after-commit delivery(ies)", entries.size());
                return;
            }
            LOG.error(
                    "{} after-commit delivery(ies) were NOT made although the transaction may have committed: {}",
                    entries.size(),
                    why);
            VirtualMachineError fatal = null;
            for (Entry entry : entries) {
                LOG.error("{} was NOT delivered: {}", entry.description(), why);
                try {
                    entry.undelivered()
                            .accept(new IllegalStateException(
                                    "%s was not delivered: %s".formatted(entry.description(), why)));
                } catch (RuntimeException | Error e) {
                    // the engine is already handling a failure: do not mask it, do not skip the later entries
                    LOG.error("The failure handler failed for the undelivered {}", entry.description(), e);
                    if (e instanceof VirtualMachineError vme && fatal == null) {
                        fatal = vme;
                    }
                }
            }
            if (fatal != null) {
                throw fatal;
            }
        }
    }
}
