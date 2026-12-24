/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue;

import com.azure.core.credential.TokenCredential;
import com.azure.core.http.HttpClient;
import com.azure.core.http.jdk.httpclient.JdkHttpClientBuilder;
import com.azure.core.util.ClientOptions;
import com.azure.core.util.Context;
import com.azure.identity.ClientSecretCredentialBuilder;
import com.azure.identity.DefaultAzureCredentialBuilder;
import com.azure.identity.ManagedIdentityCredentialBuilder;
import com.azure.storage.common.StorageSharedKeyCredential;
import com.azure.storage.common.policy.RequestRetryOptions;
import com.azure.storage.common.policy.RetryPolicyType;
import com.azure.storage.queue.QueueAsyncClient;
import com.azure.storage.queue.QueueClient;
import com.azure.storage.queue.QueueClientBuilder;
import com.azure.storage.queue.models.PeekedMessageItem;
import com.azure.storage.queue.models.QueueMessageItem;
import com.azure.storage.queue.models.SendMessageResult;
import io.github.kthoms.operaton.connector.azurestoragequeue.internal.Failures;
import io.github.kthoms.operaton.connector.azurestoragequeue.internal.QueueNames;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;

/**
 * One configured Azure Queue Storage connection: the storage account, the credentials and the client settings from which
 * the clients of the queues are created. Instances are created by {@link QueueConnectionRegistry}.
 *
 * <p>All queue clients of a connection share one HTTP client. Queue clients are cached per queue name and are cheap; the
 * cache is bounded at {@value #MAX_QUEUES} names, because queue names should be a fixed set, not derived from process data. A queue name is checked
 * against the naming rules of the service before a client is created.
 *
 * <p>Every synchronous call has the deadline {@code call-timeout}, the retries of the client included. A failed call is
 * an {@link AzureStorageQueueException} that names the connection, the operation and the HTTP status and error code of
 * the service; the exception of the client library is never chained or logged, because its message quotes the request
 * URL (which may carry a SAS signature) and the service's answer.
 *
 * <p><b>Closing</b> waits, up to {@code call-timeout}, for the after-commit sends still in flight; a send not confirmed by
 * then is reported as failed to the {@code DeliveryFailureHandler} (it may still arrive).
 *
 * <p>Thread-safe: queue clients live in a concurrent map and are created atomically; everything else is immutable.
 */
public final class QueueConnection implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(QueueConnection.class);

    /** The sync and async client of one queue. */
    private record Clients(QueueClient sync, QueueAsyncClient async) {}

    private final String name;
    private final QueueConnectionConfig config;
    private final HttpClient http;
    private final RequestRetryOptions retryOptions;
    private final TokenCredential tokenCredential;
    private final ConcurrentMap<String, Clients> queues = new ConcurrentHashMap<>();
    private final Set<String> ensured = ConcurrentHashMap.newKeySet();
    /** The most distinct queue names one connection serves; names are a fixed set, not process data. */
    public static final int MAX_QUEUES = 256;

    private final java.util.concurrent.atomic.AtomicInteger queueCount =
            new java.util.concurrent.atomic.AtomicInteger();
    private volatile boolean closed;
    private final AtomicBoolean closeStarted = new AtomicBoolean();
    /** After-commit sends in flight, with the failure each is completed with when closing cuts it off. */
    private final Map<CompletableFuture<?>, Supplier<? extends Throwable>> pending = new ConcurrentHashMap<>();

    QueueConnection(String name, QueueConnectionConfig config) {
        this.name = name;
        this.config = config;
        this.http = new JdkHttpClientBuilder()
                .connectionTimeout(config.getConnectTimeout())
                .responseTimeout(config.getCallTimeout())
                .readTimeout(config.getCallTimeout())
                .writeTimeout(config.getCallTimeout())
                .build();
        long callMillis = config.getCallTimeout().toMillis();
        this.retryOptions = new RequestRetryOptions(
                RetryPolicyType.EXPONENTIAL,
                config.getMaxTries(),
                (Integer) (int) Math.max(1, (callMillis + 999) / 1000),
                config.getRetryDelay().toMillis(),
                callMillis,
                null);
        this.tokenCredential = usesIdentity(config) ? tokenCredentialOf(name, config) : null;
        LOG.info("Azure Queue Storage connection '{}' authenticates with {}", name, credentialKind(config));
    }

    /** Which credential a connection uses, for the log (never a value). */
    private static String credentialKind(QueueConnectionConfig config) {
        if (config.getConnectionString() != null) {
            return "the connection string";
        }
        if (config.getAccountKey() != null) {
            return "the shared account key";
        }
        if (config.getSasToken() != null) {
            return "a SAS token";
        }
        if (config.getClientSecret() != null) {
            return "a Microsoft Entra ID client secret";
        }
        if (config.isManagedIdentity()) {
            return "a managed identity";
        }
        return "the DefaultAzureCredential chain of the host (environment, workload identity, managed identity, developer"
                + " sign-in)";
    }

    private static boolean usesIdentity(QueueConnectionConfig config) {
        return config.getConnectionString() == null && config.getAccountKey() == null && config.getSasToken() == null;
    }

    /** The Azure identity credential a connection without key, SAS token or connection string uses. */
    private static TokenCredential tokenCredentialOf(String name, QueueConnectionConfig config) {
        try {
            if (config.getClientSecret() != null) {
                ClientSecretCredentialBuilder builder = new ClientSecretCredentialBuilder()
                        .tenantId(config.getTenantId())
                        .clientId(config.getClientId())
                        .clientSecret(config.getClientSecret());
                if (config.getAuthorityHost() != null) {
                    builder.authorityHost(config.getAuthorityHost());
                }
                return builder.build();
            }
            if (config.isManagedIdentity()) {
                ManagedIdentityCredentialBuilder builder = new ManagedIdentityCredentialBuilder();
                if (config.getClientId() != null) {
                    builder.clientId(config.getClientId());
                }
                return builder.build();
            }
            DefaultAzureCredentialBuilder builder = new DefaultAzureCredentialBuilder();
            if (config.getTenantId() != null) {
                builder.tenantId(config.getTenantId());
            }
            if (config.getClientId() != null) {
                builder.managedIdentityClientId(config.getClientId());
            }
            if (config.getAuthorityHost() != null) {
                builder.authorityHost(config.getAuthorityHost());
            }
            return builder.build();
        } catch (RuntimeException e) {
            // not chained: the message of the client may quote the secret
            throw new AzureStorageQueueException("Azure Queue Storage connection '" + name
                    + "': the Azure identity settings are not valid (" + Failures.reason(e) + ")");
        }
    }

    /** The name this connection is configured under. */
    public String name() {
        return name;
    }

    /**
     * A copy of the validated configuration: changing it does not change this connection, so a caller can never bypass
     * validation through it.
     */
    public QueueConnectionConfig config() {
        return config.copy();
    }

    private QueueClientBuilder builderOf(String queue) {
        QueueClientBuilder builder = new QueueClientBuilder()
                .httpClient(http)
                .retryOptions(retryOptions)
                .clientOptions(new ClientOptions().setApplicationId("operaton-azure-storage-queue"))
                .queueName(queue);
        if (config.getConnectionString() != null) {
            return builder.connectionString(config.getConnectionString());
        }
        String endpoint = config.getEndpoint() != null
                ? config.getEndpoint()
                : "https://" + config.getAccountName() + ".queue.core.windows.net";
        builder.endpoint(endpoint);
        if (config.getAccountKey() != null) {
            return builder.credential(new StorageSharedKeyCredential(config.getAccountName(), config.getAccountKey()));
        }
        if (config.getSasToken() != null) {
            return builder.sasToken(config.getSasToken());
        }
        return builder.credential(tokenCredential);
    }

    private Clients clients(String queue) {
        if (closed) {
            throw new AzureStorageQueueException("Azure Queue Storage connection '" + name + "' is closed");
        }
        QueueNames.check(queue);
        Clients clients = queues.computeIfAbsent(queue, this::createClientsWithinCap);
        if (closed) {
            if (queues.remove(queue, clients)) {
                queueCount.decrementAndGet();
            }
            throw new AzureStorageQueueException("Azure Queue Storage connection '" + name + "' is closed");
        }
        return clients;
    }

    /** Runs inside the map's atomic compute, so concurrent first uses cannot pass the cap. */
    private Clients createClientsWithinCap(String queue) {
        if (queueCount.incrementAndGet() > MAX_QUEUES) {
            queueCount.decrementAndGet();
            throw new AzureStorageQueueException(
                    "Azure Queue Storage connection '" + name + "' already serves " + MAX_QUEUES
                            + " distinct queue names: queue names must be a fixed set, not values from process data");
        }
        try {
            return createClients(queue);
        } catch (RuntimeException e) {
            queueCount.decrementAndGet();
            throw e;
        }
    }

    private Clients createClients(String queue) {
        try {
            QueueClientBuilder builder = builderOf(queue);
            return new Clients(builder.buildClient(), builder.buildAsyncClient());
        } catch (RuntimeException e) {
            // not chained: the message of the client may quote the connection string, which holds the key
            throw new AzureStorageQueueException("Cannot create the client of a queue (Azure Queue Storage connection '"
                    + name + "'): " + Failures.reason(e));
        }
    }

    /**
     * The asynchronous client of a queue, for the after-commit sends.
     *
     * @throws IllegalArgumentException when the name is not a valid queue name
     * @throws AzureStorageQueueException when the connection is closed or the client cannot be created
     */
    public QueueAsyncClient asyncClient(String queue) {
        return clients(queue).async();
    }

    /**
     * Creates the queue when the connection is configured with {@code create-queues} and has not checked it yet; an empty
     * {@link Mono} otherwise. Does not block.
     */
    public Mono<Void> ensureQueueAsync(String queue) {
        if (!config.isCreateQueues() || ensured.contains(queue)) {
            return Mono.empty();
        }
        return clients(queue)
                .async()
                .createIfNotExists()
                .doOnSuccess(created -> ensured.add(queue))
                .then();
    }

    private void ensureQueue(String queue, CallDeadline deadline) {
        if (config.isCreateQueues() && !ensured.contains(queue)) {
            call(
                    "create the queue",
                    () -> clients(queue).sync().createIfNotExistsWithResponse(null, left(deadline), Context.NONE));
            ensured.add(queue);
        }
    }

    /** A deadline for one action: {@code call-timeout} from now. */
    public CallDeadline deadline() {
        return CallDeadline.after(config.getCallTimeout());
    }

    /** The time left of the deadline, as the timeout of the next call; a spent deadline is a timeout failure. */
    private Duration left(CallDeadline deadline) {
        try {
            return deadline.remaining();
        } catch (TimeoutException e) {
            throw new DeadlineExceeded(e);
        }
    }

    /** Thrown inside {@link #call} when the action's deadline is spent; becomes a failure that reads "timeout". */
    private static final class DeadlineExceeded extends RuntimeException {
        private static final long serialVersionUID = 1L;

        DeadlineExceeded(TimeoutException cause) {
            super(cause);
        }
    }

    /**
     * Runs a call of the client library and turns its failure into an {@link AzureStorageQueueException} without the
     * library's message.
     */
    private <T> T call(String operation, Supplier<T> call) {
        try {
            return call.get();
        } catch (AzureStorageQueueException e) {
            throw e;
        } catch (RuntimeException e) {
            // an IllegalArgumentException of the library is sanitized as well: the connector's own argument checks
            // run before the call (checkArguments)
            throw failure(operation, e);
        }
    }

    AzureStorageQueueException failure(String operation, Throwable cause) {
        return new AzureStorageQueueException(
                "Azure Queue Storage connection '" + name + "': " + operation + " failed: " + Failures.reason(cause));
    }

    /**
     * Receives up to {@code max} messages. They are invisible to other consumers for {@code visibility}.
     *
     * @throws IllegalArgumentException for an invalid queue name or count
     * @throws AzureStorageQueueException when the call fails; an empty queue is an empty list
     */
    public List<ReceivedMessage> receive(String queue, int max, Duration visibility) {
        return receive(queue, max, visibility, deadline());
    }

    /** As {@link #receive(String, int, Duration)}; the creation of the queue and the receive share {@code deadline}. */
    public List<ReceivedMessage> receive(String queue, int max, Duration visibility, CallDeadline deadline) {
        QueueNames.check(queue);
        checkMax(max);
        ensureQueue(queue, deadline);
        return call("receive", () -> {
            List<ReceivedMessage> messages = new ArrayList<>();
            for (QueueMessageItem item :
                    clients(queue).sync().receiveMessages(max, visibility, left(deadline), Context.NONE)) {
                messages.add(new ReceivedMessage(
                        item.getMessageId(),
                        item.getPopReceipt(),
                        item.getMessageText(),
                        item.getDequeueCount(),
                        instant(item.getInsertionTime()),
                        instant(item.getExpirationTime()),
                        instant(item.getTimeNextVisible())));
                if (messages.size() >= max) {
                    break;
                }
            }
            return messages;
        });
    }

    /**
     * Reads up to {@code max} messages from the front of the queue without changing them.
     *
     * @throws IllegalArgumentException for an invalid queue name or count
     * @throws AzureStorageQueueException when the call fails; an empty queue is an empty list
     */
    public List<ReceivedMessage> peek(String queue, int max) {
        return peek(queue, max, deadline());
    }

    /** As {@link #peek(String, int)}; the creation of the queue and the peek share {@code deadline}. */
    public List<ReceivedMessage> peek(String queue, int max, CallDeadline deadline) {
        QueueNames.check(queue);
        checkMax(max);
        ensureQueue(queue, deadline);
        return call("peek", () -> {
            List<ReceivedMessage> messages = new ArrayList<>();
            for (PeekedMessageItem item : clients(queue).sync().peekMessages(max, left(deadline), Context.NONE)) {
                messages.add(new ReceivedMessage(
                        item.getMessageId(),
                        null,
                        item.getMessageText(),
                        item.getDequeueCount(),
                        instant(item.getInsertionTime()),
                        instant(item.getExpirationTime()),
                        null));
                if (messages.size() >= max) {
                    break;
                }
            }
            return messages;
        });
    }

    /**
     * Deletes a received message.
     *
     * @return {@code true} when deleted; {@code false} when the service no longer knows the message or the pop receipt
     *     (the visibility timeout ran out and the message was received again, or it was deleted)
     * @throws AzureStorageQueueException for any other failure
     */
    public boolean delete(String queue, String messageId, String popReceipt) {
        return delete(queue, messageId, popReceipt, deadline());
    }

    /** As {@link #delete(String, String, String)}; the creation of the queue and the delete share {@code deadline}. */
    public boolean delete(String queue, String messageId, String popReceipt, CallDeadline deadline) {
        QueueNames.check(queue);
        ensureQueue(queue, deadline);
        try {
            clients(queue).sync().deleteMessageWithResponse(messageId, popReceipt, left(deadline), Context.NONE);
            return true;
        } catch (AzureStorageQueueException e) {
            throw e;
        } catch (RuntimeException e) {
            if (isGone(e)) {
                return false;
            }
            throw failure("delete", e);
        }
    }

    /**
     * Sets when a received message becomes visible again; zero makes it visible at once.
     *
     * @return {@code true} when changed; {@code false} when the service no longer knows the message or the pop receipt
     */
    public boolean setVisibility(String queue, String messageId, String popReceipt, Duration visibility) {
        return setVisibility(queue, messageId, popReceipt, visibility, deadline());
    }

    /** As {@link #setVisibility(String, String, String, Duration)}, within {@code deadline}. */
    public boolean setVisibility(
            String queue, String messageId, String popReceipt, Duration visibility, CallDeadline deadline) {
        QueueNames.check(queue);
        try {
            clients(queue)
                    .sync()
                    .updateMessageWithResponse(messageId, popReceipt, null, visibility, left(deadline), Context.NONE);
            return true;
        } catch (AzureStorageQueueException e) {
            throw e;
        } catch (RuntimeException e) {
            if (isGone(e)) {
                return false;
            }
            throw failure("update the visibility of a message", e);
        }
    }

    /**
     * Adds a text to a queue and waits for the answer (the consumer's move to a poison queue).
     *
     * @return the id the service assigned
     */
    public String send(String queue, String wireText) {
        CallDeadline deadline = deadline();
        QueueNames.check(queue);
        ensureQueue(queue, deadline);
        return call("send", () -> {
            SendMessageResult result = clients(queue)
                    .sync()
                    .sendMessageWithResponse(wireText, null, null, left(deadline), Context.NONE)
                    .getValue();
            return result.getMessageId();
        });
    }

    /**
     * Checks that a queue exists and can be read, to fail at startup and not when the first message should arrive. Peeks
     * one message (the message stays where it is).
     *
     * @throws AzureStorageQueueException when the queue does not exist, access is denied or the account is unreachable
     */
    public void requireReadable(String queue, Duration timeout) {
        QueueNames.check(queue);
        CallDeadline deadline = CallDeadline.after(timeout);
        try {
            ensureQueue(queue, deadline);
            clients(queue)
                    .sync()
                    .peekMessages(1, left(deadline), Context.NONE)
                    .iterator()
                    .hasNext();
        } catch (AzureStorageQueueException e) {
            throw e;
        } catch (RuntimeException e) {
            throw failure("check the queue", e);
        }
    }

    static boolean isGone(Throwable e) {
        // a 404 QueueNotFound is the queue missing, not the message: that stays a failure
        String code = Failures.errorCode(e);
        // a 404 without a code (a proxy, a gateway) is a failure, not a gone message
        return "PopReceiptMismatch".equals(code) || "MessageNotFound".equals(code);
    }

    private void checkMax(int max) {
        if (max < 1 || max > config.getMaxReceiveMessages()) {
            throw new IllegalArgumentException("the number of messages must be between 1 and "
                    + config.getMaxReceiveMessages() + " (max-receive-messages of the connection)");
        }
    }

    private static java.time.Instant instant(OffsetDateTime time) {
        return time == null ? null : time.toInstant();
    }

    /**
     * Registers an after-commit send in flight, so that {@link #close()} waits for it and, when the wait runs out,
     * completes it with the given failure (which reports it). Not API.
     */
    public void track(CompletableFuture<?> send, Supplier<? extends Throwable> failureOnClose) {
        pending.put(send, failureOnClose);
        send.whenComplete((result, failure) -> pending.remove(send));
    }

    @Override
    public void close() {
        if (!closeStarted.compareAndSet(false, true)) {
            return;
        }
        drain(config.getCallTimeout());
        closed = true;
        failPending();
        queues.clear();
        queueCount.set(0);
    }

    /** Waits until no after-commit send is in flight, at most {@code bound}. */
    private void drain(Duration bound) {
        long deadline = System.nanoTime() + bound.toNanos();
        while (!pending.isEmpty()) {
            long left = deadline - System.nanoTime();
            if (left <= 0) {
                return;
            }
            CompletableFuture<?>[] waiting = pending.keySet().toArray(new CompletableFuture<?>[0]);
            try {
                CompletableFuture.allOf(waiting).get(left, TimeUnit.NANOSECONDS);
            } catch (ExecutionException e) {
                // a failed send was reported by its own listener; keep waiting for the others
                LOG.debug("An after-commit send of Azure Queue Storage connection '{}' failed while closing", name);
            } catch (TimeoutException e) {
                return;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /** Completes the sends that are still in flight with their failure, which reports each of them. */
    private void failPending() {
        List<Map.Entry<CompletableFuture<?>, Supplier<? extends Throwable>>> left = List.copyOf(pending.entrySet());
        if (left.isEmpty()) {
            return;
        }
        LOG.error(
                "Azure Queue Storage connection '{}' closes with {} after-commit message(s) that the service did not"
                        + " confirm within {}; each is reported as failed to the delivery failure handler and may still"
                        + " arrive or be lost",
                name,
                left.size(),
                config.getCallTimeout());
        for (Map.Entry<CompletableFuture<?>, Supplier<? extends Throwable>> entry : left) {
            entry.getKey().completeExceptionally(entry.getValue().get());
        }
    }
}
