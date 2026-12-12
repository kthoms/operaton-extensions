/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyopensearch.internal;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Runs the work of the {@code COMMITTED} transaction listener on the plugin's own bounded threads. The engine fires
 * its transaction listeners before it closes the command's database connection, so a network call (with its retries
 * and timeouts) inside the listener would hold a pooled connection and the committing thread for as long as OpenSearch
 * is slow or down. The listener only hands the work over and returns. The pattern is the one of the cloudevents
 * connector ({@code AfterCommitDispatcher} there).
 *
 * <p>The work queue is bounded: when it is full, {@link #submit} throws {@link RejectedExecutionException} at once and
 * the caller reports the failure instead of growing without limit. {@link #close()} stops accepting work, lets the
 * queued and running tasks finish for the shutdown timeout and then abandons the rest, reporting each abandoned
 * {@link Task} (ERROR with its description, then {@link Task#onAbandoned}). The threads are daemons, so a JVM that
 * exits without closing is not held up. The default is one thread, which keeps the tasks in the order the
 * transactions committed. Thread-safe.
 */
public final class AfterCommitDispatcher implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(AfterCommitDispatcher.class);
    private static final int MAX_THREADS = 256;
    private static final int MAX_QUEUE_CAPACITY = 1_000_000;
    private static final Duration MAX_SHUTDOWN_TIMEOUT = Duration.ofMinutes(5);
    private static final AtomicInteger POOLS = new AtomicInteger();

    private final ThreadPoolExecutor executor;
    private final Duration shutdownTimeout;
    private final AtomicInteger pending = new AtomicInteger();

    /**
     * @param threads the number of sender threads, 1 to 256
     * @param queueCapacity how many tasks may wait for a free thread, 1 to 1,000,000
     * @param shutdownTimeout how long {@link #close()} waits for queued and running tasks, positive, at most 5 minutes
     * @throws IllegalArgumentException for a value out of range
     */
    public AfterCommitDispatcher(int threads, int queueCapacity, Duration shutdownTimeout) {
        if (threads < 1 || threads > MAX_THREADS) {
            throw new IllegalArgumentException("history-opensearch after-commit threads must be between 1 and "
                    + MAX_THREADS + ", was " + threads);
        }
        if (queueCapacity < 1 || queueCapacity > MAX_QUEUE_CAPACITY) {
            throw new IllegalArgumentException("history-opensearch after-commit queue capacity must be between 1 and "
                    + MAX_QUEUE_CAPACITY + ", was " + queueCapacity);
        }
        if (shutdownTimeout == null
                || shutdownTimeout.isZero()
                || shutdownTimeout.isNegative()
                || shutdownTimeout.compareTo(MAX_SHUTDOWN_TIMEOUT) > 0) {
            throw new IllegalArgumentException(
                    "history-opensearch after-commit shutdown timeout must be positive and at most "
                            + MAX_SHUTDOWN_TIMEOUT + ", was " + shutdownTimeout);
        }
        this.shutdownTimeout = shutdownTimeout;
        int pool = POOLS.incrementAndGet();
        AtomicInteger thread = new AtomicInteger();
        ThreadFactory factory = runnable -> {
            Thread t = new Thread(runnable, "history-opensearch-after-commit-" + pool + "-" + thread.incrementAndGet());
            t.setDaemon(true);
            return t;
        };
        this.executor = new ThreadPoolExecutor(
                threads, threads, 0L, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>(queueCapacity), factory);
    }

    /**
     * A queued piece of work that knows what it is: when {@link #close()} abandons it, the dispatcher reports it by
     * {@link #description()} (never the payload) and through {@link #onAbandoned}.
     */
    public interface Task extends Runnable {
        /** What would have been sent, for example the event types and the topic; never the data. */
        String description();

        /** Called when shutdown abandoned this task unsent; must report the loss itself. */
        void onAbandoned(RuntimeException reason);
    }

    private final class Queued implements Runnable {
        private final Task task;

        Queued(Task task) {
            this.task = task;
        }

        @Override
        public void run() {
            try {
                task.run();
            } finally {
                pending.decrementAndGet();
            }
        }
    }

    /**
     * Queues a task.
     *
     * @throws RejectedExecutionException when the queue is full or the dispatcher is closed
     */
    public void submit(Task task) {
        pending.incrementAndGet();
        try {
            executor.execute(new Queued(task));
        } catch (RejectedExecutionException e) {
            pending.decrementAndGet();
            throw e;
        }
    }

    /** The number of tasks waiting for a free thread. */
    public int queued() {
        return executor.getQueue().size();
    }

    /**
     * Waits until every task submitted so far has finished.
     *
     * @return {@code true} when idle, {@code false} when the timeout elapsed first
     * @throws InterruptedException when the waiting thread is interrupted
     */
    public boolean awaitIdle(Duration timeout) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (pending.get() > 0) {
            if (System.nanoTime() >= deadline) {
                return false;
            }
            TimeUnit.MILLISECONDS.sleep(5);
        }
        return true;
    }

    /**
     * Stops accepting tasks and waits for the queued and running ones, at most the shutdown timeout; each task still
     * queued after that is reported (ERROR with its description, and {@link Task#onAbandoned}). Idempotent.
     */
    @Override
    public void close() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(shutdownTimeout.toMillis(), TimeUnit.MILLISECONDS)) {
                abandon(executor.shutdownNow(), "did not finish within " + shutdownTimeout);
                // the interrupted running sends report their own failure (count and log) on their sender thread after
                // the interrupt: return only once they did, or the caller reads counters that miss them
                if (!executor.awaitTermination(shutdownTimeout.toMillis(), TimeUnit.MILLISECONDS)) {
                    LOG.error(
                            "after-commit sender thread(s) did not stop within {} after the interrupt;"
                                    + " their outcome is not reported yet",
                            shutdownTimeout);
                }
            }
        } catch (InterruptedException e) {
            abandon(executor.shutdownNow(), "was interrupted while closing");
            Thread.currentThread().interrupt();
        }
    }

    private void abandon(List<Runnable> abandoned, String why) {
        LOG.error(
                "history-opensearch after-commit delivery {}: {} queued task(s) were NOT sent, running sends were interrupted",
                why,
                abandoned.size());
        for (Runnable runnable : abandoned) {
            if (!(runnable instanceof Queued queued)) {
                continue;
            }
            pending.decrementAndGet();
            Task task = queued.task;
            RuntimeException reason = new IllegalStateException(
                    "%s was not sent: the engine shut down before it could be delivered".formatted(task.description()));
            LOG.error("{} was NOT sent: the engine shut down before it could be delivered", task.description());
            try {
                task.onAbandoned(reason);
            } catch (RuntimeException e) {
                e.addSuppressed(reason);
                LOG.error(
                        "The history-opensearch after-commit report failed for the abandoned {}",
                        task.description(),
                        e);
            }
        }
    }
}
