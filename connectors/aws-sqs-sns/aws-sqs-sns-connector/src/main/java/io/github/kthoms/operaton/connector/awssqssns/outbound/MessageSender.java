/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns.outbound;

import io.github.kthoms.operaton.connector.awssqssns.AwsConnection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.RejectedExecutionException;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.sns.model.PublishRequest;
import software.amazon.awssdk.services.sns.model.PublishResponse;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;
import software.amazon.awssdk.services.sqs.model.SendMessageResponse;

/**
 * Sends messages to SQS and SNS, immediately or after the engine transaction committed.
 *
 * <p>Thread-safe: holds only the thread-safe failure handler and the {@link AfterCommitDispatcher}; the SDK clients
 * are those of the {@link AwsConnection}.
 *
 * <p><b>Delivery semantics.</b> {@link #sendAfterCommit} registers the send as a transaction listener on {@code
 * COMMITTED}: nothing is sent when the transaction rolls back, and a message is only sent for a state that is
 * durable in the engine database. The listener only queues the send on the bounded sender threads of an {@link
 * AfterCommitDispatcher} and returns: the engine fires {@code COMMITTED} before it closes the command's database
 * connection, so a send inside the listener (the SDK retries transient errors and waits for the answer) would hold
 * that connection and the job thread for as long as AWS is unreachable. The commit and the send are not atomic: if
 * the JVM dies between them, or AWS is unavailable, the message is lost (reported to the {@link
 * DeliveryFailureHandler}); the SDK retries transient errors, so a message may also be delivered although the call
 * reported a timeout. Messages of one transaction are queued in order, and sent in order when the dispatcher has a
 * single thread; with several threads the order of the sends is not defined (a FIFO queue orders by message group
 * only for what reaches it in order). Use an outbox table when that is not acceptable.
 *
 * <p>{@link #close()} drains the queued sends (bounded by the dispatcher's shutdown timeout).
 */
public final class MessageSender implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(MessageSender.class);

    private final DeliveryFailureHandler failureHandler;
    private final AfterCommitDispatcher dispatcher;

    /** A sender with an {@link AfterCommitDispatcher} with the defaults. */
    public MessageSender(DeliveryFailureHandler failureHandler) {
        this(failureHandler, new AfterCommitDispatcher());
    }

    /**
     * @param failureHandler called when an after-commit send fails
     * @param dispatcher the sender threads of after-commit sends; owned by this sender from now on (closed by {@link
     *     #close()})
     */
    public MessageSender(DeliveryFailureHandler failureHandler, AfterCommitDispatcher dispatcher) {
        this.failureHandler = Objects.requireNonNull(failureHandler, "failureHandler");
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher");
    }

    /**
     * Registers the send to run after the current engine transaction committed. Must be called from within an engine
     * command (a delegate, listener, connector).
     *
     * @throws IllegalStateException when there is no current engine command
     */
    public void sendAfterCommit(AwsConnection connection, OutboundMessage message) {
        Objects.requireNonNull(connection, "connection");
        Objects.requireNonNull(message, "message");
        // Operaton 2.2 throws when there is no command, older versions return null
        CommandContext commandContext;
        try {
            commandContext = Context.getCommandContext();
        } catch (IllegalStateException e) {
            throw noCommand(message, e);
        }
        if (commandContext == null) {
            throw noCommand(message, null);
        }
        // The engine fires COMMITTED before it closes the command's database connection: a send in here would hold
        // that connection (and the job thread) for as long as AWS does not answer. Only hand the send over to the
        // bounded sender threads and return.
        AfterCommitBatch.add(
                commandContext,
                new AfterCommitSend(connection, message).description(),
                () -> {
                    try {
                        dispatcher.submit(new AfterCommitSend(connection, message));
                    } catch (RejectedExecutionException e) {
                        failureHandler.onRejected(
                                message,
                                new AwsDeliveryException(
                                        "A message for %s '%s' was not queued for sending: the after-commit queue is full or closed"
                                                .formatted(message.service(), message.destination()),
                                        e));
                    }
                },
                reason -> failureHandler.onRejected(message, new AwsDeliveryException(reason.getMessage(), reason)));
    }

    /** One queued after-commit send; carries what is needed to report it when it cannot be sent. */
    private final class AfterCommitSend implements AfterCommitDispatcher.Task {
        private final AwsConnection connection;
        private final OutboundMessage message;

        AfterCommitSend(AwsConnection connection, OutboundMessage message) {
            this.connection = connection;
            this.message = message;
        }

        @Override
        public void run() {
            try {
                sendNow(connection, message);
            } catch (AwsDeliveryException e) {
                report(e);
            }
        }

        @Override
        public String description() {
            return "Message for %s '%s' via AWS connection '%s'"
                    .formatted(message.service(), message.destination(), connection.name());
        }

        @Override
        public void onAbandoned(RuntimeException reason) {
            report(new AwsDeliveryException(reason.getMessage(), reason));
        }

        private void report(AwsDeliveryException failure) {
            try {
                failureHandler.onFailure(message, failure);
            } catch (RuntimeException | Error handlerFailure) {
                if (handlerFailure instanceof VirtualMachineError vme) {
                    // rethrown, not swallowed: on the abandon path the dispatcher logs it and close() rethrows it
                    // after the last abandoned message; on a sender thread the uncaught-exception handler prints it
                    throw vme;
                }
                // nobody is waiting on a sender thread: the failure of the handler itself must still be visible
                handlerFailure.addSuppressed(failure);
                LOG.error(
                        "The SQS/SNS failure handler failed for the message to {} '{}'",
                        message.service(),
                        message.destination(),
                        handlerFailure);
            }
        }
    }

    private static IllegalStateException noCommand(OutboundMessage message, Throwable cause) {
        return new IllegalStateException(
                "Cannot send to %s '%s' after commit: no engine command is active"
                        .formatted(message.service(), message.destination()),
                cause);
    }

    /**
     * Sends the message now. Not transactional: a rollback of the current engine transaction does not recall it.
     *
     * @throws AwsDeliveryException when AWS rejects the message or cannot be reached
     */
    public PublishResult sendNow(AwsConnection connection, OutboundMessage message) {
        Objects.requireNonNull(connection, "connection");
        Objects.requireNonNull(message, "message");
        try {
            PublishResult result = message.service() == OutboundMessage.Service.SQS
                    ? sendSqs(connection, message)
                    : publishSns(connection, message);
            LOG.debug("Sent {} message {} to '{}'", message.service(), result.messageId(), message.destination());
            return result;
        } catch (SdkException e) {
            throw new AwsDeliveryException(
                    "Sending a message to %s '%s' via AWS connection '%s' failed: %s"
                            .formatted(message.service(), message.destination(), connection.name(), e.getMessage()),
                    e);
        }
    }

    private static PublishResult sendSqs(AwsConnection connection, OutboundMessage message) {
        Map<String, software.amazon.awssdk.services.sqs.model.MessageAttributeValue> attributes = new HashMap<>();
        message.attributes().forEach((name, attribute) -> {
            var value = software.amazon.awssdk.services.sqs.model.MessageAttributeValue.builder()
                    .dataType(attribute.type());
            if (attribute.isBinary()) {
                value.binaryValue(SdkBytes.fromByteArray(attribute.binaryValue()));
            } else {
                value.stringValue(attribute.stringValue());
            }
            attributes.put(name, value.build());
        });
        SendMessageRequest.Builder request = SendMessageRequest.builder()
                .queueUrl(message.destination())
                .messageBody(message.body())
                .messageAttributes(attributes);
        if (message.delaySeconds() != null) {
            request.delaySeconds(message.delaySeconds());
        }
        if (message.groupId() != null) {
            request.messageGroupId(message.groupId());
        }
        if (message.deduplicationId() != null) {
            request.messageDeduplicationId(message.deduplicationId());
        }
        SendMessageResponse response = connection.sqs().sendMessage(request.build());
        return new PublishResult(response.messageId(), response.sequenceNumber());
    }

    private static PublishResult publishSns(AwsConnection connection, OutboundMessage message) {
        Map<String, software.amazon.awssdk.services.sns.model.MessageAttributeValue> attributes = new HashMap<>();
        message.attributes().forEach((name, attribute) -> {
            var value = software.amazon.awssdk.services.sns.model.MessageAttributeValue.builder()
                    .dataType(attribute.type());
            if (attribute.isBinary()) {
                value.binaryValue(SdkBytes.fromByteArray(attribute.binaryValue()));
            } else {
                value.stringValue(attribute.stringValue());
            }
            attributes.put(name, value.build());
        });
        PublishRequest.Builder request = PublishRequest.builder()
                .topicArn(message.destination())
                .message(message.body())
                .messageAttributes(attributes);
        if (message.subject() != null) {
            request.subject(message.subject());
        }
        if (message.groupId() != null) {
            request.messageGroupId(message.groupId());
        }
        if (message.deduplicationId() != null) {
            request.messageDeduplicationId(message.deduplicationId());
        }
        PublishResponse response = connection.sns().publish(request.build());
        return new PublishResult(response.messageId(), response.sequenceNumber());
    }

    /**
     * Sends the queued after-commit messages (at most the dispatcher's shutdown timeout; the rest is reported to the
     * failure handler). Call before the AWS clients are closed.
     */
    @Override
    public void close() {
        dispatcher.close();
    }
}
