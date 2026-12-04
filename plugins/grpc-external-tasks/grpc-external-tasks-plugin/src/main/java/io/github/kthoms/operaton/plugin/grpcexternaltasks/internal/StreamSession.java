/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks.internal;

import io.github.kthoms.operaton.plugin.grpcexternaltasks.AuthenticatedUser;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.FetchAndLockResponse;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.LockedTask;
import io.grpc.Status;
import io.grpc.stub.ServerCallStreamObserver;
import java.util.List;
import java.util.Optional;

/**
 * One FetchAndLock stream: its response observer (which is not thread-safe, so every use is under the
 * session's lock), the user it runs as, and the number of its requests that wait for tasks. The stream is
 * completed when the client has half-closed it and its last request is answered.
 */
final class StreamSession {

    private final ServerCallStreamObserver<FetchAndLockResponse> out;
    private final Optional<AuthenticatedUser> user;
    private final Object lock = new Object();
    private final Runnable onDone;

    private int waiting;
    private boolean halfClosed;
    private boolean done;

    /** @param onDone runs once, when the stream is over for whatever reason (completed, failed, cancelled) */
    StreamSession(
            ServerCallStreamObserver<FetchAndLockResponse> out, Optional<AuthenticatedUser> user, Runnable onDone) {
        this.out = out;
        this.user = user;
        this.onDone = onDone;
    }

    /** The single place that ends a session; the caller holds the lock. */
    private void markDone() {
        if (!done) {
            done = true;
            onDone.run();
        }
    }

    Optional<AuthenticatedUser> user() {
        return user;
    }

    /** Counts a new request; false when the stream already has {@code max} requests waiting or is done. */
    boolean tryAddRequest(int max) {
        synchronized (lock) {
            if (done || waiting >= max) {
                return false;
            }
            waiting++;
            return true;
        }
    }

    boolean isDone() {
        synchronized (lock) {
            return done || out.isCancelled();
        }
    }

    /**
     * Sends the tasks of an answered request and counts the request as answered. Returns false, and sends
     * nothing, when the stream is gone: the caller then unlocks the tasks.
     */
    boolean answer(List<LockedTask> tasks) {
        synchronized (lock) {
            if (done || out.isCancelled()) {
                markDone();
                return false;
            }
            out.onNext(FetchAndLockResponse.newBuilder().addAllTasks(tasks).build());
            waiting--;
            completeIfFinished();
            return true;
        }
    }

    /** Counts a request that ended without an answer (it failed before it waited). */
    void dropRequest() {
        synchronized (lock) {
            waiting--;
            completeIfFinished();
        }
    }

    void halfClose() {
        synchronized (lock) {
            halfClosed = true;
            completeIfFinished();
        }
    }

    /** The client went away. */
    void cancelled() {
        synchronized (lock) {
            markDone();
        }
    }

    /** Ends the stream with an error; later answers are refused. */
    void fail(Status status) {
        fail(status, null);
    }

    /** Ends the stream with an error and trailers (may be {@code null}). */
    void fail(Status status, io.grpc.Metadata trailers) {
        synchronized (lock) {
            if (done) {
                return;
            }
            markDone();
            if (!out.isCancelled()) {
                out.onError(trailers == null ? status.asRuntimeException() : status.asRuntimeException(trailers));
            }
        }
    }

    private void completeIfFinished() {
        if (halfClosed && waiting <= 0 && !done) {
            markDone();
            if (!out.isCancelled()) {
                out.onCompleted();
            }
        }
    }
}
