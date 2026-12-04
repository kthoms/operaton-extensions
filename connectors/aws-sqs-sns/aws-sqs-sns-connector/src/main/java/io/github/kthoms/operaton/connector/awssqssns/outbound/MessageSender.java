/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns.outbound;

import io.github.kthoms.operaton.connector.awssqssns.AwsConnection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.impl.cfg.TransactionState;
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
 * <p>Thread-safe: holds only the thread-safe failure handler; the SDK clients are those of the {@link
 * AwsConnection}.
 *
 * <p><b>Delivery semantics.</b> {@link #sendAfterCommit} registers the send as a transaction listener on {@code
 * COMMITTED}: nothing is sent when the transaction rolls back, and a message is only sent for a state that is
 * durable in the engine database. The send is synchronous. The commit and the send are not atomic: if the JVM dies
 * between them, or AWS is unavailable, the message is lost (reported to the {@link DeliveryFailureHandler}); the SDK
 * retries transient errors, so a message may also be delivered although the call reported a timeout. Use an outbox
 * table when that is not acceptable.
 */
public final class MessageSender {

    private static final Logger LOG = LoggerFactory.getLogger(MessageSender.class);

    private final DeliveryFailureHandler failureHandler;

    public MessageSender(DeliveryFailureHandler failureHandler) {
        this.failureHandler = Objects.requireNonNull(failureHandler, "failureHandler");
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
        commandContext.getTransactionContext().addTransactionListener(TransactionState.COMMITTED, ctx -> {
            try {
                sendNow(connection, message);
            } catch (AwsDeliveryException e) {
                failureHandler.onFailure(message, e);
            }
        });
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
}
