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
package io.github.kthoms.operaton.connector.jms.publisher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import org.operaton.bpm.engine.impl.cfg.TransactionState;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.operaton.bpm.engine.impl.interceptor.CommandContextListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The after-commit messages of one engine command, in the order they were sent from the process. The engine stops
 * firing the listeners of a transaction at the first one that throws, so one listener per message would leave the
 * messages after a rejected one neither queued nor reported. One listener per command queues every message, reports
 * every rejection to the failure handler, and only then throws the first failure (the others suppressed).
 *
 * <p><b>Lifetime.</b> The map is keyed weakly and its values do not reference their context, so it cannot keep a
 * finished command alive. The entry is also removed when the engine closes the command context (the close listener
 * fires before the commit, the buffer stays reachable from its own listeners) and when the command fails, so a
 * context that is reused after its transaction listeners were skipped never collects messages into a buffer nobody
 * will deliver.
 *
 * <p><b>No silent drop.</b> Another COMMITTED listener that runs (and throws) before ours means the transaction is
 * committed but our messages are never queued: a COMMITTING listener marks the buffer as committing, and when the
 * command then fails or rolls back before the delivery started, every undelivered message is logged at ERROR and
 * passed to the failure handler. A rollback before the commit started drops the messages, which is what a rollback
 * means for them. No listener sends or discards anything after the delivery began, so a rollback after our own failed
 * delivery cannot discard or repeat a message that was queued.
 */
final class AfterCommitBuffer {

    private static final Logger LOG = LoggerFactory.getLogger(AfterCommitBuffer.class);

    private static final Map<CommandContext, AfterCommitBuffer> BUFFERS =
            Collections.synchronizedMap(new WeakHashMap<>());

    private record Entry(JmsPublisher publisher, OutboundMessage message) {}

    private final List<Entry> entries = new ArrayList<>();
    // a command context belongs to one thread: the flags need no synchronisation
    private boolean committing;
    private boolean deliveryStarted;
    private boolean reported;

    private AfterCommitBuffer() {}

    /** The number of commands that have messages waiting for their commit; for tests. */
    static int pending() {
        return BUFFERS.size();
    }

    /** Adds a message to the command's buffer; the first message of a command registers the listeners. */
    static void add(CommandContext commandContext, JmsPublisher publisher, OutboundMessage message) {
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
        buffer.entries.add(new Entry(publisher, message));
        if (first) {
            buffer.register(commandContext);
        }
    }

    private void register(CommandContext commandContext) {
        commandContext.registerCommandContextListener(new CommandContextListener() {
            @Override
            public void onCommandContextClose(CommandContext context) {
                BUFFERS.remove(context, AfterCommitBuffer.this);
            }

            @Override
            public void onCommandFailed(CommandContext context, Throwable t) {
                BUFFERS.remove(context, AfterCommitBuffer.this);
                reportUndelivered("the command failed after the transaction started to commit", t);
            }
        });
        var transaction = commandContext.getTransactionContext();
        transaction.addTransactionListener(TransactionState.COMMITTING, ctx -> committing = true);
        transaction.addTransactionListener(TransactionState.COMMITTED, ctx -> deliverAll(commandContext));
        transaction.addTransactionListener(
                TransactionState.ROLLED_BACK,
                ctx -> reportUndelivered("the transaction was rolled back after it started to commit", null));
    }

    private void deliverAll(CommandContext commandContext) {
        BUFFERS.remove(commandContext, this);
        deliveryStarted = true;
        Throwable first = null;
        Error vmError = null;
        for (Entry entry : entries) {
            try {
                entry.publisher().queue(entry.message());
            } catch (VirtualMachineError e) {
                // finish the other deliveries, then rethrow
                vmError = vmError == null ? e : vmError;
            } catch (RuntimeException | Error e) {
                if (first == null) {
                    first = e;
                } else {
                    first.addSuppressed(e);
                }
            }
        }
        entries.clear();
        if (vmError != null) {
            if (first != null) {
                vmError.addSuppressed(first);
            }
            throw vmError;
        }
        if (first instanceof RuntimeException runtime) {
            throw runtime;
        }
        if (first instanceof Error error) {
            throw error;
        }
    }

    /**
     * Reports the messages that will never be delivered because the commit did not reach our listener. Does nothing
     * for a plain rollback (the transaction never started to commit), after the delivery started, or when already
     * reported.
     */
    private void reportUndelivered(String why, Throwable cause) {
        if (!committing || deliveryStarted || reported || entries.isEmpty()) {
            return;
        }
        reported = true;
        List<Entry> undelivered = List.copyOf(entries);
        entries.clear();
        LOG.error(
                "{} message(s) were NOT sent although the engine transaction committed: {}; destinations: {}",
                undelivered.size(),
                why,
                undelivered.stream().map(e -> e.message().destination()).toList(),
                cause);
        VirtualMachineError fatal = null;
        for (Entry entry : undelivered) {
            try {
                entry.publisher().reportUndelivered(entry.message(), why, cause);
            } catch (RuntimeException | Error e) {
                // the engine is already handling a failure: do not mask it, do not skip the later messages
                LOG.error(
                        "The JMS failure handler failed for the undelivered message to '{}'",
                        entry.message().destination(),
                        e);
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
