/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs.outbound;

import io.github.kthoms.operaton.connector.azureeventhubs.AzureConnection;
import io.github.kthoms.operaton.connector.azureeventhubs.AzureConnectionRegistry;
import io.github.kthoms.operaton.connector.azureeventhubs.internal.Params;
import io.github.kthoms.operaton.connector.azureeventhubs.internal.Values;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import org.operaton.bpm.engine.delegate.DelegateExecution;

/**
 * Turns the parameters of an {@code eventhubs-send} call (connector input parameters, or the input parameters of the
 * service task for the delegate) into one event or a batch of events and sends them. Stateless and thread-safe.
 *
 * <table>
 *   <caption>Parameters</caption>
 *   <tr><td>{@code connection}</td><td>name of the Azure Event Hubs connection; default: the default connection</td></tr>
 *   <tr><td>{@code eventHub}</td><td>required: the name of the event hub</td></tr>
 *   <tr><td>{@code message}</td><td>text; maps, lists and beans are written as JSON; exactly one of {@code message}
 *       and {@code messages}</td></tr>
 *   <tr><td>{@code messages}</td><td>a list of events (each as for {@code message}), sent as one batch (several when
 *       they do not fit one); at most {@value MessageSender#MAX_EVENTS_PER_CALL}</td></tr>
 *   <tr><td>{@code messageId}</td><td>optional, for one event: the message id (at most 128 characters); default a
 *       random UUID. Events of a batch always get a random id</td></tr>
 *   <tr><td>{@code partitionKey}</td><td>optional: events with the same key go to the same partition, in order</td></tr>
 *   <tr><td>{@code contentType}, {@code correlationId}</td><td>optional event properties</td></tr>
 *   <tr><td>{@code properties}</td><td>a map of name to value: the application properties of every event; values are
 *       sent as text</td></tr>
 *   <tr><td>{@code deliveryMode}</td><td>{@code AFTER_COMMIT} (default) or {@code IMMEDIATE}</td></tr>
 *   <tr><td>{@code processProperties}</td><td>add the {@code operaton-*} application properties, default true</td></tr>
 * </table>
 */
public final class EventHubsSendAction {

    public static final String ID = "eventhubs-send";

    public static final String CONNECTION = "connection";
    public static final String EVENT_HUB = "eventHub";
    public static final String MESSAGE = "message";
    public static final String MESSAGES = "messages";
    public static final String MESSAGE_ID = "messageId";
    public static final String PARTITION_KEY = "partitionKey";
    public static final String CONTENT_TYPE = "contentType";
    public static final String CORRELATION_ID = "correlationId";
    public static final String PROPERTIES = "properties";
    public static final String DELIVERY_MODE = "deliveryMode";
    public static final String PROCESS_PROPERTIES = "processProperties";

    /** All parameter names, in documentation order. */
    public static final List<String> PARAMETERS = List.of(
            CONNECTION,
            EVENT_HUB,
            MESSAGE,
            MESSAGES,
            MESSAGE_ID,
            PARTITION_KEY,
            CONTENT_TYPE,
            CORRELATION_ID,
            PROPERTIES,
            DELIVERY_MODE,
            PROCESS_PROPERTIES);

    private static final Set<String> KNOWN = Set.copyOf(PARAMETERS);

    private EventHubsSendAction() {}

    /**
     * Builds and sends the events (now or after the commit, by the delivery mode).
     *
     * @param registry the connections and the sender
     * @param parameters the parameters, see the class documentation
     * @param execution the current execution for the process properties; {@code null} outside a process
     * @param strict whether unknown parameters are an error (the connector) or ignored (the delegate, whose
     *     parameters are the task's local variables)
     * @throws IllegalArgumentException for a missing or malformed parameter
     * @throws io.github.kthoms.operaton.connector.azureeventhubs.AzureEventHubsException for an unknown connection
     * @throws AzureDeliveryException for a failed {@link DeliveryMode#IMMEDIATE} send
     */
    public static SendOutcome execute(
            AzureConnectionRegistry registry,
            Map<String, Object> parameters,
            DelegateExecution execution,
            boolean strict) {
        return execute(registry, parameters, execution, strict, messages -> {});
    }

    /**
     * Like {@link #execute(AzureConnectionRegistry, Map, DelegateExecution, boolean)}, but hands the built events to
     * {@code beforeSend} first. The hook runs before anything is sent, so it can refuse a send whose result could not be
     * stored.
     *
     * @param beforeSend inspects the events before they are sent; an exception it throws stops the send
     */
    public static SendOutcome execute(
            AzureConnectionRegistry registry,
            Map<String, Object> parameters,
            DelegateExecution execution,
            boolean strict,
            Consumer<List<OutboundMessage>> beforeSend) {
        Objects.requireNonNull(registry, "registry");
        Params params = new Params(ID, parameters);
        if (strict) {
            params.requireKnown(KNOWN);
        }
        AzureConnection connection = registry.connection(params.text(CONNECTION));
        List<OutboundMessage> messages = buildMessages(params, execution);
        beforeSend.accept(messages);
        DeliveryMode mode = params.enumValue(DELIVERY_MODE, DeliveryMode.class, DeliveryMode.AFTER_COMMIT);
        return OutboundSupport.deliver(registry.sender(), connection, messages, mode);
    }

    /** Builds the events without sending them. */
    public static List<OutboundMessage> buildMessages(Map<String, Object> parameters, DelegateExecution execution) {
        return buildMessages(new Params(ID, parameters), execution);
    }

    private static List<OutboundMessage> buildMessages(Params params, DelegateExecution execution) {
        String eventHub = params.text(EVENT_HUB);
        if (eventHub == null) {
            throw new IllegalArgumentException("%s: parameter '%s' is required".formatted(ID, EVENT_HUB));
        }
        boolean hasMessage = params.raw(MESSAGE) != null;
        boolean hasMessages = params.raw(MESSAGES) != null;
        if (hasMessage == hasMessages) {
            throw new IllegalArgumentException(
                    "%s: exactly one of the parameters '%s' and '%s' is required".formatted(ID, MESSAGE, MESSAGES));
        }
        Map<String, String> properties = OutboundSupport.properties(params, execution);
        String partitionKey = params.text(PARTITION_KEY);
        String contentType = params.text(CONTENT_TYPE);
        String correlationId = params.text(CORRELATION_ID);
        List<OutboundMessage> messages = new ArrayList<>();
        if (hasMessage) {
            String body = Values.toText(params.raw(MESSAGE));
            String messageId = params.text(MESSAGE_ID);
            messages.add(new OutboundMessage(
                    eventHub,
                    messageId != null ? messageId : UUID.randomUUID().toString(),
                    requireBody(body, MESSAGE),
                    properties,
                    partitionKey,
                    contentType,
                    correlationId));
        } else {
            if (params.text(MESSAGE_ID) != null) {
                throw new IllegalArgumentException(
                        "%s: parameter '%s' is for one event; the events of '%s' get random ids"
                                .formatted(ID, MESSAGE_ID, MESSAGES));
            }
            Object raw = params.raw(MESSAGES);
            if (!(raw instanceof Collection<?> items)) {
                throw new IllegalArgumentException("%s: parameter '%s' must be a list".formatted(ID, MESSAGES));
            }
            if (items.isEmpty()) {
                throw new IllegalArgumentException("%s: parameter '%s' must not be empty".formatted(ID, MESSAGES));
            }
            if (items.size() > MessageSender.MAX_EVENTS_PER_CALL) {
                throw new IllegalArgumentException("%s: parameter '%s' has %d events, the limit is %d"
                        .formatted(ID, MESSAGES, items.size(), MessageSender.MAX_EVENTS_PER_CALL));
            }
            for (Object item : items) {
                messages.add(new OutboundMessage(
                        eventHub,
                        UUID.randomUUID().toString(),
                        requireBody(Values.toText(item), MESSAGES),
                        properties,
                        partitionKey,
                        contentType,
                        correlationId));
            }
        }
        return messages;
    }

    private static String requireBody(String body, String parameter) {
        if (body == null || body.isEmpty()) {
            throw new IllegalArgumentException("%s: an event of parameter '%s' is empty".formatted(ID, parameter));
        }
        return body;
    }
}
