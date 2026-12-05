/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks.internal;

import io.github.kthoms.operaton.plugin.grpcexternaltasks.GrpcExternalTasksSettings;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.FetchAndLockRequest;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.LockedTask;
import io.grpc.Status;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import org.operaton.bpm.engine.impl.ProcessEngineImpl;
import org.operaton.bpm.engine.impl.util.SingleConsumerCondition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Long polling for the fetch streams. A request that finds no task waits here, in memory: it holds no
 * engine database connection and no thread. One dispatcher thread sleeps until the engine signals that an
 * external task was created ({@code ProcessEngineImpl.EXT_TASK_CONDITIONS}, the same signal the REST API's
 * long polling uses), until this server unlocked or failed a task, or until the poll interval is over (a
 * lock that expired or a retry timeout that elapsed send no signal). It then lets a bounded pool of worker
 * threads try the waiting requests, oldest first, each as the user of its stream.
 */
final class FetchDispatcher implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(FetchDispatcher.class);

    private final class Pending {
        final StreamSession session;
        final FetchAndLockRequest request;
        /** Set from the moment an attempt is queued until it has finished. */
        final AtomicBoolean queued = new AtomicBoolean();

        Pending(StreamSession session, FetchAndLockRequest request) {
            this.session = session;
            this.request = request;
        }
    }

    private final TaskFetcher fetcher;
    private final GrpcExternalTasksSettings settings;
    private final ConcurrentLinkedDeque<Pending> pending = new ConcurrentLinkedDeque<>();
    private final AtomicInteger pendingCount = new AtomicInteger();
    private final ThreadPoolExecutor workers;
    private final Thread thread;
    private final SingleConsumerCondition condition;
    private volatile boolean running = true;

    FetchDispatcher(TaskFetcher fetcher, GrpcExternalTasksSettings settings) {
        this.fetcher = fetcher;
        this.settings = settings;
        this.workers = new ThreadPoolExecutor(
                settings.workerThreads(),
                settings.workerThreads(),
                30,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(),
                namedDaemonThreads("operaton-grpc-fetch-"));
        this.workers.allowCoreThreadTimeOut(true);
        this.thread = new Thread(this::loop, "operaton-grpc-fetch-dispatcher");
        this.thread.setDaemon(true);
        this.condition = new SingleConsumerCondition(thread);
        ProcessEngineImpl.EXT_TASK_CONDITIONS.addConsumer(condition);
        this.thread.start();
    }

    /**
     * Tries the request at once, on the calling thread; with no task it waits for one.
     *
     * @throws RequestException RESOURCE_EXHAUSTED when too many requests wait
     */
    void submit(StreamSession session, FetchAndLockRequest request) {
        if (!session.tryAddRequest(settings.maxPendingRequestsPerStream())) {
            throw new RequestException(
                    Status.Code.RESOURCE_EXHAUSTED,
                    "this stream already has " + settings.maxPendingRequestsPerStream()
                            + " requests waiting for tasks (max-pending-requests-per-stream)");
        }
        if (pendingCount.incrementAndGet() > settings.maxPendingRequests()) {
            pendingCount.decrementAndGet();
            session.dropRequest();
            throw new RequestException(
                    Status.Code.RESOURCE_EXHAUSTED,
                    "the server has " + settings.maxPendingRequests()
                            + " requests waiting for tasks (max-pending-requests)",
                    true);
        }
        Pending entry = new Pending(session, request);
        try {
            if (tryAnswer(entry)) {
                pendingCount.decrementAndGet();
                return;
            }
            pending.addLast(entry);
            // a task may have been created between our fetch and the enqueue: look once more
            wake();
        } catch (RuntimeException e) {
            pendingCount.decrementAndGet();
            session.dropRequest();
            throw e;
        }
    }

    /**
     * Forgets the waiting requests of a stream that is over, without a sweep: they stop counting against
     * {@code max-pending-requests} at once and cost no engine command.
     */
    void drop(StreamSession session) {
        for (Pending p : pending) {
            if (p.session == session && pending.remove(p)) {
                pendingCount.decrementAndGet();
            }
        }
    }

    /** Lets the waiting requests look for tasks now. */
    void wake() {
        LockSupport.unpark(thread);
    }

    /** Fails every waiting request and stops the threads. */
    @Override
    public void close() {
        running = false;
        ProcessEngineImpl.EXT_TASK_CONDITIONS.removeConsumer(condition);
        wake();
        workers.shutdown();
        Pending p;
        while ((p = pending.pollFirst()) != null) {
            pendingCount.decrementAndGet();
            p.session.fail(Status.UNAVAILABLE.withDescription("the server is shutting down"));
        }
        try {
            thread.join(settings.shutdownTimeoutMillis());
            if (!workers.awaitTermination(settings.shutdownTimeoutMillis(), TimeUnit.MILLISECONDS)) {
                workers.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            workers.shutdownNow();
        }
    }

    int pendingRequests() {
        return pendingCount.get();
    }

    private void loop() {
        while (running) {
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(settings.pollIntervalMillis()));
            if (!running) {
                return;
            }
            for (Pending p : pending) {
                if (p.queued.compareAndSet(false, true)) {
                    try {
                        workers.execute(() -> attempt(p));
                    } catch (RejectedExecutionException e) {
                        return; // closing
                    }
                }
            }
        }
    }

    private void attempt(Pending p) {
        try {
            if (p.session.isDone()) {
                if (pending.remove(p)) {
                    pendingCount.decrementAndGet();
                }
                return;
            }
            try {
                if (tryAnswer(p) && pending.remove(p)) {
                    pendingCount.decrementAndGet();
                }
            } catch (RuntimeException e) {
                if (pending.remove(p)) {
                    pendingCount.decrementAndGet();
                }
                p.session.fail(StatusMapper.toStatus("FetchAndLock", e));
            }
        } finally {
            p.queued.set(false); // one attempt per request at a time
        }
    }

    /** Fetches for the request; true when it was answered (and, for the immediate try, is therefore done). */
    private boolean tryAnswer(Pending p) {
        List<LockedTask> tasks = fetcher.fetch(p.request, p.session.user());
        if (tasks.isEmpty()) {
            return false;
        }
        if (!p.session.answer(tasks)) {
            fetcher.unlock(tasks.stream().map(LockedTask::getId).toList(), p.session.user());
            wake();
        } else {
            LOG.debug("locked {} task(s) for a waiting request", tasks.size());
        }
        return true;
    }

    private static java.util.concurrent.ThreadFactory namedDaemonThreads(String prefix) {
        AtomicInteger n = new AtomicInteger();
        return runnable -> {
            Thread t = new Thread(runnable, prefix + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        };
    }
}
