/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The overall time a call may take ({@code call-timeout}), covering the connection attempts (retries included), the
 * login and the transfer. The idle limit {@code operation-timeout} restarts with every byte, so a server that
 * trickles one byte per interval could hold a call (and an engine thread) forever; this deadline does not restart.
 *
 * <p>One watchdog task per deadline runs on one shared daemon thread (a daemon thread does not keep the JVM alive; it
 * holds the class loader of the connector until the JVM ends, as any static thread does) and is cancelled when the
 * deadline is cancelled, so nothing accumulates per call. At the deadline the <em>raw TCP sockets</em> that were
 * reported to it (control and data connections, also while a TLS handshake is still running) are closed, which fails
 * a blocked read or write at once. The TLS layer is never closed from the watchdog: its {@code close} waits for the
 * peer and for the write lock and could hold the shared thread, and with it the deadlines of every other call. A
 * failure while closing a socket is logged and does not stop the others.
 *
 * <p>A deadline can be shared by several sessions of one unit of work (the inbound poller bounds a whole poll with
 * one); whoever creates it cancels it.
 */
public final class CallDeadline {

    private static final Logger LOG = LoggerFactory.getLogger(CallDeadline.class);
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
    private final long endNanos;
    private final Set<Socket> sockets = ConcurrentHashMap.newKeySet();
    private final Set<ServerSocket> listeners = ConcurrentHashMap.newKeySet();
    private final ScheduledFuture<?> task;
    private volatile boolean expired;

    /** Starts the clock: the call has {@code limit} from now on. */
    public CallDeadline(Duration limit) {
        this.limit = limit;
        this.endNanos = System.nanoTime() + limit.toNanos();
        this.task = SCHEDULER.schedule(this::expire, limit.toNanos(), TimeUnit.NANOSECONDS);
    }

    /** The limit this deadline was created with. */
    public Duration limit() {
        return limit;
    }

    /** Whether the deadline has passed; the connections were closed. */
    public boolean expired() {
        return expired;
    }

    /** Expires the deadline now (tests). */
    void expireNowForTest() {
        expire();
    }

    /** Whether the watchdog was cancelled (the work ended in time). */
    boolean cancelled() {
        return task.isCancelled();
    }

    /** The time left, zero when the deadline has passed. */
    Duration remaining() {
        return expired ? Duration.ZERO : Duration.ofNanos(Math.max(0, endNanos - System.nanoTime()));
    }

    /** Stops the watchdog: the work finished in time. */
    public void cancel() {
        task.cancel(false);
        sockets.clear();
        listeners.clear();
    }

    /**
     * Reports a raw TCP socket that the deadline must close; closed at once if the deadline has passed. A socket that
     * a TLS layer sits on is reported with its raw socket, never the TLS one.
     */
    void track(Socket raw) {
        if (raw == null) {
            return;
        }
        sockets.removeIf(Socket::isClosed);
        sockets.add(raw);
        if (expired) {
            closeAll();
        }
    }

    /**
     * Reports the listening socket of an active-mode data connection: a server that never connects back must not hold
     * the call past the deadline either.
     */
    void track(ServerSocket listener) {
        listeners.removeIf(ServerSocket::isClosed);
        listeners.add(listener);
        if (expired) {
            closeAll();
        }
    }

    private void expire() {
        try {
            expired = true;
            closeAll();
        } catch (Throwable t) {
            // never let the shared thread die or stay silent about a failed abort
            LOG.warn(
                    "The call deadline could not close every connection ({})",
                    t.getClass().getName(),
                    t);
        }
    }

    private void closeAll() {
        for (ServerSocket listener : listeners) {
            try {
                listener.close();
            } catch (Throwable t) {
                LOG.warn(
                        "The call deadline could not close a listening socket ({})",
                        t.getClass().getName(),
                        t);
            }
        }
        for (Socket socket : sockets) {
            try {
                socket.close();
            } catch (Throwable t) {
                LOG.warn(
                        "The call deadline could not close a connection ({})",
                        t.getClass().getName(),
                        t);
            }
        }
    }
}
