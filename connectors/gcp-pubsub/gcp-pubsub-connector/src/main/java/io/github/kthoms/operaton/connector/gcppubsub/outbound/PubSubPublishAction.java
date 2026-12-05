/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub.outbound;

import io.github.kthoms.operaton.connector.gcppubsub.GcpConnection;
import io.github.kthoms.operaton.connector.gcppubsub.GcpConnectionRegistry;
import io.github.kthoms.operaton.connector.gcppubsub.internal.Params;
import io.github.kthoms.operaton.connector.gcppubsub.internal.Values;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.operaton.bpm.engine.delegate.DelegateExecution;

/**
 * Turns the parameters of a {@code pubsub-publish} call (connector input parameters, or the input parameters of the
 * service task for the delegate) into a message and publishes it. Stateless and thread-safe.
 *
 * <table>
 *   <caption>Parameters</caption>
 *   <tr><td>{@code connection}</td><td>name of the Google Cloud connection; default: the default connection</td></tr>
 *   <tr><td>{@code topic}</td><td>required: a topic name (resolved in the connection's project) or {@code
 *       projects/<project>/topics/<topic>}</td></tr>
 *   <tr><td>{@code message}</td><td>required: text; maps, lists and beans are written as JSON</td></tr>
 *   <tr><td>{@code attributes}</td><td>a map of name to value; values are sent as text; at most 100 including the
 *       process attributes</td></tr>
 *   <tr><td>{@code orderingKey}</td><td>optional: messages with the same key are delivered in publish order (the
 *       subscription must have message ordering enabled)</td></tr>
 *   <tr><td>{@code deliveryMode}</td><td>{@code AFTER_COMMIT} (default) or {@code IMMEDIATE}</td></tr>
 *   <tr><td>{@code processAttributes}</td><td>add the {@code operaton-*} message attributes, default true</td></tr>
 * </table>
 */
public final class PubSubPublishAction {

    public static final String ID = "pubsub-publish";

    public static final String CONNECTION = "connection";
    public static final String TOPIC = "topic";
    public static final String MESSAGE = "message";
    public static final String ATTRIBUTES = "attributes";
    public static final String ORDERING_KEY = "orderingKey";
    public static final String DELIVERY_MODE = "deliveryMode";
    public static final String PROCESS_ATTRIBUTES = "processAttributes";

    /** All parameter names, in documentation order. */
    public static final List<String> PARAMETERS =
            List.of(CONNECTION, TOPIC, MESSAGE, ATTRIBUTES, ORDERING_KEY, DELIVERY_MODE, PROCESS_ATTRIBUTES);

    private static final Set<String> KNOWN = Set.copyOf(PARAMETERS);

    private PubSubPublishAction() {}

    /**
     * Builds and publishes (or schedules) the message.
     *
     * @param registry the connections and the sender
     * @param parameters the parameters, see the class documentation
     * @param execution the current execution for the process attributes; {@code null} outside a process
     * @param strict whether unknown parameters are an error (the connector) or ignored (the delegate, whose
     *     parameters are the task's local variables)
     * @throws IllegalArgumentException for a missing or malformed parameter
     * @throws io.github.kthoms.operaton.connector.gcppubsub.GcpPubSubException for an unknown connection
     * @throws GcpDeliveryException for a failed {@link DeliveryMode#IMMEDIATE} publish
     */
    public static SendOutcome execute(
            GcpConnectionRegistry registry,
            Map<String, Object> parameters,
            DelegateExecution execution,
            boolean strict) {
        Objects.requireNonNull(registry, "registry");
        Params params = new Params(ID, parameters);
        if (strict) {
            params.requireKnown(KNOWN);
        }
        GcpConnection connection = registry.connection(params.text(CONNECTION));
        OutboundMessage message = buildMessage(connection, params, execution);
        DeliveryMode mode = params.enumValue(DELIVERY_MODE, DeliveryMode.class, DeliveryMode.AFTER_COMMIT);
        return OutboundSupport.deliver(registry.sender(), connection, message, mode);
    }

    /** Builds the message without publishing it. */
    public static OutboundMessage buildMessage(
            GcpConnection connection, Map<String, Object> parameters, DelegateExecution execution) {
        return buildMessage(connection, new Params(ID, parameters), execution);
    }

    private static OutboundMessage buildMessage(GcpConnection connection, Params params, DelegateExecution execution) {
        String topic = connection.topic(params.requiredText(TOPIC)).toString();
        String message = Values.toText(params.raw(MESSAGE));
        if (message == null || message.isEmpty()) {
            throw new IllegalArgumentException("%s: parameter '%s' is required".formatted(ID, MESSAGE));
        }
        return new OutboundMessage(
                topic, message, OutboundSupport.attributes(params, execution), params.text(ORDERING_KEY));
    }
}
