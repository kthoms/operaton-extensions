/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import java.net.Socket;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * The overall time a call may take ({@code call-timeout}). The idle limit {@code operation-timeout} restarts with
 * every byte, so a server that trickles one byte per interval could hold a call (and an engine thread) forever;
 * this deadline does not restart. One watchdog task is scheduled per session on one shared daemon thread and is
 * cancelled when the session closes, so nothing accumulates per call. At the deadline the connections of the
 * session (control and data) are closed, which fails the blocked read, and the session is marked expired.
 */
final class CallDeadline {

    private static final ScheduledThreadPoolExecutor SCHEDULER = scheduler();

    private static ScheduledThreadPoolExecutor scheduler() {
        ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1, runnable -> {
            Thread thread = new Thread(runnable, "ftp-call-deadline");
            thread.setDaemon(true);
            return thread;
        });
        executor.setRemoveOnCancelPolicy(true);
        return executor;
    }

    private final Duration limit;
    private final Set<Socket> dataSockets = ConcurrentHashMap.newKeySet();
    private final ScheduledFuture<?> task;
    private volatile boolean expired;

    /** @param abort closes the control connection; runs on the watchdog thread at the deadline */
    CallDeadline(Duration limit, Runnable abort) {
        this.limit = limit;
        this.task = SCHEDULER.schedule(
                () -> {
                    expired = true;
                    abort.run();
                    closeDataSockets();
                },
                limit.toMillis(),
                TimeUnit.MILLISECONDS);
    }

    Duration limit() {
        return limit;
    }

    boolean expired() {
        return expired;
    }

    /** Remembers a data connection so that the deadline can close it; closed at once if the deadline has passed. */
    void track(Socket socket) {
        dataSockets.add(socket);
        if (expired) {
            closeDataSockets();
        }
    }

    private void closeDataSockets() {
        for (Socket socket : dataSockets) {
            try {
                socket.close();
            } catch (java.io.IOException e) {
                // the connection is being torn down on purpose; nothing is left to report
                dataSockets.remove(socket);
            }
        }
    }

    /** Called when the session closes: the watchdog is not needed any more. */
    void cancel() {
        task.cancel(false);
        dataSockets.clear();
    }
}
