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
package io.github.kthoms.operaton.connector.nats.publisher;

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
 * Sends the messages of {@code AFTER_COMMIT} sends on its own bounded threads. The engine fires its transaction
 * listeners before it closes the command's database connection, so a blocking send inside the listener would hold a
 * pooled connection and the job thread for as long as the server takes to accept it (or to time out when it is down). The listener only hands the send over and returns.
 *
 * <p>The work queue is bounded: when it is full (a server outage that outlasts the capacity) {@link #submit} throws
 * {@link RejectedExecutionException} at once, and the caller reports the failure instead of growing without limit.
 * {@link #close()} stops accepting messages, lets the queued and running sends finish for the shutdown timeout and then
 * abandons the rest, reporting each abandoned {@link Task} (ERROR with its description, failure handler). Threads are daemons, so a JVM that exits without
 * closing is not held up. Thread-safe.
 */
public final class AfterCommitDispatcher implements AutoCloseable {

    /** The default number of sender threads: one, which keeps the commit order of the messages. */
    public static final int DEFAULT_THREADS = 1;
    /** The default number of messages that may wait for a free thread. */
    public static final int DEFAULT_QUEUE_CAPACITY = 1000;
    /** The default time {@link #close()} waits for queued and running sends. */
    public static final Duration DEFAULT_SHUTDOWN_TIMEOUT = Duration.ofSeconds(10);

    private static final int MAX_THREADS = 256;
    private static final int MAX_QUEUE_CAPACITY = 1_000_000;
    private static final Duration MAX_SHUTDOWN_TIMEOUT = Duration.ofMinutes(5);
    private static final Logger LOG = LoggerFactory.getLogger(AfterCommitDispatcher.class);
    private static final AtomicInteger POOLS = new AtomicInteger();

    private final ThreadPoolExecutor executor;
    private final Duration shutdownTimeout;

    /** A dispatcher with the defaults. */
    public AfterCommitDispatcher() {
        this(DEFAULT_THREADS, DEFAULT_QUEUE_CAPACITY, DEFAULT_SHUTDOWN_TIMEOUT);
    }

    /**
     * @param threads the number of sender threads, 1 to 256
     * @param queueCapacity how many messages may wait for a free thread, 1 to 1,000,000
     * @param shutdownTimeout how long {@link #close()} waits for queued and running sends, positive, at most 5 minutes
     * @throws IllegalArgumentException for a value out of range
     */
    public AfterCommitDispatcher(int threads, int queueCapacity, Duration shutdownTimeout) {
        if (threads < 1 || threads > MAX_THREADS) {
            throw new IllegalArgumentException("NATS after-commit threads must be between 1 and " + MAX_THREADS);
        }
        if (queueCapacity < 1 || queueCapacity > MAX_QUEUE_CAPACITY) {
            throw new IllegalArgumentException(
                    "NATS after-commit queue capacity must be between 1 and " + MAX_QUEUE_CAPACITY);
        }
        if (shutdownTimeout == null
                || shutdownTimeout.isZero()
                || shutdownTimeout.isNegative()
                || shutdownTimeout.compareTo(MAX_SHUTDOWN_TIMEOUT) > 0) {
            throw new IllegalArgumentException(
                    "NATS after-commit shutdown timeout must be positive and at most " + MAX_SHUTDOWN_TIMEOUT);
        }
        this.shutdownTimeout = shutdownTimeout;
        int pool = POOLS.incrementAndGet();
        AtomicInteger thread = new AtomicInteger();
        ThreadFactory factory = runnable -> {
            Thread t = new Thread(runnable, "nats-after-commit-" + pool + "-" + thread.incrementAndGet());
            t.setDaemon(true);
            return t;
        };
        this.executor = new ThreadPoolExecutor(
                threads, threads, 0L, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>(queueCapacity), factory);
    }

    /**
     * A queued send that knows what it is: when {@link #close()} abandons it, the dispatcher reports it by
     * {@link #description()} (never the payload) and through {@link #onAbandoned}.
     */
    public interface Task extends Runnable {
        /** What would have been sent, for example the subject; never the body. */
        String description();

        /** Called when shutdown abandoned this task unsent; must not throw to the caller for its own failures. */
        void onAbandoned(RuntimeException reason);
    }

    /**
     * Queues a send.
     *
     * @throws RejectedExecutionException when the queue is full or the dispatcher is closed
     */
    public void submit(Task send) {
        executor.execute(send);
    }

    /** Whether {@link #close()} was called: nothing is accepted any more. */
    public boolean isClosed() {
        return executor.isShutdown();
    }

    /** The number of messages waiting for a free thread. */
    public int queued() {
        return executor.getQueue().size();
    }

    /**
     * Stops accepting messages and waits for the queued and running sends, at most the shutdown timeout; each message
     * still queued after that is reported (ERROR with its description, and {@link Task#onAbandoned}). Idempotent.
     */
    @Override
    public void close() {
        VirtualMachineError fatal = null;
        executor.shutdown();
        try {
            if (!executor.awaitTermination(shutdownTimeout.toMillis(), TimeUnit.MILLISECONDS)) {
                fatal = abandon(executor.shutdownNow(), "did not finish within " + shutdownTimeout);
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
            // keep the Error of the first abandon: the interrupt must not drop it
            VirtualMachineError late = abandon(executor.shutdownNow(), "was interrupted while closing");
            if (fatal == null) {
                fatal = late;
            }
            Thread.currentThread().interrupt();
        }
        if (fatal != null) {
            throw fatal;
        }
    }

    /**
     * Reports every abandoned task, whatever its handler throws; returns the first {@link VirtualMachineError} so that
     * the caller rethrows it after it finished closing.
     */
    private static VirtualMachineError abandon(List<Runnable> abandoned, String why) {
        LOG.error(
                "NATS after-commit sending {}: {} queued message(s) were NOT sent, running sends were interrupted",
                why,
                abandoned.size());
        VirtualMachineError fatal = null;
        for (Runnable runnable : abandoned) {
            Task task = (Task) runnable; // submit() only accepts tasks
            RuntimeException reason = new IllegalStateException(
                    "%s was not sent: the engine shut down before it could be delivered".formatted(task.description()));
            LOG.error("{} was NOT sent: the engine shut down before it could be delivered", task.description());
            try {
                task.onAbandoned(reason);
            } catch (RuntimeException | Error e) {
                // record first: under a real OutOfMemoryError the next two calls can throw themselves
                if (e instanceof VirtualMachineError vme && fatal == null) {
                    fatal = vme;
                }
                e.addSuppressed(reason);
                LOG.error("The NATS failure handler failed for the abandoned {}", task.description(), e);
            }
        }
        return fatal;
    }
}
