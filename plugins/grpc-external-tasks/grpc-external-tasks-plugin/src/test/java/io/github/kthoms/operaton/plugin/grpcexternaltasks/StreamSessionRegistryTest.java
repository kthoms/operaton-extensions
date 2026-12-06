/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.FetchAndLockRequest;
import io.grpc.Status;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Class guard for the stream registry: every way a fetch stream can end (server-side error, completion after
 * half-close, cancel by the client) removes it, so a failing client that reconnects in a loop cannot grow the
 * server's memory, and the waiting requests of an ended stream stop counting against the server-wide limit at once.
 */
class StreamSessionRegistryTest {

    private static void awaitNoOpenStreams(TestEngine env) {
        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(env.plugin.openStreams()).isZero());
    }

    @Test
    void streamsEndedByTheServerAreNotKeptForever() throws Exception {
        try (TestEngine env = TestEngine.start()) {
            for (int i = 0; i < 50; i++) {
                try (FetchStream stream = new FetchStream(env.async(TestEngine.WORKER_TOKEN))) {
                    stream.send(FetchAndLockRequest.newBuilder().build()); // empty worker_id
                    assertThat(stream.nextEnd().getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT);
                }
            }
            awaitNoOpenStreams(env);
        }
    }

    @Test
    void streamsCompletedAfterAHalfCloseAndCancelledStreamsAreRemoved() throws Exception {
        try (TestEngine env = TestEngine.start()) {
            try (FetchStream idle = new FetchStream(env.async(TestEngine.WORKER_TOKEN))) {
                idle.halfClose();
                assertThat(idle.nextEnd()).isEqualTo(Status.OK);
            }
            FetchStream waiting = new FetchStream(env.async(TestEngine.WORKER_TOKEN));
            waiting.send(FetchStream.request("w1", "charge", 30_000, 1).build());
            await().untilAsserted(() -> assertThat(env.plugin.openStreams()).isEqualTo(1));
            waiting.halfClose();
            env.startOrder(Map.of());
            assertThat(waiting.nextResponse().getTasksList()).hasSize(1);
            assertThat(waiting.nextEnd()).isEqualTo(Status.OK);
            FetchStream cancelled = new FetchStream(env.async(TestEngine.WORKER_TOKEN));
            cancelled.send(FetchStream.request("w1", "ship", 30_000, 1).build());
            await().untilAsserted(() -> assertThat(env.plugin.openStreams()).isEqualTo(1));
            cancelled.cancel();
            awaitNoOpenStreams(env);
        }
    }

    @Test
    void streamsFailedByALimitAreRemoved() throws Exception {
        try (TestEngine env = TestEngine.start(p -> p.setMaxPendingRequestsPerStream(1))) {
            try (FetchStream stream = new FetchStream(env.async(TestEngine.WORKER_TOKEN))) {
                FetchAndLockRequest request =
                        FetchStream.request("w1", "charge", 30_000, 1).build();
                stream.send(request);
                stream.send(request);
                assertThat(stream.nextEnd().getCode()).isEqualTo(Status.Code.RESOURCE_EXHAUSTED);
            }
            awaitNoOpenStreams(env);
            assertThat(env.plugin.pendingRequests()).isZero();
        }
    }

    @Test
    void theWaitingRequestsOfACancelledStreamStopCountingAtOnce() throws Exception {
        // no poll round runs for a minute: only the cancel itself can free the slots
        try (TestEngine env = TestEngine.start(p -> {
            p.setPollIntervalMillis(60_000);
            p.setMaxPendingRequests(4);
            p.setMaxPendingRequestsPerStream(4);
        })) {
            for (int round = 0; round < 3; round++) {
                List<FetchStream> streams = new ArrayList<>();
                FetchStream stream = new FetchStream(env.async(TestEngine.WORKER_TOKEN));
                streams.add(stream);
                for (int i = 0; i < 4; i++) {
                    stream.send(FetchStream.request("w1", "charge", 30_000, 1).build());
                }
                await().untilAsserted(
                                () -> assertThat(env.plugin.pendingRequests()).isEqualTo(4));
                stream.cancel();
                // the next client reconnects immediately and is not refused for the stale requests
                await().atMost(Duration.ofSeconds(2))
                        .untilAsserted(
                                () -> assertThat(env.plugin.pendingRequests()).isZero());
            }
        }
    }

    @Test
    void endingStreamsCostsNoEngineCommandAndNeverTriggersASweep() throws Exception {
        java.util.concurrent.atomic.AtomicInteger fetches = new java.util.concurrent.atomic.AtomicInteger();
        org.operaton.bpm.engine.impl.interceptor.CommandInterceptor counter =
                new org.operaton.bpm.engine.impl.interceptor.CommandInterceptor() {
                    @Override
                    public <T> T execute(org.operaton.bpm.engine.impl.interceptor.Command<T> command) {
                        if (command.getClass().getSimpleName().equals("FetchExternalTasksCmd")) {
                            fetches.incrementAndGet();
                        }
                        return next.execute(command);
                    }
                };
        try (TestEngine env = TestEngine.start(p -> p.setPollIntervalMillis(60_000), cfg -> {
            List<org.operaton.bpm.engine.impl.interceptor.CommandInterceptor> interceptors = new ArrayList<>();
            interceptors.add(counter);
            cfg.setCustomPreCommandInterceptorsTxRequired(interceptors);
        })) {
            FetchStream waiting = new FetchStream(env.async(TestEngine.WORKER_TOKEN));
            for (int i = 0; i < 3; i++) {
                waiting.send(FetchStream.request("w1", "charge", 30_000, 1).build());
            }
            await().untilAsserted(() -> assertThat(env.plugin.pendingRequests()).isEqualTo(3));
            // one immediate fetch per request, plus the look the dispatcher takes after each enqueue
            // (FetchDispatcher.submit wakes it), which runs asynchronously: take the baseline only once
            // the count has stopped moving, or those fetches would be blamed on the ended streams
            int afterWaiting = awaitStableCount(fetches);

            for (int i = 0; i < 30; i++) {
                try (FetchStream bad = new FetchStream(env.async(TestEngine.WORKER_TOKEN))) {
                    bad.send(FetchAndLockRequest.newBuilder().build());
                    assertThat(bad.nextEnd().getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT);
                }
            }
            Thread.sleep(500); // a sweep would have run by now
            awaitNoOpenStreamsExcept(env, 1);

            assertThat(fetches.get())
                    .as("fetch commands caused by 30 ended streams")
                    .isEqualTo(afterWaiting);
            assertThat(env.plugin.pendingRequests()).isEqualTo(3);
            waiting.cancel();
        }
    }

    /**
     * The count once it has not moved for a second (three equal reads 500 ms apart); no poll round runs, the
     * poll interval is a minute, so only the asynchronous looks after the enqueues can still move it.
     */
    private static int awaitStableCount(java.util.concurrent.atomic.AtomicInteger count) {
        int[] last = {-1};
        int[] equalReads = {0};
        await().atMost(Duration.ofSeconds(15))
                .pollInterval(Duration.ofMillis(500))
                .until(() -> {
                    int now = count.get();
                    equalReads[0] = now == last[0] ? equalReads[0] + 1 : 0;
                    last[0] = now;
                    return equalReads[0] >= 2;
                });
        return last[0];
    }

    private static void awaitNoOpenStreamsExcept(TestEngine env, int open) {
        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(env.plugin.openStreams()).isEqualTo(open));
    }
}
