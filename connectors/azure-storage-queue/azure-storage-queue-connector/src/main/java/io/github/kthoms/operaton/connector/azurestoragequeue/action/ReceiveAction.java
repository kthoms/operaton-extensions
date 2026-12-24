/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.action;

import io.github.kthoms.operaton.connector.azurestoragequeue.CallDeadline;
import io.github.kthoms.operaton.connector.azurestoragequeue.QueueConnection;
import io.github.kthoms.operaton.connector.azurestoragequeue.QueueConnectionConfig;
import io.github.kthoms.operaton.connector.azurestoragequeue.QueueConnectionRegistry;
import io.github.kthoms.operaton.connector.azurestoragequeue.ReceivedMessage;
import io.github.kthoms.operaton.connector.azurestoragequeue.internal.MessageCodec;
import io.github.kthoms.operaton.connector.azurestoragequeue.internal.Params;
import io.github.kthoms.operaton.connector.azurestoragequeue.internal.QueueNames;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Reads messages from a queue: {@code azure-storage-queue-receive} takes them (they are invisible to other consumers for
 * the visibility timeout and must be deleted with {@code azure-storage-queue-delete}, or they come back), {@code
 * azure-storage-queue-peek} only looks at the front of the queue and changes nothing. Stateless and thread-safe.
 *
 * <table>
 *   <caption>Parameters</caption>
 *   <tr><td>{@code connection}</td><td>name of the connection; default: the default connection</td></tr>
 *   <tr><td>{@code queue}</td><td>required: the queue to read</td></tr>
 *   <tr><td>{@code maxMessages}</td><td>optional: 1 to {@code max-receive-messages} of the connection (at most 32),
 *       default 1</td></tr>
 *   <tr><td>{@code visibilityTimeout}</td><td>receive only: ISO-8601 duration from 1 second to 7 days, default {@code
 *       PT30S}</td></tr>
 * </table>
 *
 * A queue without messages is an empty result, not an error. A message that cannot be decoded (invalid Base64 or UTF-8
 * for a connection with {@code message-encoding: BASE64}) or that is larger than {@code max-body-bytes} fails the call
 * and, for a receive, is made visible again at once together with the others of the call.
 */
public final class ReceiveAction {

    private static final Logger LOG = LoggerFactory.getLogger(ReceiveAction.class);

    public static final String RECEIVE_ID = "azure-storage-queue-receive";
    public static final String PEEK_ID = "azure-storage-queue-peek";

    public static final String CONNECTION = "connection";
    public static final String QUEUE = "queue";
    public static final String MAX_MESSAGES = "maxMessages";
    public static final String VISIBILITY_TIMEOUT = "visibilityTimeout";

    /** The parameters of a receive, in documentation order. */
    public static final List<String> RECEIVE_PARAMETERS = List.of(CONNECTION, QUEUE, MAX_MESSAGES, VISIBILITY_TIMEOUT);

    /** The parameters of a peek, in documentation order. */
    public static final List<String> PEEK_PARAMETERS = List.of(CONNECTION, QUEUE, MAX_MESSAGES);

    /** The default visibility timeout of a receive. */
    public static final Duration DEFAULT_VISIBILITY_TIMEOUT = Duration.ofSeconds(30);

    /** The longest visibility timeout: 7 days. */
    public static final Duration MAX_VISIBILITY_TIMEOUT = Duration.ofDays(7);

    private ReceiveAction() {}

    /**
     * What a receive or peek found.
     *
     * @param connection the connection the messages were read through
     * @param queue the queue name
     * @param messages the messages, possibly none
     * @param deadline the deadline of the action, shared by a later release of the messages
     */
    public record Result(
            QueueConnection connection, String queue, List<QueueMessage> messages, CallDeadline deadline) {}

    /**
     * @param peek {@code true} for peek, {@code false} for receive
     * @param strict whether unknown parameters are an error (the connector) or ignored (the delegate)
     * @throws IllegalArgumentException for a missing or malformed parameter
     */
    public static Result execute(
            QueueConnectionRegistry registry, Map<String, Object> parameters, boolean peek, boolean strict) {
        Objects.requireNonNull(registry, "registry");
        String id = peek ? PEEK_ID : RECEIVE_ID;
        Params params = new Params(id, parameters);
        if (strict) {
            params.requireKnown(Set.copyOf(peek ? PEEK_PARAMETERS : RECEIVE_PARAMETERS));
        }
        QueueConnection connection = registry.connection(params.text(CONNECTION));
        QueueConnectionConfig config = connection.config();
        String queue = QueueNames.check(params.requiredText(QUEUE).trim());
        Integer max = params.integer(MAX_MESSAGES);
        int count = max == null ? 1 : max;
        if (count < 1 || count > config.getMaxReceiveMessages()) {
            throw new IllegalArgumentException("%s: parameter '%s' must be between 1 and %d (max-receive-messages)"
                    .formatted(id, MAX_MESSAGES, config.getMaxReceiveMessages()));
        }
        CallDeadline deadline = connection.deadline();
        List<ReceivedMessage> raw;
        if (peek) {
            raw = connection.peek(queue, count, deadline);
        } else {
            Duration visibility = params.duration(VISIBILITY_TIMEOUT);
            if (visibility == null) {
                visibility = DEFAULT_VISIBILITY_TIMEOUT;
            }
            if (visibility.compareTo(Duration.ofSeconds(1)) < 0 || visibility.compareTo(MAX_VISIBILITY_TIMEOUT) > 0) {
                throw new IllegalArgumentException(
                        "%s: parameter '%s' must be between 1 second and 7 days".formatted(id, VISIBILITY_TIMEOUT));
            }
            raw = connection.receive(queue, count, visibility, deadline);
        }
        List<QueueMessage> messages = new ArrayList<>();
        for (ReceivedMessage message : raw) {
            try {
                messages.add(decode(message, config));
            } catch (IllegalArgumentException e) {
                if (!peek) {
                    release(connection, queue, raw, deadline);
                }
                throw new IllegalArgumentException(
                        "%s: a message of the queue cannot be read: %s".formatted(id, e.getMessage()));
            }
        }
        return new Result(connection, queue, List.copyOf(messages), deadline);
    }

    /**
     * Makes the messages of a receive visible again at once, for a caller that cannot use them. Failures are logged at
     * WARN; the messages then come back when their visibility timeout ends. Every release gets the time that is left of
     * {@code deadline}, so a hanging service cannot hold the caller for more than the call timeout of the action.
     */
    public static void release(
            QueueConnection connection, String queue, List<ReceivedMessage> messages, CallDeadline deadline) {
        for (ReceivedMessage message : messages) {
            if (message.popReceipt() == null) {
                continue;
            }
            try {
                connection.setVisibility(queue, message.messageId(), message.popReceipt(), Duration.ZERO, deadline);
            } catch (RuntimeException e) {
                LOG.warn(
                        "Cannot make message {} visible again ({}); it comes back when its visibility timeout ends",
                        message.messageId(),
                        e.getClass().getSimpleName());
            }
        }
    }

    /**
     * Makes the messages of a receive visible again at once, for a caller that received them and then could not use them
     * (it could not store them). A failure is logged at WARN: the messages then come back when their visibility timeout
     * ends.
     */
    public static void release(Result result) {
        List<ReceivedMessage> raw = new ArrayList<>();
        for (QueueMessage message : result.messages()) {
            raw.add(new ReceivedMessage(
                    message.messageId(), message.popReceipt(), null, message.dequeueCount(), null, null, null));
        }
        release(result.connection(), result.queue(), raw, result.deadline());
    }

    private static QueueMessage decode(ReceivedMessage message, QueueConnectionConfig config) {
        String text = message.text() == null ? "" : message.text();
        if (MessageCodec.wireBytes(text) > config.getMaxBodyBytes()) {
            throw new IllegalArgumentException(
                    "the message is larger than max-body-bytes (" + config.getMaxBodyBytes() + ")");
        }
        String body = MessageCodec.decode(text, config.getMessageEncoding());
        return new QueueMessage(
                message.messageId(),
                message.popReceipt(),
                body,
                message.dequeueCount(),
                message.insertionTime(),
                message.expirationTime(),
                message.timeNextVisible());
    }
}
