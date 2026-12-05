/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.google.protobuf.ByteString;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.internal.WireValues;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.CompleteRequest;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.ExtendLockRequest;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.ExternalTaskServiceGrpc;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.FetchAndLockRequest;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.FetchAndLockResponse;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.GetBinaryVariableRequest;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.HandleBpmnErrorRequest;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.HandleFailureRequest;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.LockedTask;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.TypedValue;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.UnlockRequest;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import java.util.Date;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.externaltask.ExternalTask;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.spin.plugin.variable.SpinValues;

/** The service against an embedded engine, called in process with bearer-token authentication. */
class FetchAndLockTest {

    static TestEngine env;
    ExternalTaskServiceGrpc.ExternalTaskServiceBlockingStub worker;

    @BeforeAll
    static void startEngine() {
        env = TestEngine.start(p -> {
            p.setMaxPendingRequests(5);
            p.setMaxPendingRequestsPerStream(2);
            p.setMaxLockDurationMillis(60_000);
            p.setMaxBinaryVariableBytes(1024);
        });
    }

    @AfterAll
    static void stopEngine() {
        env.close();
    }

    @AfterEach
    void cleanUp() {
        var runtime = env.engine.getRuntimeService();
        runtime.createProcessInstanceQuery().list().forEach(i -> runtime.deleteProcessInstance(i.getId(), "test"));
        await().untilAsserted(() -> assertThat(env.plugin.pendingRequests()).isZero());
    }

    private ExternalTaskServiceGrpc.ExternalTaskServiceBlockingStub worker() {
        return env.blocking(TestEngine.WORKER_TOKEN);
    }

    private FetchStream stream() {
        return new FetchStream(env.async(TestEngine.WORKER_TOKEN));
    }

    private static TypedValue tv(String type, Object value) {
        return TypedValue.newBuilder()
                .setType(type)
                .setValue(WireValues.pack(value))
                .build();
    }

    private LockedTask fetchOne(String topic, String workerId) throws InterruptedException {
        try (FetchStream stream = stream()) {
            stream.send(FetchStream.request(workerId, topic, 30_000, 1).build());
            FetchAndLockResponse response = stream.nextResponse();
            assertThat(response.getTasksList()).hasSize(1);
            return response.getTasks(0);
        }
    }

    private static Status statusOf(Runnable call) {
        try {
            call.run();
        } catch (StatusRuntimeException e) {
            return e.getStatus();
        }
        throw new AssertionError("the call succeeded");
    }

    @Test
    void lockedTaskCarriesTheTaskAndItsTypedVariables() throws Exception {
        Date due = new Date(1_700_000_000_123L);
        ObjectValue object =
                Variables.objectValue(new java.util.ArrayList<>(List.of("a"))).create();
        ProcessInstance instance = env.engine
                .getRuntimeService()
                .startProcessInstanceByKey(
                        "charge-order",
                        "order-1",
                        Variables.createVariables()
                                .putValue("text", "hello")
                                .putValue("big", 9_000_000_000L)
                                .putValue("count", 3)
                                .putValue("ratio", 0.5d)
                                .putValue("flag", true)
                                .putValue("due", due)
                                .putValue("raw", new byte[] {1, 2, 3})
                                .putValueTyped("nothing", Variables.untypedNullValue())
                                .putValueTyped(
                                        "document",
                                        SpinValues.jsonValue("{\"a\":1}").create())
                                .putValueTyped("object", object));

        LockedTask task = fetchOne("charge", "w1");

        assertThat(task.getTopicName()).isEqualTo("charge");
        assertThat(task.getWorkerId()).isEqualTo("w1");
        assertThat(task.getActivityId()).isEqualTo("charge");
        assertThat(task.getProcessInstanceId()).isEqualTo(instance.getId());
        assertThat(task.getProcessDefinitionKey()).isEqualTo("charge-order");
        assertThat(task.getBusinessKey()).isEqualTo("order-1");
        assertThat(task.getRetries()).isZero();
        assertThat(WireValues.date(task.getLockExpirationTime()).getTime()).isGreaterThan(System.currentTimeMillis());
        Map<String, TypedValue> v = task.getVariablesMap();
        assertThat(v.keySet())
                .containsExactlyInAnyOrder(
                        "text", "big", "count", "ratio", "flag", "due", "raw", "nothing", "document", "object");
        assertThat(v.get("text").getType()).isEqualTo("String");
        assertThat(WireValues.unpack(v.get("text").getValue())).isEqualTo("hello");
        assertThat(v.get("big").getType()).isEqualTo("Long");
        assertThat(WireValues.unpack(v.get("big").getValue())).isEqualTo(9_000_000_000L);
        assertThat(v.get("count").getType()).isEqualTo("Integer");
        assertThat(WireValues.unpack(v.get("count").getValue())).isEqualTo(3);
        assertThat(v.get("ratio").getType()).isEqualTo("Double");
        assertThat(WireValues.unpack(v.get("ratio").getValue())).isEqualTo(0.5d);
        assertThat(WireValues.unpack(v.get("flag").getValue())).isEqualTo(true);
        assertThat(v.get("due").getType()).isEqualTo("Date");
        assertThat(WireValues.parseDate((String) WireValues.unpack(v.get("due").getValue())))
                .isEqualTo(due);
        assertThat((byte[]) WireValues.unpack(v.get("raw").getValue())).containsExactly(1, 2, 3);
        assertThat(v.get("nothing").getType()).isEqualTo("Null");
        assertThat(WireValues.unpack(v.get("nothing").getValue())).isNull();
        assertThat(v.get("document").getType()).isEqualTo("Json");
        assertThat((String) WireValues.unpack(v.get("document").getValue())).contains("\"a\"");
        assertThat(v.get("object").getType()).isEqualTo("Object");
        assertThat(WireValues.unpack(v.get("object").getValueInfoMap().get("objectTypeName")))
                .isEqualTo("java.util.ArrayList");
        assertThat(WireValues.unpack(v.get("object").getValueInfoMap().get("serializationDataFormat")))
                .isEqualTo("application/x-java-serialized-object");
    }

    @Test
    void aTopicCanSelectTheVariablesItNeeds() throws Exception {
        env.startOrder(Map.of("a", "1", "b", "2"));
        try (FetchStream stream = stream()) {
            FetchAndLockRequest.Builder request = FetchStream.request("w1", "charge", 30_000, 1);
            request.getTopicBuilder(0).addVariables("b");
            stream.send(request.build());
            assertThat(stream.nextResponse().getTasks(0).getVariablesMap().keySet())
                    .containsExactly("b");
        }
    }

    @Test
    void completeSetsTypedVariablesOfEveryWireType() throws Exception {
        ProcessInstance instance = env.startOrder(Map.of());
        LockedTask task = fetchOne("charge", "w1");
        Date when = new Date(1_700_000_000_000L);

        worker().complete(CompleteRequest.newBuilder()
                .setId(task.getId())
                .setWorkerId("w1")
                .putVariables("text", tv("String", "x"))
                .putVariables("small", tv("Short", 7))
                .putVariables("int", tv("Integer", 5))
                .putVariables("long-from-int", tv("Long", 5))
                .putVariables("long", tv("Long", 6_000_000_000L))
                .putVariables("double-from-int", tv("Double", 2))
                .putVariables("flag", tv("Boolean", true))
                .putVariables("when", tv("Date", when))
                .putVariables("bytes", tv("Bytes", new byte[] {9, 8}))
                .putVariables("null", tv("Null", null))
                .putVariables("json", tv("Json", "{\"k\":[1,2]}"))
                .putVariables(
                        "untyped",
                        TypedValue.newBuilder().setValue(WireValues.pack("u")).build())
                .putLocalVariables("scoped", tv("String", "local"))
                .build());

        var runtime = env.engine.getRuntimeService();
        assertThat(runtime.getVariable(instance.getId(), "text")).isEqualTo("x");
        assertThat(runtime.getVariable(instance.getId(), "small")).isEqualTo((short) 7);
        assertThat(runtime.getVariable(instance.getId(), "int")).isEqualTo(5);
        assertThat(runtime.getVariable(instance.getId(), "long-from-int")).isEqualTo(5L);
        assertThat(runtime.getVariable(instance.getId(), "long")).isEqualTo(6_000_000_000L);
        assertThat(runtime.getVariable(instance.getId(), "double-from-int")).isEqualTo(2.0d);
        assertThat(runtime.getVariable(instance.getId(), "flag")).isEqualTo(true);
        assertThat(runtime.getVariable(instance.getId(), "when")).isEqualTo(when);
        assertThat((byte[]) runtime.getVariable(instance.getId(), "bytes")).containsExactly(9, 8);
        assertThat(runtime.getVariable(instance.getId(), "null")).isNull();
        assertThat(runtime.getVariableTyped(instance.getId(), "json").getType().getName())
                .isEqualTo("json");
        assertThat(runtime.getVariable(instance.getId(), "untyped")).isEqualTo("u");
        assertThat(runtime.getVariable(instance.getId(), "scoped")).isNull(); // local to the finished activity
        // the process moved on to the next external task
        assertThat(fetchOne("ship", "w1").getProcessInstanceId()).isEqualTo(instance.getId());
    }

    @Test
    void aRequestWithoutTasksWaitsAndIsAnsweredWhenATaskIsCreated() throws Exception {
        try (FetchStream stream = stream()) {
            stream.send(FetchStream.request("w1", "charge", 30_000, 1).build());
            await().untilAsserted(() -> assertThat(env.plugin.pendingRequests()).isEqualTo(1));
            assertThat(stream.events).isEmpty();

            ProcessInstance instance = env.startOrder(Map.of("orderId", "o-9"));

            FetchAndLockResponse response = stream.nextResponse();
            assertThat(response.getTasks(0).getProcessInstanceId()).isEqualTo(instance.getId());
            // the dispatcher forgets the request right after it has sent the answer
            await().untilAsserted(() -> assertThat(env.plugin.pendingRequests()).isZero());
        }
    }

    @Test
    void maxTasksBoundsTheBatchAndEveryTaskIsLockedOnce() throws Exception {
        for (int i = 0; i < 3; i++) {
            env.startOrder(Map.of());
        }
        try (FetchStream stream = stream()) {
            stream.send(FetchStream.request("w1", "charge", 30_000, 2).build());
            assertThat(stream.nextResponse().getTasksList()).hasSize(2);
            stream.send(FetchStream.request("w2", "charge", 30_000, 5).build());
            assertThat(stream.nextResponse().getTasksList()).hasSize(1);
        }
        assertThat(env.engine
                        .getExternalTaskService()
                        .createExternalTaskQuery()
                        .locked()
                        .count())
                .isEqualTo(3);
    }

    @Test
    void aTopicFilterKeepsTheRequestWaiting() throws Exception {
        env.engine.getRuntimeService().startProcessInstanceByKey("charge-order", "bk-1");
        try (FetchStream stream = stream()) {
            FetchAndLockRequest.Builder request = FetchStream.request("w1", "charge", 30_000, 1);
            request.getTopicBuilder(0).setBusinessKey("another");
            stream.send(request.build());
            await().untilAsserted(() -> assertThat(env.plugin.pendingRequests()).isEqualTo(1));
            Thread.sleep(600); // three poll intervals
            assertThat(stream.events).isEmpty();

            env.engine.getRuntimeService().startProcessInstanceByKey("charge-order", "another");
            assertThat(stream.nextResponse().getTasks(0).getBusinessKey()).isEqualTo("another");
        }
    }

    @Test
    void unlockMakesTheTaskAvailableToTheOtherWorker() throws Exception {
        env.startOrder(Map.of());
        LockedTask task = fetchOne("charge", "w1");
        try (FetchStream second = stream()) {
            second.send(FetchStream.request("w2", "charge", 30_000, 1).build());
            await().untilAsserted(() -> assertThat(env.plugin.pendingRequests()).isEqualTo(1));

            worker().unlock(UnlockRequest.newBuilder().setId(task.getId()).build());

            LockedTask again = second.nextResponse().getTasks(0);
            assertThat(again.getId()).isEqualTo(task.getId());
            assertThat(again.getWorkerId()).isEqualTo("w2");
        }
    }

    @Test
    void aFailureWithRetriesIsFetchedAgainAfterTheTimeoutWithoutAnySignal() throws Exception {
        env.startOrder(Map.of());
        LockedTask task = fetchOne("charge", "w1");
        try (FetchStream second = stream()) {
            worker().handleFailure(HandleFailureRequest.newBuilder()
                    .setId(task.getId())
                    .setWorkerId("w1")
                    .setErrorMessage("boom")
                    .setErrorDetails("details")
                    .setRetries(2)
                    .setRetryTimeout(400)
                    .build());
            second.send(FetchStream.request("w2", "charge", 30_000, 1).build());

            LockedTask again = second.nextResponse().getTasks(0);

            assertThat(again.getRetries()).isEqualTo(2);
            assertThat(again.getErrorMessage()).isEqualTo("boom");
            assertThat(again.getErrorDetails()).isEqualTo("details");
        }
    }

    @Test
    void aFailureWithoutRetriesCreatesAnIncident() throws Exception {
        ProcessInstance instance = env.startOrder(Map.of());
        LockedTask task = fetchOne("charge", "w1");

        worker().handleFailure(HandleFailureRequest.newBuilder()
                .setId(task.getId())
                .setWorkerId("w1")
                .setErrorMessage("no more")
                .setRetries(0)
                .build());

        List<Incident> incidents = env.engine
                .getRuntimeService()
                .createIncidentQuery()
                .processInstanceId(instance.getId())
                .list();
        assertThat(incidents).hasSize(1);
        assertThat(incidents.get(0).getIncidentMessage()).isEqualTo("no more");
    }

    @Test
    void aBpmnErrorWithVariablesIsCaughtByTheBoundaryEvent() throws Exception {
        ProcessInstance instance = env.startOrder(Map.of());
        LockedTask task = fetchOne("charge", "w1");

        worker().handleBpmnError(HandleBpmnErrorRequest.newBuilder()
                .setId(task.getId())
                .setWorkerId("w1")
                .setErrorCode("PAYMENT_DECLINED")
                .setErrorMessage("card declined")
                .putVariables("reason", tv("String", "insufficient funds"))
                .build());

        assertThat(env.engine
                        .getHistoryService()
                        .createHistoricActivityInstanceQuery()
                        .processInstanceId(instance.getId())
                        .activityId("declined")
                        .finished()
                        .count())
                .isEqualTo(1);
        assertThat(env.engine
                        .getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("reason")
                        .singleResult()
                        .getValue())
                .isEqualTo("insufficient funds");
    }

    @Test
    void extendLockMovesTheExpirationAndIsBounded() throws Exception {
        env.startOrder(Map.of());
        LockedTask task = fetchOne("charge", "w1");
        Date before = env.engine
                .getExternalTaskService()
                .createExternalTaskQuery()
                .singleResult()
                .getLockExpirationTime();

        worker().extendLock(ExtendLockRequest.newBuilder()
                .setId(task.getId())
                .setWorkerId("w1")
                .setDuration(50_000)
                .build());

        Date after = env.engine
                .getExternalTaskService()
                .createExternalTaskQuery()
                .singleResult()
                .getLockExpirationTime();
        assertThat(after).isAfter(before);
        assertThat(statusOf(() -> worker().extendLock(ExtendLockRequest.newBuilder()
                        .setId(task.getId())
                        .setWorkerId("w1")
                        .setDuration(60_001)
                        .build())))
                .extracting(Status::getCode)
                .isEqualTo(Status.Code.INVALID_ARGUMENT);
    }

    @Test
    void failuresAreStatusesByTypeNotText() throws Exception {
        env.startOrder(Map.of());
        LockedTask task = fetchOne("charge", "w1");

        assertThat(statusOf(() -> worker().complete(CompleteRequest.newBuilder()
                        .setId("no-such-task")
                        .setWorkerId("w1")
                        .build())))
                .extracting(Status::getCode)
                .isEqualTo(Status.Code.NOT_FOUND);
        assertThat(statusOf(() -> worker().complete(CompleteRequest.newBuilder()
                        .setId(task.getId())
                        .setWorkerId("someone-else")
                        .build())))
                .extracting(Status::getCode)
                .isEqualTo(Status.Code.FAILED_PRECONDITION);
        assertThat(statusOf(() -> worker().complete(
                                CompleteRequest.newBuilder().setWorkerId("w1").build())))
                .extracting(Status::getCode)
                .isEqualTo(Status.Code.INVALID_ARGUMENT);
        assertThat(statusOf(() -> worker().handleFailure(HandleFailureRequest.newBuilder()
                        .setId(task.getId())
                        .setWorkerId("w1")
                        .setRetries(-1)
                        .build())))
                .extracting(Status::getCode)
                .isEqualTo(Status.Code.INVALID_ARGUMENT);
        assertThat(statusOf(() -> worker().handleFailure(HandleFailureRequest.newBuilder()
                        .setId(task.getId())
                        .setWorkerId("w1")
                        .setRetryTimeout(-1)
                        .build())))
                .extracting(Status::getCode)
                .isEqualTo(Status.Code.INVALID_ARGUMENT);
        assertThat(statusOf(() -> worker().handleBpmnError(HandleBpmnErrorRequest.newBuilder()
                        .setId(task.getId())
                        .setWorkerId("w1")
                        .build())))
                .extracting(Status::getCode)
                .isEqualTo(Status.Code.INVALID_ARGUMENT);
        assertThat(statusOf(() -> worker().complete(CompleteRequest.newBuilder()
                        .setId(task.getId())
                        .setWorkerId("w1")
                        .putVariables("v", tv("NoSuchType", "x"))
                        .build())))
                .extracting(Status::getCode)
                .isEqualTo(Status.Code.INVALID_ARGUMENT);
        // none of the rejected requests changed the task
        ExternalTask stored =
                env.engine.getExternalTaskService().createExternalTaskQuery().singleResult();
        assertThat(stored.getWorkerId()).isEqualTo("w1");
    }

    @Test
    void invalidFetchRequestsEndTheStreamWithInvalidArgument() throws Exception {
        List<FetchAndLockRequest> invalid = List.of(
                FetchAndLockRequest.newBuilder().build(),
                FetchAndLockRequest.newBuilder().setWorkerId("w1").build(),
                FetchStream.request("", "charge", 1000, 1).build(),
                FetchStream.request("w1", "", 1000, 1).build(),
                FetchStream.request("w1", "charge", 0, 1).build(),
                FetchStream.request("w1", "charge", 60_001, 1).build(),
                FetchStream.request("w1", "charge", 1000, -1).build(),
                FetchStream.request("w1", "charge", 1000, 101).build(),
                FetchStream.request("w1", "charge", 1000, 1)
                        .setTopic(
                                0,
                                FetchAndLockRequest.Topic.newBuilder()
                                        .setTopicName("charge")
                                        .setLockDuration(1000)
                                        .setDeserializeValues(true))
                        .build());
        for (FetchAndLockRequest request : invalid) {
            try (FetchStream stream = stream()) {
                stream.send(request);
                assertThat(stream.nextEnd().getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT);
            }
        }
    }

    @Test
    void theNumberOfWaitingRequestsIsBoundedPerStreamAndPerServer() throws Exception {
        try (FetchStream a = stream();
                FetchStream b = stream();
                FetchStream c = stream()) {
            FetchAndLockRequest request =
                    FetchStream.request("w1", "charge", 30_000, 1).build();
            a.send(request);
            a.send(request);
            await().untilAsserted(() -> assertThat(env.plugin.pendingRequests()).isEqualTo(2));
            a.send(request); // third on one stream (limit 2)
            assertThat(a.nextEnd().getCode()).isEqualTo(Status.Code.RESOURCE_EXHAUSTED);
            await().untilAsserted(() -> assertThat(env.plugin.pendingRequests()).isZero());

            b.send(request);
            b.send(request);
            c.send(request);
            c.send(request);
            await().untilAsserted(() -> assertThat(env.plugin.pendingRequests()).isEqualTo(4));
            try (FetchStream d = stream();
                    FetchStream e = stream()) {
                d.send(request);
                d.send(request); // 6th waiting request (limit 5)
                assertThat(d.nextEnd().getCode()).isEqualTo(Status.Code.RESOURCE_EXHAUSTED);
                e.send(request);
                await().untilAsserted(
                                () -> assertThat(env.plugin.pendingRequests()).isLessThanOrEqualTo(5));
            }
        }
    }

    @Test
    void aCancelledStreamLeavesNothingWaitingAndLocksNothing() throws Exception {
        FetchStream stream = stream();
        stream.send(FetchStream.request("w1", "charge", 30_000, 1).build());
        await().untilAsserted(() -> assertThat(env.plugin.pendingRequests()).isEqualTo(1));

        stream.cancel();

        await().untilAsserted(() -> assertThat(env.plugin.pendingRequests()).isZero());
        env.startOrder(Map.of());
        Thread.sleep(600);
        assertThat(env.engine
                        .getExternalTaskService()
                        .createExternalTaskQuery()
                        .locked()
                        .count())
                .isZero();
    }

    @Test
    void halfClosingCompletesTheStreamAfterTheLastWaitingRequestIsAnswered() throws Exception {
        try (FetchStream stream = stream()) {
            stream.send(FetchStream.request("w1", "charge", 30_000, 1).build());
            await().untilAsserted(() -> assertThat(env.plugin.pendingRequests()).isEqualTo(1));
            stream.halfClose();
            assertThat(stream.events).isEmpty();

            env.startOrder(Map.of());

            assertThat(stream.nextResponse().getTasksList()).hasSize(1);
            assertThat(stream.nextEnd()).isEqualTo(Status.OK);
        }
        try (FetchStream idle = stream()) {
            idle.halfClose(); // nothing waiting: completes at once
            assertThat(idle.nextEnd()).isEqualTo(Status.OK);
        }
    }

    @Test
    void binaryContentOfALocalVariableIsReturnedWithinTheLimit() throws Exception {
        ProcessInstance instance = env.startOrder(Map.of());
        var runtime = env.engine.getRuntimeService();
        runtime.setVariableLocal(instance.getId(), "blob", new byte[] {4, 5, 6});
        runtime.setVariableLocal(
                instance.getId(),
                "doc",
                Variables.fileValue("a.txt").file(new byte[] {7, 8}).create());
        runtime.setVariableLocal(instance.getId(), "huge", new byte[2000]);
        runtime.setVariableLocal(instance.getId(), "text", "not binary");
        runtime.setVariableLocal(
                instance.getId(),
                "object",
                Variables.objectValue(new java.util.ArrayList<>(List.of("a"))).create());
        runtime.setVariableLocal(
                instance.getId(), "document", SpinValues.jsonValue("{\"a\":1}").create());

        assertThat(binary(instance.getId(), "blob").toByteArray()).containsExactly(4, 5, 6);
        assertThat(binary(instance.getId(), "doc").toByteArray()).containsExactly(7, 8);
        assertThat(statusOf(() -> binary(instance.getId(), "huge")).getCode())
                .isEqualTo(Status.Code.RESOURCE_EXHAUSTED);
        assertThat(statusOf(() -> binary(instance.getId(), "text")).getCode())
                .isEqualTo(Status.Code.FAILED_PRECONDITION);
        assertThat(statusOf(() -> binary(instance.getId(), "object")).getCode())
                .as("a serialized object is not binary content")
                .isEqualTo(Status.Code.FAILED_PRECONDITION);
        assertThat(statusOf(() -> binary(instance.getId(), "document")).getCode())
                .isEqualTo(Status.Code.FAILED_PRECONDITION);
        assertThat(statusOf(() -> binary(instance.getId(), "missing")).getCode())
                .isEqualTo(Status.Code.NOT_FOUND);
        assertThat(statusOf(() -> binary("no-execution", "blob")).getCode()).isEqualTo(Status.Code.NOT_FOUND);
        assertThat(statusOf(() -> binary("", "blob")).getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT);
    }

    private ByteString binary(String executionId, String name) {
        return worker().getBinaryVariable(GetBinaryVariableRequest.newBuilder()
                        .setExecutionId(executionId)
                        .setVariableName(name)
                        .build())
                .getData();
    }

    @Test
    void fileVariablesAreSentWithoutContentAndCanBeSet() throws Exception {
        ProcessInstance instance = env.startOrder(Map.of());
        LockedTask task = fetchOne("charge", "w1");
        env.engine
                .getRuntimeService()
                .setVariable(
                        instance.getId(),
                        "invoice",
                        Variables.fileValue("invoice.pdf")
                                .file(new byte[] {1})
                                .mimeType("application/pdf")
                                .create());
        env.engine.getExternalTaskService().unlock(task.getId());

        LockedTask again = fetchOne("charge", "w1");

        TypedValue invoice = again.getVariablesMap().get("invoice");
        assertThat(invoice.getType()).isEqualTo("File");
        assertThat(invoice.hasValue()).isFalse();
        assertThat(WireValues.unpack(invoice.getValueInfoMap().get("filename"))).isEqualTo("invoice.pdf");
        worker().complete(CompleteRequest.newBuilder()
                .setId(again.getId())
                .setWorkerId("w1")
                .putVariables(
                        "receipt",
                        TypedValue.newBuilder()
                                .setType("File")
                                .setValue(WireValues.pack(new byte[] {5, 5}))
                                .putValueInfo("filename", WireValues.pack("receipt.txt"))
                                .build())
                .build());
        var stored = env.engine.getRuntimeService().getVariableTyped(instance.getId(), "receipt");
        assertThat(stored.getType().getName()).isEqualTo("file");
    }

    @Test
    void closingThePluginFailsWaitingRequestsWithUnavailable() throws Exception {
        try (TestEngine own = TestEngine.start()) {
            FetchStream stream = new FetchStream(own.async(TestEngine.WORKER_TOKEN));
            stream.send(FetchStream.request("w1", "charge", 30_000, 1).build());
            await().untilAsserted(() -> assertThat(own.plugin.pendingRequests()).isEqualTo(1));

            own.plugin.close();

            assertThat(stream.nextEnd().getCode()).isEqualTo(Status.Code.UNAVAILABLE);
            own.plugin.close(); // idempotent
        }
    }
}
