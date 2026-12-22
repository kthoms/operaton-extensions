/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.plugin.grpcexternaltasks.client.ExternalTask;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.client.ExternalTaskClient;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.client.ExternalTaskClientException;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.client.TaskResult;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.client.Variable;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.internal.WireValues;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.CompleteRequest;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.CompleteResponse;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.ExternalTaskServiceGrpc;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.FetchAndLockRequest;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.FetchAndLockResponse;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.LockedTask;
import io.grpc.Server;
import io.grpc.ServerBuilder;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import java.time.Duration;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/** The Java client against the real server (Netty, plaintext on loopback) and against a scripted fake. */
class ExternalTaskClientTest {

    private static TestEngine start() {
        return TestEngine.start(p -> p.setAutoStart(true));
    }

    private static ExternalTaskClient.Builder client(TestEngine env) {
        return ExternalTaskClient.builder()
                .target("127.0.0.1:" + env.plugin.getPort())
                .plaintext()
                .bearerToken(TestEngine.WORKER_TOKEN)
                .workerId("w1")
                .retryTimeout(Duration.ofMillis(100));
    }

    private static long finished(TestEngine env, ProcessInstance instance, String activity) {
        return env.engine
                .getHistoryService()
                .createHistoricActivityInstanceQuery()
                .processInstanceId(instance.getId())
                .activityId(activity)
                .finished()
                .count();
    }

    @Test
    void handlersCompleteTheOrderProcessEndToEndOnTheirOwnThreads() {
        try (TestEngine env = start();
                ExternalTaskClient client = client(env).build()) {
            AtomicReference<String> chargeThread = new AtomicReference<>();
            client.subscribe("charge", Duration.ofSeconds(30), (task, context) -> {
                chargeThread.set(Thread.currentThread().getName());
                return TaskResult.complete(Map.of(
                        "receipt",
                        "r-" + task.value("orderId"),
                        "paidAt",
                        new Date(1_700_000_000_000L),
                        "metadata",
                        Variable.json("{\"ok\":true}")));
            });
            client.subscribe("ship", Duration.ofSeconds(30), (task, context) -> {
                assertThat(task.value("receipt")).isEqualTo("r-o-1");
                assertThat(task.variable("metadata"))
                        .get()
                        .extracting(Variable::type)
                        .isEqualTo("Json");
                return TaskResult.complete(Map.of("tracking", 42L));
            });

            ProcessInstance instance = env.startOrder(Map.of("orderId", "o-1"));

            await().atMost(Duration.ofSeconds(10))
                    .untilAsserted(
                            () -> assertThat(finished(env, instance, "shipped")).isEqualTo(1));
            assertThat(chargeThread.get()).startsWith("operaton-grpc-handler-");
            assertThat(env.engine
                            .getHistoryService()
                            .createHistoricVariableInstanceQuery()
                            .processInstanceId(instance.getId())
                            .variableName("tracking")
                            .singleResult()
                            .getValue())
                    .isEqualTo(42L);
        }
    }

    @Test
    void aBpmnErrorResultIsCaughtByTheProcess() {
        try (TestEngine env = start();
                ExternalTaskClient client = client(env).build()) {
            client.subscribe(
                    "charge",
                    Duration.ofSeconds(30),
                    (task, context) ->
                            new TaskResult.BpmnError("PAYMENT_DECLINED", "declined", Map.of("reason", "no funds")));
            ProcessInstance instance = env.startOrder(Map.of());

            await().atMost(Duration.ofSeconds(10))
                    .untilAsserted(() ->
                            assertThat(finished(env, instance, "declined")).isEqualTo(1));
        }
    }

    @Test
    void aHandlerThatThrowsFailsTheTaskWithItsClassNameOnlyAndRunsOutOfRetries() {
        try (TestEngine env = start();
                ExternalTaskClient client = client(env).defaultRetries(2).build()) {
            AtomicInteger calls = new AtomicInteger();
            client.subscribe("charge", Duration.ofSeconds(30), (task, context) -> {
                calls.incrementAndGet();
                throw new IllegalStateException("card number 4111-secret failed");
            });
            ProcessInstance instance = env.startOrder(Map.of());

            await().atMost(Duration.ofSeconds(15))
                    .untilAsserted(() -> assertThat(env.engine
                                    .getRuntimeService()
                                    .createIncidentQuery()
                                    .processInstanceId(instance.getId())
                                    .count())
                            .isEqualTo(1));

            assertThat(calls).hasValue(3); // retries 2, 1, 0
            assertThat(env.engine
                            .getRuntimeService()
                            .createIncidentQuery()
                            .processInstanceId(instance.getId())
                            .singleResult()
                            .getIncidentMessage())
                    .isEqualTo("java.lang.IllegalStateException")
                    .doesNotContain("4111");
        }
    }

    @Test
    void aHandlerThatReturnsNothingFailsTheTask() {
        try (TestEngine env = start();
                ExternalTaskClient client = client(env).defaultRetries(1).build()) {
            client.subscribe("charge", Duration.ofSeconds(30), (task, context) -> null);
            ProcessInstance instance = env.startOrder(Map.of());

            await().atMost(Duration.ofSeconds(10))
                    .untilAsserted(() -> assertThat(env.engine
                                    .getRuntimeService()
                                    .createIncidentQuery()
                                    .processInstanceId(instance.getId())
                                    .list())
                            .extracting(Incident::getIncidentMessage)
                            .containsExactly("the handler returned no result"));
        }
    }

    @Test
    void atMostMaxConcurrentTasksRunAtOnceAndTheRestFollowAsCapacityFrees() throws Exception {
        try (TestEngine env = start();
                ExternalTaskClient client = client(env).maxConcurrentTasks(2).build()) {
            for (int i = 0; i < 5; i++) {
                env.startOrder(Map.of());
            }
            AtomicInteger running = new AtomicInteger();
            AtomicInteger peak = new AtomicInteger();
            AtomicInteger done = new AtomicInteger();
            client.subscribe("charge", Duration.ofSeconds(30), (task, context) -> {
                peak.accumulateAndGet(running.incrementAndGet(), Math::max);
                Thread.sleep(150);
                running.decrementAndGet();
                done.incrementAndGet();
                return TaskResult.complete();
            });

            await().atMost(Duration.ofSeconds(15))
                    .untilAsserted(() -> assertThat(done).hasValue(5));

            assertThat(peak.get()).isEqualTo(2);
        }
    }

    @Test
    void theContextExtendsTheLockAndReadsBinaryVariables() {
        try (TestEngine env = start();
                ExternalTaskClient client = client(env).build()) {
            ProcessInstance instance = env.startOrder(Map.of());
            String execution = env.engine
                    .getExternalTaskService()
                    .createExternalTaskQuery()
                    .singleResult()
                    .getExecutionId();
            env.engine.getRuntimeService().setVariableLocal(execution, "blob", new byte[] {1, 2, 3});
            AtomicReference<byte[]> blob = new AtomicReference<>();
            AtomicReference<ExternalTask> seen = new AtomicReference<>();
            client.subscribe("charge", Duration.ofSeconds(30), (task, context) -> {
                context.extendLock(Duration.ofMinutes(5));
                blob.set(context.binaryVariable("blob"));
                seen.set(task);
                return TaskResult.complete();
            });

            await().atMost(Duration.ofSeconds(10))
                    .untilAsserted(() -> assertThat(blob.get()).isNotNull());

            assertThat(blob.get()).containsExactly(1, 2, 3);
            assertThat(seen.get().processInstanceId()).isEqualTo(instance.getId());
            assertThat(seen.get().toString()).doesNotContain("secret");
        }
    }

    @Test
    void aRefusedSubscriptionIsReportedAndNotRetried() throws Exception {
        try (TestEngine env = start()) {
            AtomicReference<Throwable> reported = new AtomicReference<>();
            Consumer<Throwable> listener = reported::set;
            try (ExternalTaskClient client = client(env)
                    .bearerToken("a-wrong-token-0123456789")
                    .errorListener(listener)
                    .build()) {
                client.subscribe("charge", Duration.ofSeconds(30), (task, context) -> TaskResult.complete());

                await().atMost(Duration.ofSeconds(5))
                        .untilAsserted(() -> assertThat(reported.get()).isNotNull());

                assertThat(reported.get())
                        .isInstanceOfSatisfying(
                                ExternalTaskClientException.class,
                                e -> assertThat(e.code()).isEqualTo(Status.Code.UNAUTHENTICATED));
            }
        }
    }

    @Test
    void closingTheClientStopsFetching() throws Exception {
        try (TestEngine env = start()) {
            ExternalTaskClient client = client(env).build();
            client.subscribe("charge", Duration.ofSeconds(30), (task, context) -> TaskResult.complete());
            await().atMost(Duration.ofSeconds(5))
                    .untilAsserted(
                            () -> assertThat(env.plugin.pendingRequests()).isEqualTo(1));

            client.close();
            client.close(); // idempotent

            await().atMost(Duration.ofSeconds(5))
                    .untilAsserted(
                            () -> assertThat(env.plugin.pendingRequests()).isZero());
            env.startOrder(Map.of());
            Thread.sleep(500);
            assertThat(env.engine
                            .getExternalTaskService()
                            .createExternalTaskQuery()
                            .locked()
                            .count())
                    .isZero();
            assertThatThrownBy(() -> client.subscribe("charge", Duration.ofSeconds(1), (t, c) -> TaskResult.complete()))
                    .isInstanceOf(IllegalStateException.class);
        }
    }

    /** A scripted server: the first fetch stream breaks with UNAVAILABLE, the second delivers one task. */
    @Test
    void aBrokenStreamIsReopenedAndTheTaskIsHandled() throws Exception {
        AtomicInteger streams = new AtomicInteger();
        java.util.concurrent.atomic.AtomicBoolean delivered = new java.util.concurrent.atomic.AtomicBoolean();
        CopyOnWriteArrayList<String> completed = new CopyOnWriteArrayList<>();
        CopyOnWriteArrayList<FetchAndLockRequest> requests = new CopyOnWriteArrayList<>();
        ExternalTaskServiceGrpc.ExternalTaskServiceImplBase fake =
                new ExternalTaskServiceGrpc.ExternalTaskServiceImplBase() {
                    @Override
                    public StreamObserver<FetchAndLockRequest> fetchAndLock(StreamObserver<FetchAndLockResponse> out) {
                        int n = streams.incrementAndGet();
                        return new StreamObserver<>() {
                            @Override
                            public void onNext(FetchAndLockRequest request) {
                                requests.add(request);
                                if (n == 1) {
                                    out.onError(Status.UNAVAILABLE.asRuntimeException());
                                } else if (delivered.compareAndSet(false, true)) {
                                    out.onNext(FetchAndLockResponse.newBuilder()
                                            .addTasks(LockedTask.newBuilder()
                                                    .setId("t-1")
                                                    .setTopicName("charge")
                                                    .putVariables(
                                                            "n",
                                                            io.github.kthoms.operaton.plugin.grpcexternaltasks.proto
                                                                    .TypedValue.newBuilder()
                                                                    .setType("Long")
                                                                    .setValue(WireValues.pack(7L))
                                                                    .build()))
                                            .build());
                                }
                            }

                            @Override
                            public void onError(Throwable t) {}

                            @Override
                            public void onCompleted() {}
                        };
                    }

                    @Override
                    public void complete(CompleteRequest request, StreamObserver<CompleteResponse> out) {
                        completed.add(request.getId() + ":" + request.getWorkerId());
                        out.onNext(CompleteResponse.getDefaultInstance());
                        out.onCompleted();
                    }
                };
        Server server = ServerBuilder.forPort(0).addService(fake).build().start();
        try (ExternalTaskClient client = ExternalTaskClient.builder()
                .target("127.0.0.1:" + server.getPort())
                .plaintext()
                .workerId("w-fake")
                .build()) {
            client.subscribe(
                    io.github.kthoms.operaton.plugin.grpcexternaltasks.client.TopicSubscription.Spec.of(
                                    "charge", Duration.ofSeconds(5))
                            .withVariables("n"),
                    (task, context) -> {
                        assertThat(task.value("n")).isEqualTo(7L);
                        return TaskResult.complete();
                    });

            await().atMost(Duration.ofSeconds(10))
                    .untilAsserted(() -> assertThat(completed).containsExactly("t-1:w-fake"));

            assertThat(streams).hasValue(2);
            assertThat(requests.size()).isGreaterThanOrEqualTo(2);
            assertThat(requests.get(1).getMaxTasks()).isEqualTo(10);
            assertThat(requests.get(1).getTopic(0).getVariablesList()).containsExactly("n");
            assertThat(requests.get(1).getWorkerId()).isEqualTo("w-fake");
        } finally {
            server.shutdownNow();
        }
    }

    @Test
    void theBuilderRefusesAnInvalidConfiguration() {
        ExternalTaskClient.Builder valid =
                ExternalTaskClient.builder().target("localhost:1").plaintext();
        assertThat(List.<Runnable>of(
                        () -> ExternalTaskClient.builder().plaintext().build(),
                        () -> ExternalTaskClient.builder().target("localhost:1").build(),
                        () -> ExternalTaskClient.builder()
                                .target("localhost:1")
                                .plaintext()
                                .tls(io.github.kthoms.operaton.plugin.grpcexternaltasks.client.ClientTls.jvmTrust())
                                .build(),
                        () -> valid.workerId(" ").build(),
                        () -> ExternalTaskClient.builder()
                                .target("x:1")
                                .plaintext()
                                .bearerToken(" ")
                                .build(),
                        () -> ExternalTaskClient.builder()
                                .target("x:1")
                                .plaintext()
                                .maxConcurrentTasks(0)
                                .build(),
                        () -> ExternalTaskClient.builder()
                                .target("x:1")
                                .plaintext()
                                .maxConcurrentTasks(10_001)
                                .build(),
                        () -> ExternalTaskClient.builder()
                                .target("x:1")
                                .plaintext()
                                .defaultRetries(0)
                                .build(),
                        () -> ExternalTaskClient.builder()
                                .target("x:1")
                                .plaintext()
                                .maxInboundMessageBytes(0)
                                .build(),
                        () -> ExternalTaskClient.builder()
                                .target("x:1")
                                .plaintext()
                                .callTimeout(Duration.ZERO)
                                .build(),
                        () -> ExternalTaskClient.builder()
                                .target("x:1")
                                .plaintext()
                                .retryTimeout(Duration.ofMillis(-1))
                                .build(),
                        () -> ExternalTaskClient.builder()
                                .target("x:1")
                                .plaintext()
                                .shutdownTimeout(Duration.ZERO)
                                .build()))
                .allSatisfy(call -> assertThatThrownBy(call::run).isInstanceOf(IllegalArgumentException.class));
    }

    @Test
    void variablesKnowTheirTypeAndNeverPrintTheirValue() {
        assertThat(Variable.of("a").type()).isEqualTo("String");
        assertThat(Variable.of(1).type()).isEqualTo("Integer");
        assertThat(Variable.of(1L).type()).isEqualTo("Long");
        assertThat(Variable.of((short) 1).type()).isEqualTo("Short");
        assertThat(Variable.of(1.5f))
                .extracting(Variable::type, Variable::value)
                .containsExactly("Double", 1.5d);
        assertThat(Variable.of(true).type()).isEqualTo("Boolean");
        assertThat(Variable.of(new Date()).type()).isEqualTo("Date");
        assertThat(Variable.of(new byte[0]).type()).isEqualTo("Bytes");
        assertThat(Variable.of(null).type()).isEqualTo("Null");
        Variable json = Variable.json("{}");
        assertThat(Variable.of(json)).isSameAs(json);
        assertThat(Variable.file("a.txt", "text/plain", new byte[] {1}).valueInfo())
                .containsEntry("filename", "a.txt")
                .containsEntry("mimetype", "text/plain");
        assertThat(Variable.object("[1]", "java.util.ArrayList", "application/json")
                        .valueInfo())
                .containsEntry("objectTypeName", "java.util.ArrayList");
        assertThatThrownBy(() -> Variable.of(new StringBuilder("secret-text")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageNotContaining("secret-text");
        assertThat(Variable.of("secret-text").toString()).doesNotContain("secret-text");
    }

    @Test
    void theResultTypesRefuseInvalidValues() {
        assertThatThrownBy(() -> new TaskResult.Failure("m", null, -1, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TaskResult.Failure("m", null, 0, -1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TaskResult.bpmnError("", "m")).isInstanceOf(IllegalArgumentException.class);
        assertThat(TaskResult.complete()).isEqualTo(new TaskResult.Complete(Map.of(), Map.of()));
    }

    /** A scripted server that ends every fetch stream with the given status (and trailers). */
    private static Server refusing(Status status, io.grpc.Metadata trailers, AtomicInteger streams) throws Exception {
        return ServerBuilder.forPort(0)
                .addService(new ExternalTaskServiceGrpc.ExternalTaskServiceImplBase() {
                    @Override
                    public StreamObserver<FetchAndLockRequest> fetchAndLock(StreamObserver<FetchAndLockResponse> out) {
                        streams.incrementAndGet();
                        return new StreamObserver<>() {
                            @Override
                            public void onNext(FetchAndLockRequest request) {
                                out.onError(status.asRuntimeException(trailers));
                            }

                            @Override
                            public void onError(Throwable t) {}

                            @Override
                            public void onCompleted() {}
                        };
                    }
                })
                .build()
                .start();
    }

    @Test
    void everyStatusTheClientTreatsAsFinalEndsTheSubscriptionAndOthersAreRetried() throws Exception {
        List<Status.Code> fatal = List.of(
                Status.Code.UNAUTHENTICATED,
                Status.Code.PERMISSION_DENIED,
                Status.Code.INVALID_ARGUMENT,
                Status.Code.UNIMPLEMENTED,
                Status.Code.FAILED_PRECONDITION,
                Status.Code.OUT_OF_RANGE,
                Status.Code.RESOURCE_EXHAUSTED);
        for (Status.Code code : Status.Code.values()) {
            if (code == Status.Code.OK) {
                continue;
            }
            AtomicInteger streams = new AtomicInteger();
            AtomicReference<Throwable> reported = new AtomicReference<>();
            Server server = refusing(Status.fromCode(code), null, streams);
            try (ExternalTaskClient client = ExternalTaskClient.builder()
                    .target("127.0.0.1:" + server.getPort())
                    .plaintext()
                    .errorListener(reported::set)
                    .build()) {
                client.subscribe("charge", Duration.ofSeconds(5), (task, context) -> TaskResult.complete());
                if (fatal.contains(code)) {
                    await().atMost(Duration.ofSeconds(5))
                            .untilAsserted(() -> assertThat(reported.get()).isNotNull());
                    assertThat(streams).as(code.name()).hasValue(1);
                } else {
                    await().atMost(Duration.ofSeconds(5))
                            .untilAsserted(() ->
                                    assertThat(streams.get()).as(code.name()).isGreaterThanOrEqualTo(2));
                    assertThat(reported.get()).as(code.name()).isNull();
                }
            } finally {
                server.shutdownNow();
            }
        }
    }

    @Test
    void aResourceExhaustedWithTheRetryLaterTrailerIsRetriedAndOneWithoutItIsFinal() throws Exception {
        io.grpc.Metadata later = new io.grpc.Metadata();
        later.put(io.github.kthoms.operaton.plugin.grpcexternaltasks.internal.Trailers.RETRY_LATER, "later");
        AtomicInteger retried = new AtomicInteger();
        AtomicReference<Throwable> reportedLater = new AtomicReference<>();
        Server withTrailer = refusing(Status.RESOURCE_EXHAUSTED, later, retried);
        try (ExternalTaskClient client = ExternalTaskClient.builder()
                .target("127.0.0.1:" + withTrailer.getPort())
                .plaintext()
                .errorListener(reportedLater::set)
                .build()) {
            client.subscribe("charge", Duration.ofSeconds(5), (task, context) -> TaskResult.complete());
            await().atMost(Duration.ofSeconds(5))
                    .untilAsserted(() -> assertThat(retried.get()).isGreaterThanOrEqualTo(2));
            assertThat(reportedLater.get()).isNull();
        } finally {
            withTrailer.shutdownNow();
        }
    }

    @Test
    void aWorkerRefusedByTheServerWideLimitGetsItsTasksOnceCapacityIsFree() throws Exception {
        try (TestEngine env = TestEngine.start(p -> {
            p.setAutoStart(true);
            p.setMaxPendingRequests(1);
            p.setMaxPendingRequestsPerStream(1);
        })) {
            AtomicReference<Throwable> reported = new AtomicReference<>();
            AtomicInteger handled = new AtomicInteger();
            ExternalTaskClient first = client(env).workerId("first").build();
            first.subscribe("ship", Duration.ofSeconds(30), (task, context) -> TaskResult.complete());
            await().atMost(Duration.ofSeconds(5))
                    .untilAsserted(
                            () -> assertThat(env.plugin.pendingRequests()).isEqualTo(1));
            try (ExternalTaskClient second =
                    client(env).workerId("second").errorListener(reported::set).build()) {
                second.subscribe("charge", Duration.ofSeconds(30), (task, context) -> {
                    handled.incrementAndGet();
                    return TaskResult.complete();
                });
                Thread.sleep(1500); // refused at least once: the shared limit is taken by the first worker
                assertThat(reported.get()).as("not final").isNull();

                first.close(); // frees the slot

                env.startOrder(Map.of());
                await().atMost(Duration.ofSeconds(15))
                        .untilAsserted(() -> assertThat(handled).hasValue(1));
                assertThat(reported.get()).isNull();
            }
        }
    }

    @Test
    void theRetryLaterTrailerIsHonouredOnResourceExhaustedOnly() throws Exception {
        io.grpc.Metadata later = new io.grpc.Metadata();
        later.put(io.github.kthoms.operaton.plugin.grpcexternaltasks.internal.Trailers.RETRY_LATER, "later");
        for (Status.Code code :
                List.of(Status.Code.UNAUTHENTICATED, Status.Code.PERMISSION_DENIED, Status.Code.INVALID_ARGUMENT)) {
            AtomicInteger streams = new AtomicInteger();
            AtomicReference<Throwable> reported = new AtomicReference<>();
            Server server = refusing(Status.fromCode(code), later, streams);
            try (ExternalTaskClient client = ExternalTaskClient.builder()
                    .target("127.0.0.1:" + server.getPort())
                    .plaintext()
                    .errorListener(reported::set)
                    .build()) {
                client.subscribe("charge", Duration.ofSeconds(5), (task, context) -> TaskResult.complete());

                await().atMost(Duration.ofSeconds(5))
                        .untilAsserted(() -> assertThat(reported.get()).isNotNull());

                assertThat(streams)
                        .as(code.name() + " with the trailer is still final")
                        .hasValue(1);
            } finally {
                server.shutdownNow();
            }
        }
    }
}
