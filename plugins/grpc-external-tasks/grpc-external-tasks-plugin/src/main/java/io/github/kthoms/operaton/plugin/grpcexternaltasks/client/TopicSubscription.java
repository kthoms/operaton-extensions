/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks.client;

import io.github.kthoms.operaton.plugin.grpcexternaltasks.internal.Trailers;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.FetchAndLockRequest;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.FetchAndLockResponse;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.LockedTask;
import io.grpc.Status;
import io.grpc.stub.ClientCallStreamObserver;
import io.grpc.stub.ClientResponseObserver;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

/**
 * A running subscription to one topic: one fetch stream with at most one request outstanding, asking for the
 * free handler capacity. Created by {@link ExternalTaskClient#subscribe}.
 */
public final class TopicSubscription implements AutoCloseable {

    private static final System.Logger LOG = System.getLogger(TopicSubscription.class.getName());
    private static final long MAX_BACKOFF_MILLIS = 30_000;

    /** What to fetch. */
    public record Spec(
            String topic,
            Duration lockDuration,
            List<String> variables,
            boolean localVariables,
            String businessKey,
            String processDefinitionKey,
            List<String> tenantIds,
            boolean usePriority) {

        public Spec {
            if (topic == null || topic.isBlank()) {
                throw new IllegalArgumentException("topic is required");
            }
            if (lockDuration == null || lockDuration.isNegative() || lockDuration.isZero()) {
                throw new IllegalArgumentException("lockDuration must be positive");
            }
            variables = List.copyOf(variables);
            tenantIds = List.copyOf(tenantIds);
        }

        /** All variables, no filters. */
        public static Spec of(String topic, Duration lockDuration) {
            return new Spec(topic, lockDuration, List.of(), false, null, null, List.of(), false);
        }

        /** Only these variables ({@code []}: all). */
        public Spec withVariables(String... names) {
            return new Spec(
                    topic,
                    lockDuration,
                    List.of(names),
                    localVariables,
                    businessKey,
                    processDefinitionKey,
                    tenantIds,
                    usePriority);
        }

        public Spec withBusinessKey(String businessKey) {
            return new Spec(
                    topic,
                    lockDuration,
                    variables,
                    localVariables,
                    businessKey,
                    processDefinitionKey,
                    tenantIds,
                    usePriority);
        }

        public Spec withProcessDefinitionKey(String processDefinitionKey) {
            return new Spec(
                    topic,
                    lockDuration,
                    variables,
                    localVariables,
                    businessKey,
                    processDefinitionKey,
                    tenantIds,
                    usePriority);
        }

        public Spec withTenantIds(String... tenantIds) {
            return new Spec(
                    topic,
                    lockDuration,
                    variables,
                    localVariables,
                    businessKey,
                    processDefinitionKey,
                    List.of(tenantIds),
                    usePriority);
        }

        /** Fetch local variables of the task's execution instead of the process variables. */
        public Spec withLocalVariables() {
            return new Spec(
                    topic, lockDuration, variables, true, businessKey, processDefinitionKey, tenantIds, usePriority);
        }

        /** Highest priority first. */
        public Spec withPriority() {
            return new Spec(
                    topic, lockDuration, variables, localVariables, businessKey, processDefinitionKey, tenantIds, true);
        }
    }

    private final ExternalTaskClient client;
    private final Spec spec;
    private final TaskHandler handler;
    private final Object lock = new Object();

    private ClientCallStreamObserver<FetchAndLockRequest> requests;
    private int inFlight;
    private boolean outstanding;
    private boolean stopped;
    private int attempts;
    private long openedAtNanos;

    TopicSubscription(ExternalTaskClient client, Spec spec, TaskHandler handler) {
        this.client = client;
        this.spec = spec;
        this.handler = handler;
    }

    public String topic() {
        return spec.topic();
    }

    void start() {
        open();
    }

    private void open() {
        synchronized (lock) {
            if (stopped) {
                return;
            }
            outstanding = false;
            openedAtNanos = System.nanoTime();
            client.async().fetchAndLock(new ClientResponseObserver<FetchAndLockRequest, FetchAndLockResponse>() {
                @Override
                public void beforeStart(ClientCallStreamObserver<FetchAndLockRequest> stream) {
                    requests = stream;
                }

                @Override
                public void onNext(FetchAndLockResponse response) {
                    TopicSubscription.this.onResponse(response.getTasksList());
                }

                @Override
                public void onError(Throwable t) {
                    TopicSubscription.this.onStreamEnded(t);
                }

                @Override
                public void onCompleted() {
                    TopicSubscription.this.onStreamEnded(Status.UNAVAILABLE
                            .withDescription("the server completed the stream")
                            .asRuntimeException());
                }
            });
            requestMore();
        }
    }

    private void requestMore() {
        synchronized (lock) {
            if (stopped || outstanding || requests == null) {
                return;
            }
            int free = client.maxConcurrentTasks() - inFlight;
            if (free <= 0) {
                return;
            }
            FetchAndLockRequest.Topic.Builder topic = FetchAndLockRequest.Topic.newBuilder()
                    .setTopicName(spec.topic())
                    .setLockDuration(spec.lockDuration().toMillis())
                    .addAllVariables(spec.variables())
                    .setLocalVariables(spec.localVariables())
                    .addAllTenantIdIn(spec.tenantIds());
            if (spec.businessKey() != null) {
                topic.setBusinessKey(spec.businessKey());
            }
            if (spec.processDefinitionKey() != null) {
                topic.setProcessDefinitionKey(spec.processDefinitionKey());
            }
            outstanding = true;
            requests.onNext(FetchAndLockRequest.newBuilder()
                    .setWorkerId(client.workerId())
                    .setUsePriority(spec.usePriority())
                    .setMaxTasks(free)
                    .addTopic(topic)
                    .build());
        }
    }

    private void onResponse(List<LockedTask> tasks) {
        synchronized (lock) {
            outstanding = false;
            attempts = 0;
            inFlight += tasks.size();
        }
        for (LockedTask message : tasks) {
            ExternalTask task = ExternalTask.fromMessage(message);
            try {
                client.handlers().execute(() -> run(task));
            } catch (RejectedExecutionException e) {
                taskFinished();
                unlockQuietly(task); // the client is closing
            }
        }
    }

    private void run(ExternalTask task) {
        try {
            if (client.isClosed()) {
                unlockQuietly(task);
                return;
            }
            TaskResult result;
            try {
                result = handler.handle(task, client.contextOf(task));
            } catch (Throwable t) {
                LOG.log(System.Logger.Level.ERROR, "the handler of " + task + " failed, the task is failed", t);
                int retries = task.retries() > 0 ? task.retries() - 1 : client.defaultRetries();
                // only the class name goes to the engine: the engine stores failure messages
                result = new TaskResult.Failure(t.getClass().getName(), null, retries, client.retryTimeoutMillis());
            }
            if (result == null) {
                result = new TaskResult.Failure(
                        "the handler returned no result",
                        null,
                        Math.max(0, task.retries() - 1),
                        client.retryTimeoutMillis());
            }
            report(task, result);
        } finally {
            taskFinished();
        }
    }

    private void report(ExternalTask task, TaskResult result) {
        try {
            if (result instanceof TaskResult.Complete c) {
                client.complete(task, c.variables(), c.localVariables());
            } else if (result instanceof TaskResult.Failure f) {
                client.handleFailure(
                        task, f.message(), f.details(), f.retries(), Duration.ofMillis(f.retryTimeoutMillis()));
            } else if (result instanceof TaskResult.BpmnError e) {
                client.handleBpmnError(task, e.code(), e.message(), e.variables());
            } else {
                throw new IllegalStateException("a handler returned no result for " + task);
            }
        } catch (RuntimeException e) {
            // the lock was lost, the task is gone or the result could not be sent: the engine decides what happens next
            LOG.log(
                    System.Logger.Level.ERROR,
                    "the result of " + task + " could not be reported: " + e.getMessage(),
                    e);
        }
    }

    private void taskFinished() {
        synchronized (lock) {
            inFlight--;
        }
        requestMore();
    }

    private void unlockQuietly(ExternalTask task) {
        try {
            client.unlock(task.id());
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, task + " could not be unlocked, its lock expires: " + e.getMessage());
        }
    }

    private void onStreamEnded(Throwable t) {
        long delay;
        synchronized (lock) {
            if (stopped) {
                return;
            }
            Status status = Status.fromThrowable(t);
            io.grpc.Metadata trailers = Status.trailersFromThrowable(t);
            boolean retryLater = status.getCode() == Status.Code.RESOURCE_EXHAUSTED
                    && trailers != null
                    && trailers.containsKey(Trailers.RETRY_LATER);
            if (fatal(status.getCode()) && !retryLater) {
                stopped = true;
                client.report(new ExternalTaskClientException(status));
                return;
            }
            if (TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - openedAtNanos) > 30) {
                attempts = 0; // the stream was healthy for a while
            }
            long ceiling = Math.min(MAX_BACKOFF_MILLIS, 1000L << Math.min(attempts, 5));
            delay = ThreadLocalRandom.current().nextLong(ceiling / 2, ceiling + 1);
            attempts++;
            requests = null;
        }
        LOG.log(
                System.Logger.Level.WARNING,
                "the fetch stream of topic {0} ended ({1}), reopening in {2} ms",
                spec.topic(),
                Status.fromThrowable(t).getCode(),
                delay);
        try {
            client.scheduler().schedule(this::open, delay, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException e) {
            // the client is closing
        }
    }

    /**
     * The statuses that end a subscription because waiting does not fix them: UNAUTHENTICATED, PERMISSION_DENIED,
     * INVALID_ARGUMENT, UNIMPLEMENTED, FAILED_PRECONDITION, OUT_OF_RANGE and RESOURCE_EXHAUSTED. The exception is
     * a RESOURCE_EXHAUSTED that carries the server's {@code operaton-retry-later} trailer (the server-wide limit of
     * waiting requests, which clears by itself): that is retried with back-off like UNAVAILABLE.
     */
    private static boolean fatal(Status.Code code) {
        return switch (code) {
            case UNAUTHENTICATED,
                    PERMISSION_DENIED,
                    INVALID_ARGUMENT,
                    UNIMPLEMENTED,
                    FAILED_PRECONDITION,
                    OUT_OF_RANGE,
                    RESOURCE_EXHAUSTED -> true;
            default -> false;
        };
    }

    void stop() {
        ClientCallStreamObserver<FetchAndLockRequest> stream;
        synchronized (lock) {
            if (stopped) {
                return;
            }
            stopped = true;
            stream = requests;
            requests = null;
        }
        if (stream != null) {
            stream.cancel("subscription closed", null);
        }
    }

    /** Stops fetching; running handlers finish. */
    @Override
    public void close() {
        stop();
    }
}
