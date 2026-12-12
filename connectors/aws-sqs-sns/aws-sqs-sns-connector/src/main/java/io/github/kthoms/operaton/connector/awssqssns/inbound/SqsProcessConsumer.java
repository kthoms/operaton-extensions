/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns.inbound;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import io.github.kthoms.operaton.connector.awssqssns.AwsConnection;
import io.github.kthoms.operaton.connector.awssqssns.AwsSqsSnsException;
import io.github.kthoms.operaton.connector.awssqssns.internal.LongText;
import io.github.kthoms.operaton.connector.awssqssns.internal.Values;
import io.github.kthoms.operaton.connector.awssqssns.outbound.MessageAttribute;
import io.github.kthoms.operaton.connector.awssqssns.outbound.OutboundMessage;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.MessageAttributeValue;
import software.amazon.awssdk.services.sqs.model.MessageSystemAttributeName;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;

/**
 * Polls the queue of one {@link InboundSubscription} and applies each message to the engine (start a process,
 * correlate a message).
 *
 * <p>Threading: {@code concurrency} worker threads, each long-polling the queue on the connection's thread-safe SQS
 * client; a message is handled by exactly one thread, the messages of one receive call in order. The instance itself
 * is thread-safe for {@link #start()}, {@link #close()} and the status methods.
 *
 * <p><b>Acknowledgement.</b> A message is deleted only after the engine call succeeded (or the message was
 * dead-lettered or dropped as poison). When the engine call fails, the message is not deleted: its visibility timeout
 * is set to the retry backoff, so it is received again after that time. The attempt number is SQS's {@code
 * ApproximateReceiveCount}, so it holds across restarts and consumers; with {@code maxAttempts} reached the message is
 * poison. The queue's redrive policy ({@code maxReceiveCount} to a dead-letter queue) works independently of this
 * class and is the way to bound retries without {@code maxAttempts}. This yields at-least-once processing: a crash
 * after the engine call and before the delete processes the message again.
 *
 * <p><b>Visibility.</b> The visibility timeout (the subscription's, else the queue's) must exceed the longest engine
 * call. Messages of a receive batch whose visibility timeout is nearly used up before their turn are not processed;
 * they reappear on the queue by themselves. On FIFO queues a failed message holds back the following messages of its
 * group in the same batch (their visibility is set to the retry backoff as well), so the order within a group is kept.
 *
 * <p><b>Shutdown</b> ({@link #close()}): the threads stop after the message in progress. A thread inside a long poll
 * returns when the poll ends (at most the wait time); messages that it receives after the stop was requested are
 * released at once (visibility 0), not processed.
 */
public final class SqsProcessConsumer implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(SqsProcessConsumer.class);

    /** Default time {@link #close()} waits for the workers. */
    public static final Duration DEFAULT_SHUTDOWN_TIMEOUT = Duration.ofSeconds(30);

    /** Message attributes added to a dead-lettered message. */
    public static final String DLQ_REASON = "x-dlq-reason";

    public static final String DLQ_SUBSCRIPTION = "x-dlq-subscription";
    public static final String DLQ_SOURCE_QUEUE = "x-dlq-source-queue";
    public static final String DLQ_MESSAGE_ID = "x-dlq-message-id";

    private static final int DLQ_ATTRIBUTES = 4;
    private static final int MAX_REASON_LENGTH = 1000;
    private static final String GROUP_ID = "MessageGroupId";

    private final InboundSubscription subscription;
    private final AwsConnection connection;
    private final MessageHandler handler;
    private final Duration shutdownTimeout;
    private final List<Worker> workers = new CopyOnWriteArrayList<>();
    private final CountDownLatch stopSignal = new CountDownLatch(1);
    private volatile boolean stopping;
    private boolean started;
    private boolean closed;

    private volatile String queueUrl;
    private volatile String deadLetterUrl;
    private volatile long visibilityMillis;
    private volatile boolean fifo;

    private SqsProcessConsumer(
            InboundSubscription subscription,
            AwsConnection connection,
            MessageHandler handler,
            Duration shutdownTimeout) {
        this.subscription = subscription;
        this.connection = connection;
        this.handler = handler;
        this.shutdownTimeout = shutdownTimeout;
    }

    /**
     * Creates the consumer with the default {@code string-variable-limit} (2000) and no engine configuration: a mapped
     * text over the limit is poison, because without the configuration the consumer cannot tell that the engine can
     * store a JSON object value. Use the overload with the limit and the configuration for that.
     */
    public static SqsProcessConsumer create(
            InboundSubscription subscription,
            AwsConnection connection,
            RuntimeService runtimeService,
            Duration shutdownTimeout) {
        return create(
                subscription,
                connection,
                runtimeService,
                LongText.DEFAULT_STRING_VARIABLE_LIMIT,
                null,
                shutdownTimeout);
    }

    /**
     * Creates the consumer; nothing is started yet.
     *
     * @param subscription the subscription
     * @param connection the AWS connection the subscription polls through
     * @param runtimeService the engine's runtime service
     * @param stringVariableLimit the longest mapped text stored as a string variable, 1 to 4000; a longer one is stored
     *     as a JSON object value (needs Spin JSON in the engine)
     * @param engineConfiguration the configuration of that engine, which says whether it can store a JSON object value
     * @param shutdownTimeout how long {@link #close()} waits for the workers
     * @return the consumer
     */
    public static SqsProcessConsumer create(
            InboundSubscription subscription,
            AwsConnection connection,
            RuntimeService runtimeService,
            int stringVariableLimit,
            ProcessEngineConfigurationImpl engineConfiguration,
            Duration shutdownTimeout) {
        Objects.requireNonNull(subscription, "subscription");
        Objects.requireNonNull(connection, "connection");
        Objects.requireNonNull(runtimeService, "runtimeService");
        Objects.requireNonNull(shutdownTimeout, "shutdownTimeout");
        return new SqsProcessConsumer(
                subscription,
                connection,
                new MessageHandler(subscription, runtimeService, stringVariableLimit, engineConfiguration),
                shutdownTimeout);
    }

    public InboundSubscription subscription() {
        return subscription;
    }

    /**
     * Resolves the queues and starts the worker threads.
     *
     * @throws IllegalStateException when already started or closed, or when the long-poll wait does not fit the
     *     connection's socket timeout
     * @throws AwsSqsSnsException when a queue does not exist or cannot be read
     */
    public synchronized void start() {
        if (started || closed) {
            throw new IllegalStateException(
                    "SQS subscription '%s' is already started or closed".formatted(subscription.name()));
        }
        // a correlating subscription needs a non-public engine method: an engine without it fails here, not per message
        handler.verifyEngine();
        Duration socketTimeout = connection.config().getSocketTimeout();
        if (subscription.waitTime().plusSeconds(5).compareTo(socketTimeout) > 0) {
            throw new IllegalStateException(
                    ("SQS subscription '%s': the long-poll wait time %s needs a socket timeout of at least %s on AWS"
                                    + " connection '%s', but it is %s")
                            .formatted(
                                    subscription.name(),
                                    subscription.waitTime(),
                                    subscription.waitTime().plusSeconds(5),
                                    connection.name(),
                                    socketTimeout));
        }
        queueUrl = connection.queueUrl(subscription.queue());
        fifo = queueUrl.endsWith(".fifo");
        visibilityMillis = resolveVisibilityMillis();
        if (subscription.onPoison() == PoisonHandling.DEAD_LETTER) {
            deadLetterUrl = connection.queueUrl(subscription.deadLetterQueue());
        }
        for (int i = 0; i < subscription.concurrency(); i++) {
            workers.add(new Worker(i));
        }
        started = true;
        workers.forEach(Worker::start);
        LOG.info(
                "SQS subscription '{}' started: queue '{}', {} poller(s), wait {}, visibility {} ms",
                subscription.name(),
                subscription.queue(),
                workers.size(),
                subscription.waitTime(),
                visibilityMillis);
    }

    private long resolveVisibilityMillis() {
        if (subscription.visibilityTimeout() != null) {
            return subscription.visibilityTimeout().toMillis();
        }
        try {
            String value = connection
                    .sqs()
                    .getQueueAttributes(b -> b.queueUrl(queueUrl).attributeNames(QueueAttributeName.VISIBILITY_TIMEOUT))
                    .attributesAsStrings()
                    .get(QueueAttributeName.VISIBILITY_TIMEOUT.toString());
            if (value == null) {
                throw new AwsSqsSnsException("SQS subscription '%s': queue '%s' did not report its visibility timeout"
                        .formatted(subscription.name(), subscription.queue()));
            }
            return Long.parseLong(value) * 1000;
        } catch (SdkException e) {
            throw new AwsSqsSnsException(
                    "SQS subscription '%s': cannot read the attributes of queue '%s': %s"
                            .formatted(subscription.name(), subscription.queue(), e.getMessage()),
                    e);
        }
    }

    /** Whether at least one worker is alive. A worker stops by itself only on an unrecoverable error. */
    public boolean isRunning() {
        return workers.stream().anyMatch(w -> w.thread.isAlive());
    }

    /**
     * The errors of the workers: the last failed receive call of a worker that has not succeeded since, and the
     * unrecoverable error that stopped a worker. Also logged at ERROR.
     *
     * @return the errors, empty when all workers poll normally
     */
    public List<Throwable> failures() {
        List<Throwable> failures = new ArrayList<>();
        for (Worker worker : workers) {
            Throwable failure = worker.failure;
            if (failure != null) {
                failures.add(failure);
            }
        }
        return failures;
    }

    /** Stops the workers gracefully, see the class documentation. Idempotent. */
    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        stopping = true;
        stopSignal.countDown();
        long deadline = System.nanoTime() + shutdownTimeout.toNanos();
        for (Worker worker : workers) {
            try {
                long remaining = Math.max(1, (deadline - System.nanoTime()) / 1_000_000);
                worker.thread.join(remaining);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            if (worker.thread.isAlive()) {
                LOG.warn(
                        "SQS subscription '{}': poller {} did not stop within {}, interrupting",
                        subscription.name(),
                        worker.index,
                        shutdownTimeout);
                worker.thread.interrupt();
            }
        }
        if (started) {
            LOG.info("SQS subscription '{}' stopped", subscription.name());
        }
    }

    private enum Outcome {
        DONE,
        RETRY
    }

    /** One polling thread; the fields are touched only by that thread except the volatile ones. */
    private final class Worker implements Runnable {
        final int index;
        final Thread thread;
        volatile Throwable failure;

        Worker(int index) {
            this.index = index;
            this.thread = new Thread(this, "operaton-sqs-" + subscription.name() + "-" + index);
        }

        void start() {
            thread.start();
        }

        @Override
        public void run() {
            try {
                while (!stopping) {
                    List<Message> messages;
                    try {
                        messages = receive();
                        failure = null;
                    } catch (SdkException e) {
                        if (stopping) {
                            break;
                        }
                        failure = e;
                        LOG.error(
                                "SQS subscription '{}': receiving from queue '{}' failed, retrying in {}",
                                subscription.name(),
                                subscription.queue(),
                                subscription.errorBackoff(),
                                e);
                        if (pause(subscription.errorBackoff())) {
                            break;
                        }
                        continue;
                    }
                    processBatch(messages);
                }
            } catch (Throwable t) {
                failure = t;
                if (stopping) {
                    LOG.warn("SQS subscription '{}': poller {} failed while stopping", subscription.name(), index, t);
                } else {
                    LOG.error(
                            "SQS subscription '{}': poller {} stopped after an unrecoverable error",
                            subscription.name(),
                            index,
                            t);
                }
            }
        }

        /** Waits for the duration; true when the consumer was stopped meanwhile. */
        private boolean pause(Duration duration) {
            try {
                return stopSignal.await(duration.toMillis(), TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return true;
            }
        }

        private List<Message> receive() {
            ReceiveMessageRequest.Builder request = ReceiveMessageRequest.builder()
                    .queueUrl(queueUrl)
                    .maxNumberOfMessages(subscription.maxMessages())
                    .waitTimeSeconds((int) subscription.waitTime().toSeconds())
                    .messageSystemAttributeNames(MessageSystemAttributeName.ALL)
                    .messageAttributeNames("All");
            if (subscription.visibilityTimeout() != null) {
                request.visibilityTimeout((int) subscription.visibilityTimeout().toSeconds());
            }
            return connection.sqs().receiveMessage(request.build()).messages();
        }

        private void processBatch(List<Message> messages) {
            if (messages.isEmpty()) {
                return;
            }
            long receivedAt = System.nanoTime();
            Set<String> blockedGroups = new HashSet<>();
            for (int i = 0; i < messages.size(); i++) {
                Message message = messages.get(i);
                if (stopping) {
                    release(messages.subList(i, messages.size()), Duration.ZERO);
                    return;
                }
                String group = message.attributesAsStrings().get(GROUP_ID);
                if (fifo && blockedGroups.contains(group)) {
                    changeVisibility(message, subscription.retryBackoff());
                    continue;
                }
                long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - receivedAt);
                if (elapsedMillis >= visibilityMillis * 9 / 10) {
                    LOG.warn(
                            "SQS subscription '{}': message {} was not processed in time (visibility timeout {} ms"
                                    + " nearly used up in the batch); it will be received again",
                            subscription.name(),
                            message.messageId(),
                            visibilityMillis);
                    continue;
                }
                if (process(message) == Outcome.DONE) {
                    delete(message);
                } else {
                    changeVisibility(message, subscription.retryBackoff());
                    if (fifo) {
                        blockedGroups.add(group);
                    }
                }
            }
        }

        private Outcome process(Message message) {
            try {
                handler.handle(decode(message));
                return Outcome.DONE;
            } catch (MappingException e) {
                return poison(message, e);
            } catch (RuntimeException e) {
                int count = receiveCount(message);
                if (subscription.maxAttempts() > 0 && count >= subscription.maxAttempts()) {
                    return poison(message, e);
                }
                LOG.warn(
                        "SQS subscription '{}': message {} failed in the engine (receive {}), it is not deleted and"
                                + " will be received again in {}: {}",
                        subscription.name(),
                        message.messageId(),
                        count,
                        subscription.retryBackoff(),
                        e.toString());
                return Outcome.RETRY;
            }
        }

        private int receiveCount(Message message) {
            String value = message.attributesAsStrings().get("ApproximateReceiveCount");
            return value == null ? 1 : Integer.parseInt(value);
        }

        private InboundMessage decode(Message message) {
            Map<String, MessageAttribute> attributes = new HashMap<>();
            message.messageAttributes().forEach((name, value) -> attributes.put(name, toAttribute(value)));
            String body = message.body();
            SnsEnvelope snsEnvelope = null;
            if (subscription.envelope() == MessageEnvelope.SNS) {
                JsonNode root;
                try {
                    root = Values.MAPPER.readTree(body);
                } catch (JsonProcessingException e) {
                    throw new MappingException("message %s: the body is not JSON, so it is no SNS notification: %s"
                            .formatted(message.messageId(), Values.describeJsonError(e)));
                }
                snsEnvelope = SnsEnvelope.parse(root);
                body = snsEnvelope.message();
                attributes.putAll(snsEnvelope.attributes());
            }
            return new InboundMessage(
                    queueUrl, message.messageId(), body, attributes, message.attributesAsStrings(), snsEnvelope);
        }

        private MessageAttribute toAttribute(MessageAttributeValue value) {
            if (value.binaryValue() != null) {
                return new MessageAttribute(
                        value.dataType(), null, value.binaryValue().asByteArray());
            }
            return new MessageAttribute(value.dataType(), value.stringValue(), null);
        }

        private Outcome poison(Message message, RuntimeException reason) {
            if (subscription.onPoison() == PoisonHandling.DELETE) {
                LOG.error(
                        "SQS subscription '{}': message {} dropped as poison: {}",
                        subscription.name(),
                        message.messageId(),
                        reason.toString());
                return Outcome.DONE;
            }
            try {
                sendToDeadLetterQueue(message, reason);
            } catch (SdkException e) {
                LOG.error(
                        "SQS subscription '{}': message {} is poison ({}) but could not be sent to the dead-letter"
                                + " queue '{}'; it is not deleted and will be received again in {}",
                        subscription.name(),
                        message.messageId(),
                        reason.toString(),
                        subscription.deadLetterQueue(),
                        subscription.retryBackoff(),
                        e);
                return Outcome.RETRY;
            }
            LOG.error(
                    "SQS subscription '{}': message {} dead-lettered to '{}': {}",
                    subscription.name(),
                    message.messageId(),
                    subscription.deadLetterQueue(),
                    reason.toString());
            return Outcome.DONE;
        }

        private void sendToDeadLetterQueue(Message message, RuntimeException reason) {
            Map<String, MessageAttributeValue> attributes = new LinkedHashMap<>();
            int room = OutboundMessage.MAX_ATTRIBUTES - DLQ_ATTRIBUTES;
            List<String> dropped = new ArrayList<>();
            for (Map.Entry<String, MessageAttributeValue> entry :
                    message.messageAttributes().entrySet()) {
                if (attributes.size() < room) {
                    attributes.put(entry.getKey(), entry.getValue());
                } else {
                    dropped.add(entry.getKey());
                }
            }
            if (!dropped.isEmpty()) {
                LOG.warn(
                        "SQS subscription '{}': message {} has more message attributes than fit next to the {}"
                                + " dead-letter attributes (SQS allows 10); not copied: {}",
                        subscription.name(),
                        message.messageId(),
                        DLQ_ATTRIBUTES,
                        dropped);
            }
            String text = reason.toString();
            attributes.put(
                    DLQ_REASON,
                    string(text.length() > MAX_REASON_LENGTH ? text.substring(0, MAX_REASON_LENGTH) : text));
            attributes.put(DLQ_SUBSCRIPTION, string(subscription.name()));
            attributes.put(DLQ_SOURCE_QUEUE, string(queueUrl));
            attributes.put(DLQ_MESSAGE_ID, string(message.messageId()));
            SendMessageRequest.Builder request = SendMessageRequest.builder()
                    .queueUrl(deadLetterUrl)
                    .messageBody(message.body())
                    .messageAttributes(attributes);
            if (deadLetterUrl.endsWith(".fifo")) {
                request.messageGroupId(message.attributesAsStrings().getOrDefault(GROUP_ID, "dead-letter"))
                        .messageDeduplicationId(message.messageId());
            }
            connection.sqs().sendMessage(request.build());
        }

        private MessageAttributeValue string(String value) {
            return MessageAttributeValue.builder()
                    .dataType("String")
                    .stringValue(value)
                    .build();
        }

        private void delete(Message message) {
            try {
                connection.sqs().deleteMessage(b -> b.queueUrl(queueUrl).receiptHandle(message.receiptHandle()));
            } catch (SdkException e) {
                LOG.error(
                        "SQS subscription '{}': message {} was processed, but deleting it failed; it will be"
                                + " received and processed again",
                        subscription.name(),
                        message.messageId(),
                        e);
            }
        }

        private void changeVisibility(Message message, Duration visibility) {
            SqsClient sqs = connection.sqs();
            try {
                sqs.changeMessageVisibility(b -> b.queueUrl(queueUrl)
                        .receiptHandle(message.receiptHandle())
                        .visibilityTimeout((int) visibility.toSeconds()));
            } catch (SdkException e) {
                LOG.warn(
                        "SQS subscription '{}': changing the visibility of message {} to {} failed; it becomes"
                                + " visible when its visibility timeout ends",
                        subscription.name(),
                        message.messageId(),
                        visibility,
                        e);
            }
        }

        private void release(List<Message> messages, Duration visibility) {
            messages.forEach(message -> changeVisibility(message, visibility));
        }
    }
}
