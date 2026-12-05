/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks;

import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.ExternalTaskServiceGrpc;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.FetchAndLockRequest;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.FetchAndLockResponse;
import io.grpc.Status;
import io.grpc.stub.ClientCallStreamObserver;
import io.grpc.stub.ClientResponseObserver;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** A fetch stream of a test: sends requests and collects the responses and the end of the stream. */
final class FetchStream implements AutoCloseable {

    /** The stream ended: with {@code status} (OK for completed). */
    record Ended(Status status) {}

    final BlockingQueue<Object> events = new LinkedBlockingQueue<>();
    private final ClientCallStreamObserver<FetchAndLockRequest> requests;

    FetchStream(ExternalTaskServiceGrpc.ExternalTaskServiceStub stub) {
        ClientCallStreamObserver<FetchAndLockRequest>[] holder = new ClientCallStreamObserver[1];
        stub.fetchAndLock(new ClientResponseObserver<FetchAndLockRequest, FetchAndLockResponse>() {
            @Override
            public void beforeStart(ClientCallStreamObserver<FetchAndLockRequest> stream) {
                holder[0] = stream;
            }

            @Override
            public void onNext(FetchAndLockResponse value) {
                events.add(value);
            }

            @Override
            public void onError(Throwable t) {
                events.add(new Ended(Status.fromThrowable(t)));
            }

            @Override
            public void onCompleted() {
                events.add(new Ended(Status.OK));
            }
        });
        requests = holder[0];
    }

    static FetchAndLockRequest.Builder request(String workerId, String topic, long lockMillis, int maxTasks) {
        return FetchAndLockRequest.newBuilder()
                .setWorkerId(workerId)
                .setMaxTasks(maxTasks)
                .addTopic(FetchAndLockRequest.Topic.newBuilder()
                        .setTopicName(topic)
                        .setLockDuration(lockMillis));
    }

    void send(FetchAndLockRequest request) {
        requests.onNext(request);
    }

    void halfClose() {
        requests.onCompleted();
    }

    void cancel() {
        requests.cancel("test", null);
    }

    /** The next event within five seconds: a response or the end of the stream. */
    Object next() throws InterruptedException {
        return next(5000);
    }

    Object next(long millis) throws InterruptedException {
        Object event = events.poll(millis, TimeUnit.MILLISECONDS);
        if (event == null) {
            throw new AssertionError("no event within " + millis + " ms");
        }
        return event;
    }

    FetchAndLockResponse nextResponse() throws InterruptedException {
        Object event = next();
        if (event instanceof FetchAndLockResponse response) {
            return response;
        }
        throw new AssertionError("expected a response but got " + event);
    }

    Status nextEnd() throws InterruptedException {
        Object event = next();
        if (event instanceof Ended ended) {
            return ended.status();
        }
        throw new AssertionError("expected the end of the stream but got " + event);
    }

    @Override
    public void close() {
        requests.cancel("closed", null);
    }
}
