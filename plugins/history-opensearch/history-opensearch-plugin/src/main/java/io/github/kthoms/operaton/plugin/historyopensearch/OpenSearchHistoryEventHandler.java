/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyopensearch;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.kthoms.operaton.plugin.historyopensearch.internal.AfterCommitDispatcher;
import io.github.kthoms.operaton.plugin.historyopensearch.internal.BulkProcessor;
import io.github.kthoms.operaton.plugin.historyopensearch.internal.BulkSender;
import io.github.kthoms.operaton.plugin.historyopensearch.internal.DocumentMapper;
import io.github.kthoms.operaton.plugin.historyopensearch.internal.HistoryDocument;
import io.github.kthoms.operaton.plugin.historyopensearch.internal.Outcome;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.WeakHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.operaton.bpm.engine.impl.cfg.TransactionState;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.history.event.HistoryEvent;
import org.operaton.bpm.engine.impl.history.handler.HistoryEventHandler;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.operaton.bpm.engine.impl.util.ClockUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Indexes history events into OpenSearch once the engine transaction that produced them has committed.
 *
 * <p>Each event becomes a change to a <em>current-state document</em> (one per process instance,
 * activity instance, task, variable and incident). The changes are buffered per command context while
 * the transaction runs. A transaction listener on {@code COMMITTED} only queues the buffer and returns;
 * one on {@code ROLLED_BACK} drops it, so nothing is ever indexed for a rolled-back transaction. The
 * engine fires {@code COMMITTED} before it closes the command's database connection, so the listener
 * never waits for OpenSearch: an outage must not hold pooled connections and job threads. In
 * {@link SendMode#ASYNC} the documents are queued and a background thread writes them in bulk requests;
 * in {@link SendMode#SYNC} one transaction is written (with retries) by the plugin's sender thread
 * before it takes the next. Neither queue blocks the committing thread: when one is full, the documents
 * are rejected at once. The design is the one of the cloudevents connector.
 *
 * <p><b>Delivery guarantee.</b> The write happens after the database commit and cannot take part in it.
 * If the JVM dies, or OpenSearch stays unreachable past the retries, the documents of that transaction
 * are lost (at-most-once). Failures on the writer threads are logged and counted ({@link #getFailedCount()});
 * only documents that cannot be queued (queue full, plugin closed) are reported to the caller, with
 * {@link FailurePolicy#FAIL}. {@link #close()} writes what is queued and reports what it could not write.
 * Indexing is idempotent (upsert by id), so replaying a transaction does not duplicate documents.
 *
 * <p>Thread-safe: instances are shared by all engine threads. The shared mutable state is the
 * (synchronized, weakly keyed) buffer registry, the counters, and the thread-safe writer. Each buffer
 * is only touched by the thread running its command.
 */
public final class OpenSearchHistoryEventHandler implements HistoryEventHandler, AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(OpenSearchHistoryEventHandler.class);

    private final HistoryOpenSearchOptions options;
    private final BulkSender sender;
    private final BulkProcessor processor;
    private final AfterCommitDispatcher dispatcher;
    private final DocumentMapper mapper;
    private final Map<CommandContext, List<HistoryDocument>> buffers = Collections.synchronizedMap(new WeakHashMap<>());
    private final AtomicLong indexed = new AtomicLong();
    private final AtomicLong failed = new AtomicLong();
    private final AtomicLong discarded = new AtomicLong();

    OpenSearchHistoryEventHandler(HistoryOpenSearchOptions options, ObjectMapper json, String engineName) {
        this.options = Objects.requireNonNull(options, "options");
        this.sender = new BulkSender(options, Objects.requireNonNull(json, "json"));
        this.mapper = new DocumentMapper(options);
        this.processor = options.sendMode() == SendMode.ASYNC
                ? new BulkProcessor(sender, options, this::completed, "operaton-history-opensearch-" + engineName)
                : null;
        this.dispatcher = new AfterCommitDispatcher(1, options.queueCapacity(), options.sendTimeout());
    }

    /**
     * Installs the index templates (when managed). Called by the plugin once the engine is built; a
     * failure is thrown when the failure policy is {@link FailurePolicy#FAIL}, otherwise logged, and the
     * installation is tried again before the next write.
     */
    void start() {
        try {
            sender.ensureTemplates();
        } catch (HistoryOpenSearchException e) {
            LOG.error("history-opensearch: cannot install the index templates: {}", e.getMessage(), e);
            if (options.failurePolicy() == FailurePolicy.FAIL) {
                throw new HistoryOpenSearchException(
                        "history-opensearch: cannot install the index templates at startup: " + e.getMessage(), e);
            }
        }
    }

    @Override
    public void handleEvent(HistoryEvent historyEvent) {
        handleEvents(List.of(historyEvent));
    }

    @Override
    public void handleEvents(List<HistoryEvent> historyEvents) {
        CommandContext commandContext;
        try {
            commandContext = Context.getCommandContext();
        } catch (IllegalStateException e) {
            // Operaton 2.2 throws without a command, 2.0 and 2.1 return null
            throw new HistoryOpenSearchException(
                    "History events must be handled inside an engine command; there is no command context on this thread",
                    e);
        }
        if (commandContext == null) {
            throw new HistoryOpenSearchException(
                    "History events must be handled inside an engine command; there is no command context on this thread");
        }
        Instant now = ClockUtil.getCurrentTime().toInstant();
        List<HistoryDocument> accepted = new ArrayList<>(historyEvents.size());
        for (HistoryEvent historyEvent : historyEvents) {
            HistoryDocument document = mapper.map(historyEvent, now);
            if (document != null) {
                accepted.add(document);
            }
        }
        if (!accepted.isEmpty()) {
            buffers.computeIfAbsent(commandContext, this::newBuffer).addAll(accepted);
        }
    }

    private List<HistoryDocument> newBuffer(CommandContext commandContext) {
        List<HistoryDocument> buffer = new ArrayList<>();
        AtomicBoolean committed = new AtomicBoolean();
        commandContext.getTransactionContext().addTransactionListener(TransactionState.COMMITTED, context -> {
            buffers.remove(context);
            committed.set(true);
            handOver(buffer);
        });
        commandContext.getTransactionContext().addTransactionListener(TransactionState.ROLLED_BACK, context -> {
            buffers.remove(context);
            if (committed.get()) {
                // The engine fires ROLLED_BACK after a COMMITTED listener threw (failure policy FAIL when the queue
                // rejected the batch): the transaction is committed and the batch was already handed over and
                // counted as failed, so it is neither discarded nor counted twice.
                return;
            }
            discarded.addAndGet(buffer.size());
            LOG.debug("Transaction rolled back, discarding {} buffered history event(s)", buffer.size());
        });
        return buffer;
    }

    /**
     * Runs on the committing thread inside the {@code COMMITTED} listener and only queues the documents (for the
     * background writer, or in {@link SendMode#SYNC} for the sender thread): the engine fires the listener before it
     * closes the command's database connection, so no request to OpenSearch may run here. Documents that cannot be
     * queued are reported here, where the caller can still be told.
     */
    private void handOver(List<HistoryDocument> documents) {
        try {
            if (processor == null) {
                dispatcher.submit(new TransactionWrite(documents));
            } else {
                processor.submit(documents);
            }
        } catch (RejectedExecutionException | HistoryOpenSearchException e) {
            HistoryOpenSearchException reason = e instanceof HistoryOpenSearchException h
                    ? h
                    : new HistoryOpenSearchException(
                            "history-opensearch: the after-commit queue is full or the plugin is closed", e);
            failed.addAndGet(documents.size());
            LOG.error(
                    "Cannot queue history documents after commit; the engine transaction is already committed: {}",
                    reason.getMessage(),
                    reason);
            if (options.failurePolicy() == FailurePolicy.FAIL) {
                // This exception skips the remaining COMMITTED listeners of the command (the engine does not catch it
                // between listeners), so the other plugins' after-commit work of this command is lost with it.
                throw new HistoryOpenSearchException(
                        "history-opensearch: " + documents.size() + " history document(s) were not queued ("
                                + reason.getMessage() + "). The engine transaction is already committed and is NOT"
                                + " rolled back; this exception also skips the remaining COMMITTED transaction"
                                + " listeners of this command",
                        reason);
            }
        }
    }

    /** The documents of one committed transaction in {@link SendMode#SYNC}, written on the sender thread. */
    private final class TransactionWrite implements AfterCommitDispatcher.Task {
        private final List<HistoryDocument> documents;

        TransactionWrite(List<HistoryDocument> documents) {
            this.documents = documents;
        }

        @Override
        public String description() {
            return documents.size() + " history document(s) for OpenSearch, first: "
                    + documents.get(0).describe();
        }

        @Override
        public void run() {
            try {
                completed(sender.send(documents));
            } catch (RuntimeException e) {
                // nobody is waiting on the sender thread: an unexpected failure must still be visible and counted
                failed.addAndGet(documents.size());
                LOG.error("Unexpected failure while writing {}", description(), e);
            }
        }

        @Override
        public void onAbandoned(RuntimeException reason) {
            failed.addAndGet(documents.size());
            for (HistoryDocument document : documents) {
                LOG.error(
                        "History document ({}) was NOT written: the plugin was closed first",
                        document.describe(),
                        reason);
            }
        }
    }

    /** Counts an outcome and logs every failure with its context; never logs field values. */
    private void completed(Outcome outcome) {
        indexed.addAndGet(outcome.written());
        failed.addAndGet(outcome.failures().size());
        for (Outcome.Failure failure : outcome.failures()) {
            LOG.error(
                    "OpenSearch did not accept a history document after commit ({}); the engine transaction is already committed",
                    failure.description(),
                    failure.cause());
        }
    }

    /**
     * Writes everything queued so far and waits for the result (in {@link SendMode#SYNC}: until the sender thread has
     * written the queued transactions). Documents become searchable after the next index refresh, typically one
     * second later.
     *
     * @param timeout longest wait
     * @throws HistoryOpenSearchException when the queue does not drain in time
     */
    public void flush(Duration timeout) {
        if (processor != null) {
            processor.flush(timeout);
            return;
        }
        try {
            if (!dispatcher.awaitIdle(timeout)) {
                throw new HistoryOpenSearchException("history-opensearch: the after-commit queue did not drain within "
                        + timeout.toMillis() + " ms");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new HistoryOpenSearchException(
                    "history-opensearch: interrupted while waiting for the after-commit queue", e);
        }
    }

    /** Document operations OpenSearch accepted (one per document and bulk request, events of one document are merged). */
    public long getIndexedCount() {
        return indexed.get();
    }

    /** Document operations that could not be queued or written. */
    public long getFailedCount() {
        return failed.get();
    }

    /** Buffered events dropped because their transaction rolled back. */
    public long getDiscardedCount() {
        return discarded.get();
    }

    /** Retries after failed requests or rejected documents. */
    public long getRetryCount() {
        return sender.getRetryCount();
    }

    /** The settings this handler was created with. */
    public HistoryOpenSearchOptions getOptions() {
        return options;
    }

    /**
     * Writes what is queued (waiting up to {@code sendTimeout}), reports what could not be written as failed and
     * stops the writer thread. Idempotent.
     */
    @Override
    public void close() {
        if (processor != null) {
            processor.close();
        }
        dispatcher.close();
    }
}
