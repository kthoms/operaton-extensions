/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The archive operations: create an archive from files, extract an archive, list its entries. Every call works on
 * its own in-memory data. Each operation runs on a pooled daemon thread under a deadline (the parse timeout, the wait
 * for a free slot included) and a bounded number of concurrent operations, and checks for cancellation before each
 * entry and each chunk of 8 KiB it expands or writes. Thread-safe; {@link #close()} stops the threads and is
 * idempotent.
 */
public final class ArchiveService implements AutoCloseable {

    private static final String CLOSED = "The archive service is closed";
    /** Released on close to wake every waiting caller; above any configured slot count, far below the semaphore's limit. */
    private static final int CLOSE_PERMITS = 1_000_000;

    private static final Logger LOG = LoggerFactory.getLogger(ArchiveService.class);

    private final ArchiveSettings settings;
    private final Semaphore permits;
    private final ExecutorService executor;
    private final Runnable parseProbe;
    private volatile boolean closed;

    public ArchiveService(ArchiveSettings settings) {
        this(settings, parseThreads(), () -> {});
    }

    /**
     * A service with the given executor, and a probe that every operation runs first on its thread; for tests.
     */
    ArchiveService(ArchiveSettings settings, ExecutorService executor, Runnable parseProbe) {
        this.settings = Objects.requireNonNull(settings, "settings");
        this.permits = new Semaphore(settings.maxConcurrentParses());
        this.executor = Objects.requireNonNull(executor, "executor");
        this.parseProbe = Objects.requireNonNull(parseProbe, "parseProbe");
    }

    /**
     * Pooled daemon threads without a core: the semaphore bounds the operations that run (a thread may briefly outlive
     * its permit), an idle thread ends after 30 seconds.
     */
    private static ExecutorService parseThreads() {
        AtomicInteger counter = new AtomicInteger();
        return new ThreadPoolExecutor(0, Integer.MAX_VALUE, 30, TimeUnit.SECONDS, new SynchronousQueue<>(), r -> {
            Thread thread = new Thread(r, "archive-worker-" + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
    }

    public ArchiveSettings settings() {
        return settings;
    }

    /** The slots that are free right now; for tests. */
    int availableSlots() {
        return permits.availablePermits();
    }

    /** Stops the threads; idempotent. Every later operation fails with "The archive service is closed". */
    @Override
    public void close() {
        synchronized (permits) {
            if (!closed) {
                closed = true;
                // wakes the callers that wait for a slot: they see the flag and fail as closed, not after a timeout
                permits.release(CLOSE_PERMITS);
            }
        }
        executor.shutdownNow();
    }

    /**
     * Creates an archive.
     *
     * @throws ArchiveConnectorException for no file, a refused or repeated path, an exceeded limit, or a creation that
     *     takes longer than the parse timeout
     */
    public CreatedArchive create(ArchiveFormat format, List<NamedContent> files) {
        Objects.requireNonNull(format, "format");
        ArchiveWriter writer = new ArchiveWriter(settings, this::checkInterrupted);
        List<NamedContent> checked = writer.check(format, List.copyOf(files));
        // whole seconds: the tar and gzip headers record seconds, and a fractional PAX mtime would make the size of the
        // same archive vary from call to call (max-archive-size is checked on it)
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        return run("creation", () -> writer.write(format, checked, now));
    }

    /**
     * Extracts every entry of an archive into memory.
     *
     * @param format the format, or {@code null} to detect it from the content
     * @param gzipFallbackName the entry name of a gzip file whose header names no file
     * @throws ArchiveConnectorException for an undetectable format, a refused entry, an exceeded limit, an unreadable
     *     archive, or an extraction that takes longer than the parse timeout
     */
    public Listing extract(byte[] archive, ArchiveFormat format, String gzipFallbackName) {
        return read("extraction", archive, format, gzipFallbackName, true);
    }

    /**
     * Lists the entries of an archive. Every entry is expanded to count its real size, under the same limits as an
     * extraction, and the content is discarded.
     *
     * @throws ArchiveConnectorException as {@link #extract}
     */
    public Listing list(byte[] archive, ArchiveFormat format, String gzipFallbackName) {
        return read("listing", archive, format, gzipFallbackName, false);
    }

    private Listing read(String what, byte[] archive, ArchiveFormat format, String fallbackName, boolean keep) {
        Objects.requireNonNull(archive, "archive");
        if (closed) {
            throw new ArchiveConnectorException(CLOSED);
        }
        if (archive.length > settings.maxArchiveBytes()) {
            throw new ArchiveConnectorException("The archive is %d bytes, more than the limit of %d (max-archive-size)"
                    .formatted(archive.length, settings.maxArchiveBytes()));
        }
        return run(what, () -> {
            ArchiveFormat actual = format != null ? format : ArchiveReader.detect(archive);
            return new ArchiveReader(settings, keep, this::checkInterrupted).read(archive, actual, fallbackName);
        });
    }

    // ---- bounded execution

    /**
     * Runs an operation on a worker thread under the parse timeout and a slot. The permit is released exactly once:
     * by the task when it ends (an operation that ignores the cancellation keeps its slot until then), or here when
     * the call gives up before the task started, in which case the task never runs.
     */
    private <T> T run(String what, Supplier<T> work) {
        if (closed) {
            throw new ArchiveConnectorException(CLOSED);
        }
        long timeout = settings.parseTimeoutMillis();
        long start = System.nanoTime();
        long budget = TimeUnit.MILLISECONDS.toNanos(timeout);
        try {
            if (!permits.tryAcquire(timeout, TimeUnit.MILLISECONDS)) {
                throw new ArchiveConnectorException(
                        "No archive slot became free within %d ms: %d operations are running (max-concurrent-parses)"
                                .formatted(timeout, settings.maxConcurrentParses()));
            }
            if (closed) {
                permits.release();
                throw new ArchiveConnectorException(CLOSED);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ArchiveConnectorException("Waiting for an archive slot was interrupted", e);
        }
        AtomicBoolean claimed = new AtomicBoolean();
        Future<T> future;
        try {
            future = executor.submit(() -> {
                if (!claimed.compareAndSet(false, true)) {
                    throw new CancellationException("The call gave up before the operation started");
                }
                try {
                    parseProbe.run();
                    return work.get();
                } finally {
                    permits.release();
                }
            });
        } catch (RejectedExecutionException e) {
            releaseUnlessStarted(claimed);
            throw new ArchiveConnectorException(CLOSED, e);
        } catch (Throwable e) {
            // e.g. an OutOfMemoryError "unable to create native thread": the permit must not leak; fail unchanged
            releaseUnlessStarted(claimed);
            throw e;
        }
        try {
            return future.get(Math.max(1, budget - (System.nanoTime() - start)), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            giveUp(what, timeout, future, claimed);
            throw new ArchiveConnectorException(
                    "The archive %s took longer than the parse timeout of %d ms, waiting for a slot included (parse-timeout)"
                            .formatted(what, timeout));
        } catch (InterruptedException e) {
            giveUp(what, timeout, future, claimed);
            Thread.currentThread().interrupt();
            throw new ArchiveConnectorException("The archive %s was interrupted".formatted(what), e);
        } catch (ExecutionException e) {
            throw failed(what, e.getCause());
        }
    }

    private void releaseUnlessStarted(AtomicBoolean claimed) {
        if (claimed.compareAndSet(false, true)) {
            permits.release();
        }
    }

    private void giveUp(String what, long timeout, Future<?> future, AtomicBoolean claimed) {
        boolean stillRunning = future.cancel(true);
        if (claimed.compareAndSet(false, true)) {
            permits.release();
        } else if (stillRunning && !closed) {
            LOG.warn(
                    "The archive {} gave up after {} ms but its operation had already started and keeps its slot"
                            + " until it reaches the next cancellation check: {} of {} slots are free"
                            + " (max-concurrent-parses)",
                    what,
                    timeout,
                    permits.availablePermits(),
                    settings.maxConcurrentParses());
        }
    }

    /**
     * The exception for a task that failed. A {@code StackOverflowError} or an {@code OutOfMemoryError} is what a
     * hostile archive does to a parser: the worker thread has unwound, so it fails this call like any other limit.
     * Any other {@link Error} says the JVM or the installation is unsound and is rethrown as it is.
     */
    static RuntimeException failed(String what, Throwable cause) {
        if (cause instanceof ArchiveConnectorException operation) {
            return operation;
        }
        if (cause instanceof StackOverflowError || cause instanceof OutOfMemoryError) {
            String reason = cause instanceof StackOverflowError ? "ran out of stack" : "ran out of heap";
            return new ArchiveConnectorException(
                    "The archive %s %s: lower max-total-size or max-concurrent-parses".formatted(what, reason),
                    new ArchiveConnectorException.LibraryFailure(cause));
        }
        if (cause instanceof Error error) {
            throw error;
        }
        return ArchiveConnectorException.libraryFailure("The archive " + what + " failed", cause);
    }

    /** Stops an operation whose thread was interrupted (the parse timeout elapsed, or the service closed). */
    void checkInterrupted() {
        if (Thread.currentThread().isInterrupted()) {
            throw new ArchiveConnectorException(
                    closed
                            ? "The archive operation was cancelled because the archive service was closed"
                            : "The archive operation was cancelled (parse-timeout elapsed or the call was interrupted)");
        }
    }
}
