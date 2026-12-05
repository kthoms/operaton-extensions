/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks.internal;

import com.google.protobuf.ByteString;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.AuthenticatedUser;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.GrpcExternalTasksSettings;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.CompleteRequest;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.CompleteResponse;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.ExtendLockRequest;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.ExtendLockResponse;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.ExternalTaskServiceGrpc;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.FetchAndLockRequest;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.FetchAndLockResponse;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.GetBinaryVariableRequest;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.GetBinaryVariableResponse;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.HandleBpmnErrorRequest;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.HandleBpmnErrorResponse;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.HandleFailureRequest;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.HandleFailureResponse;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.UnlockRequest;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.UnlockResponse;
import io.grpc.Status;
import io.grpc.stub.ServerCallStreamObserver;
import io.grpc.stub.StreamObserver;
import java.io.IOException;
import java.io.InputStream;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.variable.type.ValueType;
import org.operaton.bpm.engine.variable.value.FileValue;
import org.operaton.bpm.engine.variable.value.TypedValue;

/**
 * The gRPC service. Every call runs the engine as the user the {@link AuthInterceptor} authenticated and
 * answers failures with the status {@link StatusMapper} chooses. Arguments are validated before the engine is
 * called; no message or log line contains a variable value.
 */
public final class ExternalTaskGrpcService extends ExternalTaskServiceGrpc.ExternalTaskServiceImplBase {

    private final ProcessEngine engine;
    private final GrpcExternalTasksSettings settings;
    private final VariableConverter converter;
    private final FetchDispatcher dispatcher;
    private final TaskFetcher fetcher;
    private final Set<StreamSession> sessions = ConcurrentHashMap.newKeySet();

    public ExternalTaskGrpcService(ProcessEngine engine, GrpcExternalTasksSettings settings) {
        this.engine = engine;
        this.settings = settings;
        this.converter = new VariableConverter(
                engine.getProcessEngineConfiguration().getValueTypeResolver(), settings.allowedObjectTypes());
        this.fetcher = new TaskFetcher(engine, settings, converter);
        this.dispatcher = new FetchDispatcher(fetcher, settings);
    }

    /** Stops long polling: waiting requests fail with UNAVAILABLE. */
    public void close() {
        dispatcher.close();
        for (StreamSession session : sessions) {
            session.fail(Status.UNAVAILABLE.withDescription("the server is shutting down"));
        }
        sessions.clear();
    }

    public int pendingRequests() {
        return dispatcher.pendingRequests();
    }

    /** Fetch streams that are open (not completed, failed or cancelled). */
    public int openStreams() {
        return sessions.size();
    }

    @Override
    public StreamObserver<FetchAndLockRequest> fetchAndLock(StreamObserver<FetchAndLockResponse> responseObserver) {
        ServerCallStreamObserver<FetchAndLockResponse> out =
                (ServerCallStreamObserver<FetchAndLockResponse>) responseObserver;
        StreamSession[] holder = new StreamSession[1];
        StreamSession session = new StreamSession(out, currentUser(), () -> {
            sessions.remove(holder[0]);
            dispatcher.drop(holder[0]); // its waiting requests stop counting against max-pending-requests now
        });
        holder[0] = session;
        sessions.add(session);
        out.setOnCancelHandler(session::cancelled);
        return new StreamObserver<>() {
            @Override
            public void onNext(FetchAndLockRequest request) {
                try {
                    fetcher.validate(request);
                    dispatcher.submit(session, request);
                } catch (RuntimeException e) {
                    session.fail(
                            StatusMapper.toStatus("FetchAndLock", e),
                            e instanceof RequestException r && r.retryLater() ? Trailers.retryLater() : null);
                }
            }

            @Override
            public void onError(Throwable t) {
                // the client cancelled or the transport broke: nothing is waiting any more
                session.cancelled();
            }

            @Override
            public void onCompleted() {
                session.halfClose();
            }
        };
    }

    @Override
    public void complete(CompleteRequest request, StreamObserver<CompleteResponse> out) {
        unary("Complete", out, () -> {
            requireTask(request.getId(), request.getWorkerId());
            var variables = converter.toEngine(request.getVariablesMap(), "variables");
            var localVariables = converter.toEngine(request.getLocalVariablesMap(), "local_variables");
            run(() -> engine.getExternalTaskService()
                    .complete(request.getId(), request.getWorkerId(), variables, localVariables));
            return CompleteResponse.getDefaultInstance();
        });
    }

    @Override
    public void unlock(UnlockRequest request, StreamObserver<UnlockResponse> out) {
        unary("Unlock", out, () -> {
            require(request.getId(), "id");
            run(() -> engine.getExternalTaskService().unlock(request.getId()));
            dispatcher.wake();
            return UnlockResponse.getDefaultInstance();
        });
    }

    @Override
    public void handleFailure(HandleFailureRequest request, StreamObserver<HandleFailureResponse> out) {
        unary("HandleFailure", out, () -> {
            requireTask(request.getId(), request.getWorkerId());
            if (request.getRetries() < 0) {
                throw RequestException.invalid("retries must not be negative");
            }
            if (request.getRetryTimeout() < 0) {
                throw RequestException.invalid("retry_timeout must not be negative");
            }
            run(() -> engine.getExternalTaskService()
                    .handleFailure(
                            request.getId(),
                            request.getWorkerId(),
                            emptyToNull(request.getErrorMessage()),
                            emptyToNull(request.getErrorDetails()),
                            request.getRetries(),
                            request.getRetryTimeout()));
            dispatcher.wake();
            return HandleFailureResponse.getDefaultInstance();
        });
    }

    @Override
    public void handleBpmnError(HandleBpmnErrorRequest request, StreamObserver<HandleBpmnErrorResponse> out) {
        unary("HandleBpmnError", out, () -> {
            requireTask(request.getId(), request.getWorkerId());
            require(request.getErrorCode(), "error_code");
            var variables = converter.toEngine(request.getVariablesMap(), "variables");
            run(() -> engine.getExternalTaskService()
                    .handleBpmnError(
                            request.getId(),
                            request.getWorkerId(),
                            request.getErrorCode(),
                            emptyToNull(request.getErrorMessage()),
                            variables));
            return HandleBpmnErrorResponse.getDefaultInstance();
        });
    }

    @Override
    public void extendLock(ExtendLockRequest request, StreamObserver<ExtendLockResponse> out) {
        unary("ExtendLock", out, () -> {
            requireTask(request.getId(), request.getWorkerId());
            if (request.getDuration() < 1 || request.getDuration() > settings.maxLockDurationMillis()) {
                throw RequestException.invalid(
                        "duration must be between 1 and " + settings.maxLockDurationMillis() + " milliseconds");
            }
            run(() -> engine.getExternalTaskService()
                    .extendLock(request.getId(), request.getWorkerId(), request.getDuration()));
            return ExtendLockResponse.getDefaultInstance();
        });
    }

    @Override
    public void getBinaryVariable(GetBinaryVariableRequest request, StreamObserver<GetBinaryVariableResponse> out) {
        unary("GetBinaryVariable", out, () -> {
            require(request.getExecutionId(), "execution_id");
            require(request.getVariableName(), "variable_name");
            TypedValue value = call(() -> engine.getRuntimeService()
                    .getVariableLocalTyped(request.getExecutionId(), request.getVariableName(), false));
            if (value == null) {
                throw new RequestException(Status.Code.NOT_FOUND, "the execution has no such local variable");
            }
            byte[] data;
            if (value instanceof FileValue file) {
                data = readBounded(file.getValue());
            } else if (ValueType.BYTES.getName().equals(value.getType().getName())
                    && value.getValue() instanceof byte[] bytes) {
                data = bytes;
            } else {
                throw new RequestException(
                        Status.Code.FAILED_PRECONDITION, "the variable is neither a bytes nor a file variable");
            }
            if (data.length > settings.maxBinaryVariableBytes()) {
                throw tooLarge();
            }
            return GetBinaryVariableResponse.newBuilder()
                    .setData(ByteString.copyFrom(data))
                    .build();
        });
    }

    private byte[] readBounded(InputStream in) {
        if (in == null) {
            return new byte[0];
        }
        try (in) {
            byte[] data = in.readNBytes(settings.maxBinaryVariableBytes() + 1);
            if (data.length > settings.maxBinaryVariableBytes()) {
                throw tooLarge();
            }
            return data;
        } catch (IOException e) {
            throw new IllegalStateException("the file content could not be read", e);
        }
    }

    private RequestException tooLarge() {
        return new RequestException(
                Status.Code.RESOURCE_EXHAUSTED,
                "the content is larger than max-binary-variable-bytes (" + settings.maxBinaryVariableBytes() + ")");
    }

    private <T> T call(Supplier<T> action) {
        return AsUser.run(engine, currentUser(), action);
    }

    private void run(Runnable action) {
        AsUser.run(engine, currentUser(), () -> {
            action.run();
            return null;
        });
    }

    private static Optional<AuthenticatedUser> currentUser() {
        Optional<AuthenticatedUser> user = AuthInterceptor.USER.get();
        if (user == null) {
            // the service is only reachable through serviceDefinition(), which installs the interceptor
            throw new IllegalStateException("the call was not authenticated: the AuthInterceptor is missing");
        }
        return user;
    }

    private <T> void unary(String operation, StreamObserver<T> out, Supplier<T> body) {
        T response;
        try {
            response = body.get();
        } catch (RuntimeException e) {
            out.onError(StatusMapper.toStatus(operation, e).asRuntimeException());
            return;
        }
        out.onNext(response);
        out.onCompleted();
    }

    private static void require(String value, String field) {
        if (value.isEmpty()) {
            throw RequestException.invalid(field + " is required");
        }
    }

    private static void requireTask(String id, String workerId) {
        require(id, "id");
        require(workerId, "worker_id");
    }

    private static String emptyToNull(String value) {
        return value.isEmpty() ? null : value;
    }
}
