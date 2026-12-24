/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.action;

import io.github.kthoms.operaton.connector.azurestoragequeue.QueueConnection;
import io.github.kthoms.operaton.connector.azurestoragequeue.QueueConnectionRegistry;
import io.github.kthoms.operaton.connector.azurestoragequeue.internal.Params;
import io.github.kthoms.operaton.connector.azurestoragequeue.internal.QueueNames;
import io.github.kthoms.operaton.connector.azurestoragequeue.internal.Values;
import io.github.kthoms.operaton.connector.azurestoragequeue.outbound.DeliveryMode;
import io.github.kthoms.operaton.connector.azurestoragequeue.outbound.OutboundMessage;
import io.github.kthoms.operaton.connector.azurestoragequeue.outbound.SendOutcome;
import io.github.kthoms.operaton.connector.azurestoragequeue.outbound.SendResult;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Turns the parameters of an {@code azure-storage-queue-send} call (connector input parameters, or the input parameters
 * of the service task for the delegate) into a message and sends it. Stateless and thread-safe.
 *
 * <table>
 *   <caption>Parameters</caption>
 *   <tr><td>{@code connection}</td><td>name of the connection; default: the default connection</td></tr>
 *   <tr><td>{@code queue}</td><td>required: the queue to send to</td></tr>
 *   <tr><td>{@code message}</td><td>required: text; maps, lists and beans are written as JSON</td></tr>
 *   <tr><td>{@code visibilityTimeout}</td><td>optional: ISO-8601 duration, 0 to 7 days, for example {@code PT10M}: the
 *       message becomes visible to consumers after it; default none</td></tr>
 *   <tr><td>{@code timeToLive}</td><td>optional: ISO-8601 duration, for example {@code PT1H}, or {@code never}; default
 *       the service's 7 days</td></tr>
 *   <tr><td>{@code deliveryMode}</td><td>{@code AFTER_COMMIT} (default) or {@code IMMEDIATE}</td></tr>
 * </table>
 */
public final class SendAction {

    public static final String ID = "azure-storage-queue-send";

    public static final String CONNECTION = "connection";
    public static final String QUEUE = "queue";
    public static final String MESSAGE = "message";
    public static final String VISIBILITY_TIMEOUT = "visibilityTimeout";
    public static final String TIME_TO_LIVE = "timeToLive";
    public static final String DELIVERY_MODE = "deliveryMode";

    /** All parameter names, in documentation order. */
    public static final List<String> PARAMETERS =
            List.of(CONNECTION, QUEUE, MESSAGE, VISIBILITY_TIMEOUT, TIME_TO_LIVE, DELIVERY_MODE);

    private static final Set<String> KNOWN = Set.copyOf(PARAMETERS);

    private SendAction() {}

    /**
     * Builds and sends the message (now or after the commit, by its delivery mode).
     *
     * @param registry the connections and the sender
     * @param parameters the parameters, see the class documentation
     * @param strict whether unknown parameters are an error (the connector) or ignored (the delegate, whose parameters
     *     are the task's local variables)
     * @param beforeSend inspects the message before it is sent; an exception it throws stops the send
     * @throws IllegalArgumentException for a missing or malformed parameter
     */
    public static SendOutcome execute(
            QueueConnectionRegistry registry,
            Map<String, Object> parameters,
            boolean strict,
            Consumer<OutboundMessage> beforeSend) {
        Objects.requireNonNull(registry, "registry");
        Params params = new Params(ID, parameters);
        if (strict) {
            params.requireKnown(KNOWN);
        }
        QueueConnection connection = registry.connection(params.text(CONNECTION));
        OutboundMessage message = buildMessage(params);
        beforeSend.accept(message);
        DeliveryMode mode = params.enumValue(DELIVERY_MODE, DeliveryMode.class, DeliveryMode.AFTER_COMMIT);
        if (mode == DeliveryMode.IMMEDIATE) {
            SendResult result = registry.sender().sendNow(connection, message);
            return new SendOutcome(mode, message.queue(), true, result);
        }
        registry.sender().sendAfterCommit(connection, message);
        return new SendOutcome(mode, message.queue(), false, null);
    }

    private static OutboundMessage buildMessage(Params params) {
        String queue = QueueNames.check(requiredQueue(params));
        String message = Values.toText(params.raw(MESSAGE));
        if (message == null || message.isEmpty()) {
            throw new IllegalArgumentException("%s: parameter '%s' is required".formatted(ID, MESSAGE));
        }
        Duration visibility = params.duration(VISIBILITY_TIMEOUT);
        String ttlText = params.text(TIME_TO_LIVE);
        Duration ttl = ttlText != null && ttlText.trim().equalsIgnoreCase("never")
                ? OutboundMessage.NEVER
                : params.duration(TIME_TO_LIVE);
        try {
            return new OutboundMessage(queue, message, visibility, ttl);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("%s: %s".formatted(ID, e.getMessage()));
        }
    }

    private static String requiredQueue(Params params) {
        return params.requiredText(QUEUE).trim();
    }
}
