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
 * Turns the parameters of an {@code sqs-send} call (connector input parameters, or the input parameters of the
 * service task for the delegate) into a message and sends it. Stateless and thread-safe.
 *
 * <table>
 *   <caption>Parameters</caption>
 *   <tr><td>{@code connection}</td><td>name of the AWS connection; default: the default connection</td></tr>
 *   <tr><td>{@code queue}</td><td>required: a queue name or a queue URL</td></tr>
 *   <tr><td>{@code body}</td><td>required: text; maps, lists and beans are written as JSON</td></tr>
 *   <tr><td>{@code attributes}</td><td>a map of name to value; numbers are sent as Number, byte arrays as Binary,
 *       everything else as String; at most 10 including the process attributes</td></tr>
 *   <tr><td>{@code delaySeconds}</td><td>0 to 900, not for FIFO queues</td></tr>
 *   <tr><td>{@code messageGroupId}</td><td>required for FIFO queues</td></tr>
 *   <tr><td>{@code messageDeduplicationId}</td><td>FIFO queues without content-based deduplication</td></tr>
 *   <tr><td>{@code deliveryMode}</td><td>{@code AFTER_COMMIT} (default) or {@code IMMEDIATE}</td></tr>
 *   <tr><td>{@code processAttributes}</td><td>add the {@code operaton-*} message attributes, default true</td></tr>
 * </table>
 */
public final class SqsSendAction {

    public static final String ID = "sqs-send";

    public static final String CONNECTION = "connection";
    public static final String QUEUE = "queue";
    public static final String BODY = "body";
    public static final String ATTRIBUTES = "attributes";
    public static final String DELAY_SECONDS = "delaySeconds";
    public static final String MESSAGE_GROUP_ID = "messageGroupId";
    public static final String MESSAGE_DEDUPLICATION_ID = "messageDeduplicationId";
    public static final String DELIVERY_MODE = "deliveryMode";
    public static final String PROCESS_ATTRIBUTES = "processAttributes";

    /** All parameter names, in documentation order. */
    public static final List<String> PARAMETERS = List.of(
            CONNECTION,
            QUEUE,
            BODY,
            ATTRIBUTES,
            DELAY_SECONDS,
            MESSAGE_GROUP_ID,
            MESSAGE_DEDUPLICATION_ID,
            DELIVERY_MODE,
            PROCESS_ATTRIBUTES);

    private static final Set<String> KNOWN = Set.copyOf(PARAMETERS);

    private SqsSendAction() {}

    /**
     * Builds and sends (or schedules) the message.
     *
     * @param registry the connections and the sender
     * @param parameters the parameters, see the class documentation
     * @param execution the current execution for the process attributes; {@code null} outside a process
     * @param strict whether unknown parameters are an error (the connector) or ignored (the delegate, whose
     *     parameters are the task's local variables)
     * @throws IllegalArgumentException for a missing or malformed parameter
     * @throws io.github.kthoms.operaton.connector.awssqssns.AwsSqsSnsException for an unknown connection or queue
     * @throws AwsDeliveryException for a failed {@link DeliveryMode#IMMEDIATE} send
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
        String queueUrl = connection.queueUrl(params.requiredText(QUEUE));
        OutboundMessage message = buildMessage(queueUrl, params, execution);
        DeliveryMode mode = params.enumValue(DELIVERY_MODE, DeliveryMode.class, DeliveryMode.AFTER_COMMIT);
        return OutboundSupport.deliver(registry.sender(), connection, message, mode);
    }

    /** Builds the message for a queue URL without sending it. */
    public static OutboundMessage buildMessage(
            String queueUrl, Map<String, Object> parameters, DelegateExecution execution) {
        return buildMessage(queueUrl, new Params(ID, parameters), execution);
    }

    private static OutboundMessage buildMessage(String queueUrl, Params params, DelegateExecution execution) {
        String body = Values.toText(params.raw(BODY));
        if (body == null || body.isEmpty()) {
            throw new IllegalArgumentException("%s: parameter '%s' is required".formatted(ID, BODY));
        }
        return new OutboundMessage(
                OutboundMessage.Service.SQS,
                queueUrl,
                body,
                null,
                OutboundSupport.attributes(params, ATTRIBUTES, execution),
                params.integer(DELAY_SECONDS),
                params.text(MESSAGE_GROUP_ID),
                params.text(MESSAGE_DEDUPLICATION_ID));
    }
}
