/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks.client;

import io.github.kthoms.operaton.plugin.grpcexternaltasks.internal.TlsMaterial;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.CompleteRequest;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.ExtendLockRequest;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.ExternalTaskServiceGrpc;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.GetBinaryVariableRequest;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.HandleBpmnErrorRequest;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.HandleFailureRequest;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.TypedValue;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.UnlockRequest;
import io.grpc.ChannelCredentials;
import io.grpc.Grpc;
import io.grpc.InsecureChannelCredentials;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.StatusRuntimeException;
import io.grpc.TlsChannelCredentials;
import io.grpc.stub.MetadataUtils;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * A small client of the gRPC external task service of the plugin.
 *
 * <pre>{@code
 * try (ExternalTaskClient client = ExternalTaskClient.builder()
 *         .target("localhost:9090").plaintext().bearerToken(token).build()) {
 *     client.subscribe("charge-payment", Duration.ofSeconds(30), (task, context) ->
 *         TaskResult.complete(Map.of("receipt", "r-" + task.value("orderId"))));
 *     // ... run until the application ends
 * }
 * }</pre>
 *
 * <p>A subscription keeps one fetch stream open and asks for as many tasks as it has free handler capacity;
 * the server holds the request without using an engine database connection until tasks exist. Handlers run on
 * the client's own threads. A stream that breaks is reopened with back-off; a stream that the server refuses
 * for a reason that waiting does not fix (UNAUTHENTICATED, PERMISSION_DENIED, INVALID_ARGUMENT, ...) ends the
 * subscription and is reported to the error listener (default: logged at ERROR). The client logs through
 * {@code System.Logger}, so a worker needs no logging dependency. Thread-safe.
 */
public final class ExternalTaskClient implements AutoCloseable {

    private static final System.Logger LOG = System.getLogger(ExternalTaskClient.class.getName());

    private final ManagedChannel channel;
    private final ExternalTaskServiceGrpc.ExternalTaskServiceStub async;
    private final ExternalTaskServiceGrpc.ExternalTaskServiceBlockingStub blocking;
    private final String workerId;
    private final long callTimeoutMillis;
    private final int maxConcurrentTasks;
    private final int defaultRetries;
    private final long retryTimeoutMillis;
    private final long shutdownTimeoutMillis;
    private final Consumer<Throwable> errorListener;
    private final ThreadPoolExecutor handlers;
    private final ScheduledExecutorService scheduler;
    private final List<TopicSubscription> subscriptions = new CopyOnWriteArrayList<>();
    private volatile boolean closed;

    private ExternalTaskClient(Builder b) {
        ChannelCredentials credentials;
        if (b.tls != null) {
            TlsChannelCredentials.Builder tls = TlsChannelCredentials.newBuilder();
            if (b.tls.caCertificate() != null || b.tls.trustStore() != null) {
                tls.trustManager(TlsMaterial.trustManagers(
                        "tls",
                        b.tls.trustStore(),
                        b.tls.trustStorePassword(),
                        b.tls.storeType(),
                        b.tls.caCertificate()));
            }
            if (b.tls.keyStore() != null) {
                tls.keyManager(TlsMaterial.keyManagers(
                        "tls.keyStore", b.tls.keyStore(), b.tls.keyStorePassword(), b.tls.storeType()));
            }
            credentials = tls.build();
        } else {
            credentials = InsecureChannelCredentials.create();
        }
        io.grpc.ManagedChannelBuilder<?> channelBuilder = Grpc.newChannelBuilder(b.target, credentials)
                .maxInboundMessageSize(b.maxInboundMessageBytes)
                .keepAliveTime(30, TimeUnit.SECONDS)
                .keepAliveWithoutCalls(true);
        if (b.bearerToken != null) {
            Metadata headers = new Metadata();
            headers.put(Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER), "Bearer " + b.bearerToken);
            channelBuilder.intercept(MetadataUtils.newAttachHeadersInterceptor(headers));
        }
        this.channel = channelBuilder.build();
        this.async = ExternalTaskServiceGrpc.newStub(channel);
        this.blocking = ExternalTaskServiceGrpc.newBlockingStub(channel);
        this.workerId = b.workerId;
        this.callTimeoutMillis = b.callTimeout.toMillis();
        this.maxConcurrentTasks = b.maxConcurrentTasks;
        this.defaultRetries = b.defaultRetries;
        this.retryTimeoutMillis = b.retryTimeout.toMillis();
        this.shutdownTimeoutMillis = b.shutdownTimeout.toMillis();
        this.errorListener = b.errorListener;
        AtomicInteger n = new AtomicInteger();
        this.handlers = new ThreadPoolExecutor(
                maxConcurrentTasks,
                maxConcurrentTasks,
                30,
                TimeUnit.SECONDS,
                new java.util.concurrent.LinkedBlockingQueue<>(),
                r -> {
                    Thread t = new Thread(r, "operaton-grpc-handler-" + n.incrementAndGet());
                    t.setDaemon(true);
                    return t;
                });
        this.handlers.allowCoreThreadTimeOut(true);
        ScheduledThreadPoolExecutor timer = new ScheduledThreadPoolExecutor(1, r -> {
            Thread t = new Thread(r, "operaton-grpc-client-timer");
            t.setDaemon(true);
            return t;
        });
        timer.setRemoveOnCancelPolicy(true);
        this.scheduler = timer;
    }

    public static Builder builder() {
        return new Builder();
    }

    public String workerId() {
        return workerId;
    }

    /** Subscribes to a topic with the default settings (all variables, no filters). */
    public TopicSubscription subscribe(String topic, Duration lockDuration, TaskHandler handler) {
        return subscribe(TopicSubscription.Spec.of(topic, lockDuration), handler);
    }

    /** Subscribes to a topic; the returned subscription is already fetching. */
    public TopicSubscription subscribe(TopicSubscription.Spec spec, TaskHandler handler) {
        if (closed) {
            throw new IllegalStateException("the client is closed");
        }
        TopicSubscription subscription = new TopicSubscription(this, spec, handler);
        subscriptions.add(subscription);
        subscription.start();
        return subscription;
    }

    // ---- single calls

    public void complete(ExternalTask task, Map<String, Object> variables) {
        complete(task, variables, Map.of());
    }

    public void complete(ExternalTask task, Map<String, Object> variables, Map<String, Object> localVariables) {
        CompleteRequest.Builder request =
                CompleteRequest.newBuilder().setId(task.id()).setWorkerId(workerId);
        request.putAllVariables(messages(variables));
        request.putAllLocalVariables(messages(localVariables));
        call(() -> blocking().complete(request.build()));
    }

    /** Reports a failure; with {@code retries} 0 the engine creates an incident. */
    public void handleFailure(ExternalTask task, String message, String details, int retries, Duration retryTimeout) {
        HandleFailureRequest.Builder request = HandleFailureRequest.newBuilder()
                .setId(task.id())
                .setWorkerId(workerId)
                .setRetries(retries)
                .setRetryTimeout(retryTimeout.toMillis());
        if (message != null) {
            request.setErrorMessage(message);
        }
        if (details != null) {
            request.setErrorDetails(details);
        }
        call(() -> blocking().handleFailure(request.build()));
    }

    public void handleBpmnError(ExternalTask task, String code, String message, Map<String, Object> variables) {
        HandleBpmnErrorRequest.Builder request = HandleBpmnErrorRequest.newBuilder()
                .setId(task.id())
                .setWorkerId(workerId)
                .setErrorCode(code);
        if (message != null) {
            request.setErrorMessage(message);
        }
        request.putAllVariables(messages(variables));
        call(() -> blocking().handleBpmnError(request.build()));
    }

    public void extendLock(ExternalTask task, Duration duration) {
        ExtendLockRequest request = ExtendLockRequest.newBuilder()
                .setId(task.id())
                .setWorkerId(workerId)
                .setDuration(duration.toMillis())
                .build();
        call(() -> blocking().extendLock(request));
    }

    public void unlock(String taskId) {
        UnlockRequest request = UnlockRequest.newBuilder().setId(taskId).build();
        call(() -> blocking().unlock(request));
    }

    public byte[] binaryVariable(String executionId, String name) {
        GetBinaryVariableRequest request = GetBinaryVariableRequest.newBuilder()
                .setExecutionId(executionId)
                .setVariableName(name)
                .build();
        return call(() -> blocking().getBinaryVariable(request)).getData().toByteArray();
    }

    // ---- internals

    String workerIdInternal() {
        return workerId;
    }

    ExternalTaskServiceGrpc.ExternalTaskServiceStub async() {
        return async;
    }

    int maxConcurrentTasks() {
        return maxConcurrentTasks;
    }

    int defaultRetries() {
        return defaultRetries;
    }

    long retryTimeoutMillis() {
        return retryTimeoutMillis;
    }

    ExecutorService handlers() {
        return handlers;
    }

    ScheduledExecutorService scheduler() {
        return scheduler;
    }

    boolean isClosed() {
        return closed;
    }

    void report(Throwable failure) {
        try {
            errorListener.accept(failure);
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.ERROR, "the error listener failed", e);
        }
    }

    static Map<String, TypedValue> messages(Map<String, Object> variables) {
        Map<String, TypedValue> result = new java.util.LinkedHashMap<>();
        variables.forEach((name, value) -> result.put(name, Variable.of(value).toMessage()));
        return result;
    }

    private ExternalTaskServiceGrpc.ExternalTaskServiceBlockingStub blocking() {
        return blocking.withDeadlineAfter(callTimeoutMillis, TimeUnit.MILLISECONDS);
    }

    <T> T call(Supplier<T> call) {
        try {
            return call.get();
        } catch (StatusRuntimeException e) {
            throw new ExternalTaskClientException(e.getStatus());
        }
    }

    TaskContext contextOf(ExternalTask task) {
        return new TaskContext() {
            @Override
            public void extendLock(Duration duration) {
                ExternalTaskClient.this.extendLock(task, duration);
            }

            @Override
            public byte[] binaryVariable(String name) {
                return ExternalTaskClient.this.binaryVariable(task.executionId(), name);
            }
        };
    }

    /** Ends the subscriptions, lets running handlers finish (up to the shutdown timeout) and closes the channel. */
    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        subscriptions.forEach(TopicSubscription::stop);
        scheduler.shutdownNow();
        handlers.shutdown();
        try {
            if (!handlers.awaitTermination(shutdownTimeoutMillis, TimeUnit.MILLISECONDS)) {
                LOG.log(System.Logger.Level.WARNING, "handlers are still running after the shutdown timeout");
                handlers.shutdownNow();
            }
            channel.shutdown();
            if (!channel.awaitTermination(shutdownTimeoutMillis, TimeUnit.MILLISECONDS)) {
                channel.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            channel.shutdownNow();
        }
    }

    /** Builds a client; {@code target} and one of {@code plaintext()} / {@code tls(...)} are required. */
    public static final class Builder {

        private String target;
        private ClientTls tls;
        private boolean plaintext;
        private String bearerToken;
        private String workerId = "worker-" + UUID.randomUUID();
        private int maxInboundMessageBytes = 4 * 1024 * 1024;
        private Duration callTimeout = Duration.ofSeconds(30);
        private int maxConcurrentTasks = 10;
        private int defaultRetries = 3;
        private Duration retryTimeout = Duration.ofSeconds(10);
        private Duration shutdownTimeout = Duration.ofSeconds(30);
        private Consumer<Throwable> errorListener =
                t -> LOG.log(System.Logger.Level.ERROR, "a subscription ended: " + t.getMessage(), t);

        /** {@code host:port} (or any gRPC target such as {@code dns:///host:port}). */
        public Builder target(String target) {
            this.target = target;
            return this;
        }

        /** No TLS. The bearer token, if any, then crosses the network in clear text: use it for loopback only. */
        public Builder plaintext() {
            this.plaintext = true;
            return this;
        }

        public Builder tls(ClientTls tls) {
            this.tls = tls;
            return this;
        }

        /** Sends {@code authorization: Bearer <token>} with every call. */
        public Builder bearerToken(String bearerToken) {
            this.bearerToken = bearerToken;
            return this;
        }

        /** The worker id of locks and results; a random one by default. Use a stable id per worker instance. */
        public Builder workerId(String workerId) {
            this.workerId = workerId;
            return this;
        }

        /** Largest message the client accepts; must be at least the server's. Default 4 MiB. */
        public Builder maxInboundMessageBytes(int maxInboundMessageBytes) {
            this.maxInboundMessageBytes = maxInboundMessageBytes;
            return this;
        }

        /** Deadline of every single call (not of the fetch stream). Default 30 seconds. */
        public Builder callTimeout(Duration callTimeout) {
            this.callTimeout = callTimeout;
            return this;
        }

        /** Handler threads, which is also how many tasks one subscription asks for at a time. Default 10. */
        public Builder maxConcurrentTasks(int maxConcurrentTasks) {
            this.maxConcurrentTasks = maxConcurrentTasks;
            return this;
        }

        /** Retries a task gets the first time a handler throws. Default 3. */
        public Builder defaultRetries(int defaultRetries) {
            this.defaultRetries = defaultRetries;
            return this;
        }

        /** How long a failed task waits before it is fetched again. Default 10 seconds. */
        public Builder retryTimeout(Duration retryTimeout) {
            this.retryTimeout = retryTimeout;
            return this;
        }

        /** How long {@link ExternalTaskClient#close()} waits for running handlers. Default 30 seconds. */
        public Builder shutdownTimeout(Duration shutdownTimeout) {
            this.shutdownTimeout = shutdownTimeout;
            return this;
        }

        /** Told when a subscription ends because the server refused it. Default: logs at ERROR. */
        public Builder errorListener(Consumer<Throwable> errorListener) {
            this.errorListener = errorListener;
            return this;
        }

        public ExternalTaskClient build() {
            if (target == null || target.isBlank()) {
                throw new IllegalArgumentException("target is required");
            }
            if (tls == null && !plaintext) {
                throw new IllegalArgumentException("choose tls(...) or plaintext() explicitly");
            }
            if (tls != null && plaintext) {
                throw new IllegalArgumentException("tls(...) and plaintext() exclude each other");
            }
            if (workerId == null || workerId.isBlank()) {
                throw new IllegalArgumentException("workerId must not be blank");
            }
            if (bearerToken != null && bearerToken.isBlank()) {
                throw new IllegalArgumentException("bearerToken must not be blank");
            }
            if (maxInboundMessageBytes < 1) {
                throw new IllegalArgumentException("maxInboundMessageBytes must be at least 1");
            }
            if (maxConcurrentTasks < 1 || maxConcurrentTasks > 10_000) {
                throw new IllegalArgumentException("maxConcurrentTasks must be between 1 and 10000");
            }
            if (defaultRetries < 1) {
                throw new IllegalArgumentException("defaultRetries must be at least 1");
            }
            positive("callTimeout", callTimeout);
            positive("retryTimeout", retryTimeout);
            positive("shutdownTimeout", shutdownTimeout);
            return new ExternalTaskClient(this);
        }

        private static void positive(String name, Duration value) {
            if (value == null || value.isNegative() || value.isZero()) {
                throw new IllegalArgumentException(name + " must be positive");
            }
        }
    }
}
