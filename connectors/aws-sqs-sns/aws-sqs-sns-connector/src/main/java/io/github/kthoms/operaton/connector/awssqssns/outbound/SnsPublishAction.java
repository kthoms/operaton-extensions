/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns.outbound;

import io.github.kthoms.operaton.connector.awssqssns.AwsConnection;
import io.github.kthoms.operaton.connector.awssqssns.AwsConnectionRegistry;
import io.github.kthoms.operaton.connector.awssqssns.internal.Params;
import io.github.kthoms.operaton.connector.awssqssns.internal.Values;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.operaton.bpm.engine.delegate.DelegateExecution;

/**
 * Turns the parameters of an {@code sns-publish} call (connector input parameters, or the input parameters of the
 * service task for the delegate) into a message and publishes it. Stateless and thread-safe.
 *
 * <table>
 *   <caption>Parameters</caption>
 *   <tr><td>{@code connection}</td><td>name of the AWS connection; default: the default connection</td></tr>
 *   <tr><td>{@code topicArn}</td><td>required</td></tr>
 *   <tr><td>{@code message}</td><td>required: text; maps, lists and beans are written as JSON</td></tr>
 *   <tr><td>{@code subject}</td><td>optional, at most 100 characters</td></tr>
 *   <tr><td>{@code attributes}</td><td>a map of name to value; numbers are sent as Number, byte arrays as Binary,
 *       everything else as String; at most 10 including the process attributes</td></tr>
 *   <tr><td>{@code messageGroupId}</td><td>required for FIFO topics</td></tr>
 *   <tr><td>{@code messageDeduplicationId}</td><td>FIFO topics without content-based deduplication</td></tr>
 *   <tr><td>{@code deliveryMode}</td><td>{@code AFTER_COMMIT} (default) or {@code IMMEDIATE}</td></tr>
 *   <tr><td>{@code processAttributes}</td><td>add the {@code operaton-*} message attributes, default true</td></tr>
 * </table>
 */
public final class SnsPublishAction {

    public static final String ID = "sns-publish";

    public static final String CONNECTION = "connection";
    public static final String TOPIC_ARN = "topicArn";
    public static final String MESSAGE = "message";
    public static final String SUBJECT = "subject";
    public static final String ATTRIBUTES = "attributes";
    public static final String MESSAGE_GROUP_ID = "messageGroupId";
    public static final String MESSAGE_DEDUPLICATION_ID = "messageDeduplicationId";
    public static final String DELIVERY_MODE = "deliveryMode";
    public static final String PROCESS_ATTRIBUTES = "processAttributes";

    /** All parameter names, in documentation order. */
    public static final List<String> PARAMETERS = List.of(
            CONNECTION,
            TOPIC_ARN,
            MESSAGE,
            SUBJECT,
            ATTRIBUTES,
            MESSAGE_GROUP_ID,
            MESSAGE_DEDUPLICATION_ID,
            DELIVERY_MODE,
            PROCESS_ATTRIBUTES);

    private static final Set<String> KNOWN = Set.copyOf(PARAMETERS);

    private SnsPublishAction() {}

    /**
     * Builds and publishes (or schedules) the message.
     *
     * @param registry the connections and the sender
     * @param parameters the parameters, see the class documentation
     * @param execution the current execution for the process attributes; {@code null} outside a process
     * @param strict whether unknown parameters are an error (the connector) or ignored (the delegate, whose
     *     parameters are the task's local variables)
     * @throws IllegalArgumentException for a missing or malformed parameter
     * @throws io.github.kthoms.operaton.connector.awssqssns.AwsSqsSnsException for an unknown connection
     * @throws AwsDeliveryException for a failed {@link DeliveryMode#IMMEDIATE} publish
     */
    public static SendOutcome execute(
            AwsConnectionRegistry registry,
            Map<String, Object> parameters,
            DelegateExecution execution,
            boolean strict) {
        Objects.requireNonNull(registry, "registry");
        Params params = new Params(ID, parameters);
        if (strict) {
            params.requireKnown(KNOWN);
        }
        AwsConnection connection = registry.connection(params.text(CONNECTION));
        OutboundMessage message = buildMessage(params, execution);
        DeliveryMode mode = params.enumValue(DELIVERY_MODE, DeliveryMode.class, DeliveryMode.AFTER_COMMIT);
        return OutboundSupport.deliver(registry.sender(), connection, message, mode);
    }

    /** Builds the message without sending it. */
    public static OutboundMessage buildMessage(Map<String, Object> parameters, DelegateExecution execution) {
        return buildMessage(new Params(ID, parameters), execution);
    }

    private static OutboundMessage buildMessage(Params params, DelegateExecution execution) {
        String topicArn = params.requiredText(TOPIC_ARN);
        if (!topicArn.startsWith("arn:") || !topicArn.contains(":sns:")) {
            throw new IllegalArgumentException(
                    "%s: parameter '%s' must be a topic ARN (arn:aws:sns:<region>:<account>:<name>), got '%s'"
                            .formatted(ID, TOPIC_ARN, topicArn));
        }
        String message = Values.toText(params.raw(MESSAGE));
        if (message == null || message.isEmpty()) {
            throw new IllegalArgumentException("%s: parameter '%s' is required".formatted(ID, MESSAGE));
        }
        return new OutboundMessage(
                OutboundMessage.Service.SNS,
                topicArn,
                message,
                params.text(SUBJECT),
                OutboundSupport.attributes(params, ATTRIBUTES, execution),
                null,
                params.text(MESSAGE_GROUP_ID),
                params.text(MESSAGE_DEDUPLICATION_ID));
    }
}
