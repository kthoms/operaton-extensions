/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus.outbound;

import io.github.kthoms.operaton.connector.azureservicebus.AzureConnection;
import io.github.kthoms.operaton.connector.azureservicebus.AzureConnection.Destination;
import io.github.kthoms.operaton.connector.azureservicebus.AzureConnectionRegistry;
import io.github.kthoms.operaton.connector.azureservicebus.internal.Params;
import io.github.kthoms.operaton.connector.azureservicebus.internal.Values;
import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import org.operaton.bpm.engine.delegate.DelegateExecution;

/**
 * Turns the parameters of a {@code servicebus-send} call (connector input parameters, or the input parameters of the
 * service task for the delegate) into a message and sends it. Stateless and thread-safe.
 *
 * <table>
 *   <caption>Parameters</caption>
 *   <tr><td>{@code connection}</td><td>name of the Azure Service Bus connection; default: the default connection</td></tr>
 *   <tr><td>{@code queue}</td><td>the queue to send to; exactly one of {@code queue} and {@code topic}</td></tr>
 *   <tr><td>{@code topic}</td><td>the topic to send to; its subscriptions receive the message</td></tr>
 *   <tr><td>{@code message}</td><td>required: text; maps, lists and beans are written as JSON</td></tr>
 *   <tr><td>{@code messageId}</td><td>optional: the message id (at most 128 characters); default a random UUID. Use a
 *       business id with duplicate detection on the entity to drop duplicates</td></tr>
 *   <tr><td>{@code subject}, {@code contentType}, {@code correlationId}</td><td>optional message properties</td></tr>
 *   <tr><td>{@code sessionId}</td><td>optional: the session of the message; required by session-enabled entities</td></tr>
 *   <tr><td>{@code timeToLive}</td><td>optional: ISO-8601 duration, for example {@code PT1H}; default the entity's</td></tr>
 *   <tr><td>{@code properties}</td><td>a map of name to value: the application properties; values are sent as
 *       text</td></tr>
 *   <tr><td>{@code deliveryMode}</td><td>{@code AFTER_COMMIT} (default) or {@code IMMEDIATE}</td></tr>
 *   <tr><td>{@code processProperties}</td><td>add the {@code operaton-*} application properties, default true</td></tr>
 * </table>
 */
public final class ServiceBusSendAction {

    public static final String ID = "servicebus-send";

    public static final String CONNECTION = "connection";
    public static final String QUEUE = "queue";
    public static final String TOPIC = "topic";
    public static final String MESSAGE = "message";
    public static final String MESSAGE_ID = "messageId";
    public static final String SUBJECT = "subject";
    public static final String CONTENT_TYPE = "contentType";
    public static final String CORRELATION_ID = "correlationId";
    public static final String SESSION_ID = "sessionId";
    public static final String TIME_TO_LIVE = "timeToLive";
    public static final String PROPERTIES = "properties";
    public static final String DELIVERY_MODE = "deliveryMode";
    public static final String PROCESS_PROPERTIES = "processProperties";

    /** All parameter names, in documentation order. */
    public static final List<String> PARAMETERS = List.of(
            CONNECTION,
            QUEUE,
            TOPIC,
            MESSAGE,
            MESSAGE_ID,
            SUBJECT,
            CONTENT_TYPE,
            CORRELATION_ID,
            SESSION_ID,
            TIME_TO_LIVE,
            PROPERTIES,
            DELIVERY_MODE,
            PROCESS_PROPERTIES);

    private static final Set<String> KNOWN = Set.copyOf(PARAMETERS);

    private ServiceBusSendAction() {}

    /**
     * Builds and sends the message (now or after the commit, by its delivery mode).
     *
     * @param registry the connections and the sender
     * @param parameters the parameters, see the class documentation
     * @param execution the current execution for the process properties; {@code null} outside a process
     * @param strict whether unknown parameters are an error (the connector) or ignored (the delegate, whose
     *     parameters are the task's local variables)
     * @throws IllegalArgumentException for a missing or malformed parameter
     * @throws io.github.kthoms.operaton.connector.azureservicebus.AzureServiceBusException for an unknown connection
     * @throws AzureDeliveryException for a failed {@link DeliveryMode#IMMEDIATE} send
     */
    public static SendOutcome execute(
            AzureConnectionRegistry registry,
            Map<String, Object> parameters,
            DelegateExecution execution,
            boolean strict) {
        return execute(registry, parameters, execution, strict, message -> {});
    }

    /**
     * Like {@link #execute(AzureConnectionRegistry, Map, DelegateExecution, boolean)}, but hands the built message to
     * {@code beforeSend} first. The hook runs before anything is sent, so it can refuse a send whose result could not be
     * stored.
     *
     * @param beforeSend inspects the message before it is sent; an exception it throws stops the send
     */
    public static SendOutcome execute(
            AzureConnectionRegistry registry,
            Map<String, Object> parameters,
            DelegateExecution execution,
            boolean strict,
            Consumer<OutboundMessage> beforeSend) {
        Objects.requireNonNull(registry, "registry");
        Params params = new Params(ID, parameters);
        if (strict) {
            params.requireKnown(KNOWN);
        }
        AzureConnection connection = registry.connection(params.text(CONNECTION));
        OutboundMessage message = buildMessage(params, execution);
        beforeSend.accept(message);
        DeliveryMode mode = params.enumValue(DELIVERY_MODE, DeliveryMode.class, DeliveryMode.AFTER_COMMIT);
        return OutboundSupport.deliver(registry.sender(), connection, message, mode);
    }

    /** Builds the message without sending it. */
    public static OutboundMessage buildMessage(Map<String, Object> parameters, DelegateExecution execution) {
        return buildMessage(new Params(ID, parameters), execution);
    }

    private static OutboundMessage buildMessage(Params params, DelegateExecution execution) {
        String queue = params.text(QUEUE);
        String topic = params.text(TOPIC);
        if ((queue == null) == (topic == null)) {
            throw new IllegalArgumentException(
                    "%s: exactly one of the parameters '%s' and '%s' is required".formatted(ID, QUEUE, TOPIC));
        }
        Destination destination = queue != null ? Destination.queue(queue.trim()) : Destination.topic(topic.trim());
        String message = Values.toText(params.raw(MESSAGE));
        if (message == null || message.isEmpty()) {
            throw new IllegalArgumentException("%s: parameter '%s' is required".formatted(ID, MESSAGE));
        }
        String messageId = params.text(MESSAGE_ID);
        return new OutboundMessage(
                destination,
                messageId != null ? messageId : UUID.randomUUID().toString(),
                message,
                OutboundSupport.properties(params, execution),
                params.text(SUBJECT),
                params.text(CONTENT_TYPE),
                params.text(CORRELATION_ID),
                params.text(SESSION_ID),
                timeToLive(params));
    }

    private static Duration timeToLive(Params params) {
        String text = params.text(TIME_TO_LIVE);
        if (text == null) {
            return null;
        }
        try {
            return Duration.parse(text.trim());
        } catch (DateTimeParseException e) {
            // not chained: the parser quotes the value
            throw new IllegalArgumentException(
                    "%s: parameter '%s' must be an ISO-8601 duration like PT1H".formatted(ID, TIME_TO_LIVE));
        }
    }
}
