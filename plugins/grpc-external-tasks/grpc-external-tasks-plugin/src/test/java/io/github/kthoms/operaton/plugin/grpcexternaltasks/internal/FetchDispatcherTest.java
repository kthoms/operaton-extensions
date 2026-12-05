/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.grpcexternaltasks.GrpcExternalTasksSettings;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.TestEngine;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.FetchAndLockRequest;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.FetchAndLockResponse;
import io.grpc.stub.ServerCallStreamObserver;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.variable.VariableMap;

/** The parts of the server that a transport cannot reach: a stream that vanishes between lock and delivery. */
class FetchDispatcherTest {

    static TestEngine env;
    static GrpcExternalTasksSettings settings;

    @BeforeAll
    static void start() {
        env = TestEngine.start();
        settings = env.plugin.settings();
    }

    @AfterAll
    static void stop() {
        env.close();
    }

    /** An observer that can be told it is cancelled and counts what is sent to it. */
    static final class FakeObserver extends ServerCallStreamObserver<FetchAndLockResponse> {
        final AtomicBoolean cancelled = new AtomicBoolean();
        final AtomicInteger sent = new AtomicInteger();

        @Override
        public boolean isCancelled() {
            return cancelled.get();
        }

        @Override
        public void setOnCancelHandler(Runnable onCancelHandler) {}

        @Override
        public void setCompression(String compression) {}

        @Override
        public boolean isReady() {
            return true;
        }

        @Override
        public void setOnReadyHandler(Runnable onReadyHandler) {}

        @Override
        public void request(int count) {}

        @Override
        public void setMessageCompression(boolean enable) {}

        @Override
        public void disableAutoInboundFlowControl() {}

        @Override
        public void onNext(FetchAndLockResponse value) {
            sent.incrementAndGet();
        }

        @Override
        public void onError(Throwable t) {}

        @Override
        public void onCompleted() {}
    }

    private static FetchAndLockRequest request() {
        return FetchAndLockRequest.newBuilder()
                .setWorkerId("w1")
                .setMaxTasks(1)
                .addTopic(FetchAndLockRequest.Topic.newBuilder()
                        .setTopicName("charge")
                        .setLockDuration(60_000))
                .build();
    }

    @Test
    void tasksLockedForAStreamThatIsGoneAreUnlockedAgain() {
        env.startOrder(Map.of());
        TaskFetcher fetcher = new TaskFetcher(
                env.engine,
                settings,
                new VariableConverter(env.engine.getProcessEngineConfiguration().getValueTypeResolver(), Set.of()));
        FetchDispatcher dispatcher = new FetchDispatcher(fetcher, settings);
        try {
            FakeObserver observer = new FakeObserver();
            observer.cancelled.set(true); // the client left while the fetch was running
            StreamSession session = new StreamSession(observer, Optional.empty(), () -> {});

            dispatcher.submit(session, request());

            assertThat(observer.sent).hasValue(0);
            assertThat(env.engine
                            .getExternalTaskService()
                            .createExternalTaskQuery()
                            .locked()
                            .count())
                    .isZero();
            assertThat(dispatcher.pendingRequests()).isZero();
        } finally {
            dispatcher.close();
            env.engine
                    .getRuntimeService()
                    .createProcessInstanceQuery()
                    .list()
                    .forEach(i -> env.engine.getRuntimeService().deleteProcessInstance(i.getId(), "test"));
        }
    }

    @Test
    void aTaskWhoseVariablesCannotBeSentGetsAnIncidentInsteadOfBeingLockedAgainAndAgain() {
        var instance = env.startOrder(Map.of("odd", "x"));
        VariableConverter failing =
                new VariableConverter(env.engine.getProcessEngineConfiguration().getValueTypeResolver(), Set.of()) {
                    @Override
                    public Map<String, io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.TypedValue> toMessages(
                            VariableMap variables) {
                        throw new VariableEncodingException("odd", new IllegalStateException("secret-value"));
                    }
                };
        TaskFetcher fetcher = new TaskFetcher(env.engine, settings, failing);

        var tasks = fetcher.fetch(request(), Optional.empty());

        assertThat(tasks).isEmpty();
        var incidents = env.engine
                .getRuntimeService()
                .createIncidentQuery()
                .processInstanceId(instance.getId())
                .list();
        assertThat(incidents).hasSize(1);
        assertThat(incidents.get(0).getIncidentMessage())
                .contains("variable 'odd' cannot be sent over gRPC")
                .doesNotContain("secret-value");
        env.engine.getRuntimeService().deleteProcessInstance(instance.getId(), "test");
    }

    @Test
    void whenTheConversionOfABatchFailsEveryLockedTaskOfTheBatchIsUnlockedAgain() {
        env.startOrder(Map.of());
        env.startOrder(Map.of());
        int[] calls = new int[1];
        VariableConverter failing =
                new VariableConverter(env.engine.getProcessEngineConfiguration().getValueTypeResolver(), Set.of()) {
                    @Override
                    public Map<String, io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.TypedValue> toMessages(
                            VariableMap variables) {
                        if (++calls[0] == 2) {
                            throw new IllegalStateException("the second task cannot be converted");
                        }
                        return Map.of();
                    }
                };
        TaskFetcher fetcher = new TaskFetcher(env.engine, settings, failing);
        FetchAndLockRequest twoTasks = request().toBuilder().setMaxTasks(2).build();

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> fetcher.fetch(twoTasks, Optional.empty()))
                .isInstanceOf(IllegalStateException.class);

        assertThat(env.engine
                        .getExternalTaskService()
                        .createExternalTaskQuery()
                        .locked()
                        .count())
                .as("the first task was converted but never delivered, the second failed: both are free again")
                .isZero();
        env.engine
                .getRuntimeService()
                .createProcessInstanceQuery()
                .list()
                .forEach(i -> env.engine.getRuntimeService().deleteProcessInstance(i.getId(), "test"));
    }
}
