/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.read.ListAppender;
import com.google.protobuf.Any;
import com.google.protobuf.Timestamp;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.internal.WireValues;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.CompleteRequest;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.FetchAndLockRequest;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.HandleBpmnErrorRequest;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.LockedTask;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.TypedValue;
import io.grpc.StatusRuntimeException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/**
 * The class guard for "no process data in a message": a marker travels as the value, the type, the object
 * class, the worker, the topic and the business key of every kind of request that fails, and neither the
 * status descriptions the caller gets nor the log lines of the plugin (message, throwable class names, causes)
 * may contain it. (A variable's name is echoed to the caller that sent it: it names the field, it is not a value.) The engine stores incident messages in its database and shows them in Cockpit, and a JSON
 * parser quotes the text it reads, so one site that echoes a value leaks process data.
 */
class MessageHygieneTest {

    static final String MARKER = "MARKER-7f3a-secret";

    private static TypedValue typed(String type, Object value) {
        return TypedValue.newBuilder()
                .setType(type)
                .setValue(WireValues.pack(value))
                .build();
    }

    private static String logText(ILoggingEvent event) {
        StringBuilder text = new StringBuilder(event.getFormattedMessage());
        for (IThrowableProxy t = event.getThrowableProxy(); t != null; t = t.getCause()) {
            text.append(' ').append(t.getClassName()).append(' ').append(t.getMessage());
        }
        return text.toString();
    }

    @Test
    void noValueOfARequestReachesAStatusDescriptionOrTheLog() throws Exception {
        Logger ours = (Logger) LoggerFactory.getLogger("io.github.kthoms.operaton");
        Level previous = ours.getLevel();
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        ours.setLevel(Level.TRACE);
        ours.addAppender(logs);
        List<String> descriptions = new ArrayList<>();
        try (TestEngine env = TestEngine.start()) {
            env.startOrder(Map.of());
            env.startOrder(Map.of());
            var worker = env.blocking(TestEngine.WORKER_TOKEN);
            LockedTask task;
            try (FetchStream stream = new FetchStream(env.async(TestEngine.WORKER_TOKEN))) {
                stream.send(FetchStream.request("w1", "charge", 30_000, 1).build());
                task = stream.nextResponse().getTasks(0);
            }
            Map<String, Consumer<CompleteRequest.Builder>> badVariables = new LinkedHashMap<>();
            badVariables.put("invalid date", b -> b.putVariables("v", typed("Date", MARKER)));
            badVariables.put("string for a long", b -> b.putVariables("v", typed("Long", MARKER)));
            badVariables.put("unknown type", b -> b.putVariables("v", typed(MARKER, "x")));
            badVariables.put(
                    "object class",
                    b -> b.putVariables("v", object(MARKER, "application/json", "{\"a\":\"" + MARKER + "\"}")));
            badVariables.put(
                    "object format",
                    b -> b.putVariables("v", object("java.util.ArrayList", MARKER, "{\"a\":\"" + MARKER + "\"}")));
            badVariables.put("not base64", b -> b.putVariables("v", typed("File", MARKER)));
            badVariables.put(
                    "unsupported wrapper",
                    b -> b.putVariables(
                            "v",
                            TypedValue.newBuilder()
                                    .setType("String")
                                    .setValue(Any.pack(Timestamp.newBuilder()
                                            .setSeconds(123456789)
                                            .build()))
                                    .build()));
            badVariables.put(
                    "undecodable wrapper",
                    b -> b.putVariables(
                            "v",
                            TypedValue.newBuilder()
                                    .setType("String")
                                    .setValue(Any.newBuilder()
                                            .setTypeUrl("type.googleapis.com/google.protobuf.StringValue")
                                            .setValue(com.google.protobuf.ByteString.copyFromUtf8(MARKER))
                                            .build())
                                    .build()));
            badVariables.put(
                    "map without type",
                    b -> b.putVariables(
                            "v",
                            TypedValue.newBuilder()
                                    .setValue(WireValues.pack(Map.of("k", MARKER)))
                                    .build()));
            for (Map.Entry<String, Consumer<CompleteRequest.Builder>> bad : badVariables.entrySet()) {
                CompleteRequest.Builder request =
                        CompleteRequest.newBuilder().setId(task.getId()).setWorkerId("w1");
                bad.getValue().accept(request);
                try {
                    worker.complete(request.build());
                    throw new AssertionError(bad.getKey() + " was accepted");
                } catch (StatusRuntimeException e) {
                    descriptions.add(
                            e.getStatus().getCode() + " " + e.getStatus().getDescription());
                }
            }
            // requests that name the marker as worker, task, error code and topic
            descriptions.add(failure(() -> worker.complete(CompleteRequest.newBuilder()
                    .setId(task.getId())
                    .setWorkerId(MARKER)
                    .build())));
            descriptions.add(failure(() -> worker.complete(
                    CompleteRequest.newBuilder().setId(MARKER).setWorkerId("w1").build())));
            descriptions.add(failure(() -> worker.handleBpmnError(HandleBpmnErrorRequest.newBuilder()
                    .setId(MARKER)
                    .setWorkerId(MARKER)
                    .setErrorCode(MARKER)
                    .setErrorMessage(MARKER)
                    .putVariables("v", typed("Json", "{" + MARKER))
                    .build())));
            descriptions.add(failure(() -> worker.getBinaryVariable(
                    io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.GetBinaryVariableRequest.newBuilder()
                            .setExecutionId(MARKER)
                            .setVariableName(MARKER)
                            .build())));
            for (FetchAndLockRequest request : List.of(
                    FetchStream.request(MARKER, "", 1000, 1).build(),
                    FetchStream.request(MARKER, MARKER, 0, 1).build(),
                    FetchStream.request(MARKER, MARKER, 1000, -5).build())) {
                try (FetchStream stream = new FetchStream(env.async(TestEngine.WORKER_TOKEN))) {
                    stream.send(request);
                    io.grpc.Status end = stream.nextEnd();
                    descriptions.add(end.getCode() + " " + end.getDescription());
                }
            }
            // a wrong token that contains the marker
            descriptions.add(failure(() -> env.blocking(MARKER + "-token-0123456789")
                    .complete(CompleteRequest.newBuilder()
                            .setId("x")
                            .setWorkerId("w")
                            .build())));
        } finally {
            ours.detachAppender(logs);
            ours.setLevel(previous);
        }

        assertThat(descriptions).hasSizeGreaterThanOrEqualTo(9 + 4 + 3 + 1);
        assertThat(descriptions).noneMatch(d -> d.contains(MARKER));
        assertThat(logs.list).isNotEmpty();
        assertThat(logs.list.stream().map(MessageHygieneTest::logText)).noneMatch(l -> l.contains(MARKER));
    }

    private static TypedValue object(String className, String format, String serialized) {
        return TypedValue.newBuilder()
                .setType("Object")
                .setValue(WireValues.pack(serialized))
                .putValueInfo("objectTypeName", WireValues.pack(className))
                .putValueInfo("serializationDataFormat", WireValues.pack(format))
                .build();
    }

    private static String failure(Runnable call) {
        try {
            call.run();
        } catch (StatusRuntimeException e) {
            return e.getStatus().getCode() + " " + e.getStatus().getDescription();
        }
        throw new AssertionError("the call succeeded");
    }

    /** The mapper of engine failures: a fixed text per type, whatever the exception says. */
    @Test
    void anEngineFailureNeverPutsItsMessageIntoTheStatusOrTheLog() {
        Logger ours = (Logger) LoggerFactory.getLogger("io.github.kthoms.operaton");
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        ours.addAppender(logs);
        try {
            List<RuntimeException> failures = List.of(
                    new org.operaton.bpm.engine.ProcessEngineException("Unrecognized token '" + MARKER + "'"),
                    new org.operaton.bpm.engine.ProcessEngineException(
                            "outer", new IllegalStateException("cause says " + MARKER)),
                    new org.operaton.bpm.engine.exception.NotFoundException(MARKER),
                    new org.operaton.bpm.engine.exception.NullValueException(MARKER),
                    new org.operaton.bpm.engine.exception.NotValidException(MARKER),
                    new org.operaton.bpm.engine.BadUserRequestException(MARKER),
                    new org.operaton.bpm.engine.OptimisticLockingException(MARKER),
                    new org.operaton.bpm.engine.AuthorizationException(MARKER),
                    new IllegalArgumentException(MARKER),
                    new io.github.kthoms.operaton.plugin.grpcexternaltasks.internal.RequestException(
                            io.grpc.Status.Code.INVALID_ARGUMENT, "variables['v']: the value does not fit its type"));
            for (RuntimeException failure : failures) {
                io.grpc.Status status =
                        io.github.kthoms.operaton.plugin.grpcexternaltasks.internal.StatusMapper.toStatus(
                                "Complete", failure);
                assertThat(status.getDescription())
                        .as(failure.toString())
                        .doesNotContain(MARKER)
                        .isNotBlank();
            }
        } finally {
            ours.detachAppender(logs);
        }
        assertThat(logs.list.stream().map(MessageHygieneTest::logText)).noneMatch(l -> l.contains(MARKER));
    }
}
