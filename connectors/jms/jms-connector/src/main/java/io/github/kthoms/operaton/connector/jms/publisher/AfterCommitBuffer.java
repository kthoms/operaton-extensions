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

/**
 * The after-commit messages of one engine command, in the order they were sent from the process. The engine stops
 * firing the listeners of a transaction at the first one that throws, so one listener per message would leave the
 * messages after a rejected one neither queued nor reported. One listener per command queues every message, reports
 * every rejection to the failure handler, and only then throws the first failure (the others suppressed).
 *
 * <p>The buffer lives as long as its command context (weakly keyed): when the transaction rolls back the listener
 * never fires and the buffered messages are dropped, which is what a rollback means for them. Nothing is sent by a
 * rollback listener, so a rollback after a failed commit listener cannot discard or repeat a message that was queued.
 */
final class AfterCommitBuffer {

    private static final Map<CommandContext, AfterCommitBuffer> BUFFERS =
            Collections.synchronizedMap(new WeakHashMap<>());

    private record Entry(JmsPublisher publisher, OutboundMessage message) {}

    private final List<Entry> entries = new ArrayList<>();

    private AfterCommitBuffer() {}

    /** Adds a message to the command's buffer; the first message of a command registers the listener. */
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
        // a command context belongs to one thread
        buffer.entries.add(new Entry(publisher, message));
        if (first) {
            AfterCommitBuffer registered = buffer;
            commandContext
                    .getTransactionContext()
                    .addTransactionListener(TransactionState.COMMITTED, ctx -> registered.fire(commandContext));
        }
    }

    private void fire(CommandContext commandContext) {
        BUFFERS.remove(commandContext);
        RuntimeException first = null;
        for (Entry entry : entries) {
            try {
                entry.publisher().queue(entry.message());
            } catch (RuntimeException e) {
                if (first == null) {
                    first = e;
                } else {
                    first.addSuppressed(e);
                }
            }
        }
        entries.clear();
        if (first != null) {
            throw first;
        }
    }
}
