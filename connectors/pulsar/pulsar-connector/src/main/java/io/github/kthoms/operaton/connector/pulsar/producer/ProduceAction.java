/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar.producer;

import io.github.kthoms.operaton.connector.pulsar.internal.Values;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Turns the parameters of a {@code pulsar-produce} call (connector input parameters, or the input parameters of the
 * service task for the delegate) into a message and sends it. Stateless and thread-safe.
 *
 * <table>
 *   <caption>Parameters</caption>
 *   <tr><td>{@code topic}</td><td>required; a short name or a full {@code persistent://tenant/namespace/topic}</td></tr>
 *   <tr><td>{@code key}</td><td>text (any value is converted, see {@link Values#toText(Object)})</td></tr>
 *   <tr><td>{@code value}</td><td>text; maps, lists and beans are written as JSON; absent means an empty payload</td></tr>
 *   <tr><td>{@code properties}</td><td>a map of name to text</td></tr>
 *   <tr><td>{@code deliverAfterMs}</td><td>delay in milliseconds before subscribers see the message (shared and
 *       key-shared subscriptions only)</td></tr>
 *   <tr><td>{@code deliverAt}</td><td>absolute time of visibility: epoch milliseconds, an ISO-8601 instant or a
 *       {@code java.util.Date}; exclusive with {@code deliverAfterMs}</td></tr>
 *   <tr><td>{@code eventTime}</td><td>application event time, same formats as {@code deliverAt}</td></tr>
 *   <tr><td>{@code timeoutMs}</td><td>acknowledgement timeout, default of the sender</td></tr>
 *   <tr><td>{@code deliveryMode}</td><td>{@code AFTER_COMMIT} (default) or {@code IMMEDIATE}</td></tr>
 *   <tr><td>{@code processProperties}</td><td>add the {@code operaton-*} properties, default true</td></tr>
 *   <tr><td>{@code traceparent}, {@code tracestate}</td><td>W3C trace context; default: the process variables of the
 *       same name when present</td></tr>
 * </table>
 */
public final class ProduceAction {

    public static final String TOPIC = "topic";
    public static final String KEY = "key";
    public static final String VALUE = "value";
    public static final String PROPERTIES = "properties";
    public static final String DELIVER_AFTER_MS = "deliverAfterMs";
    public static final String DELIVER_AT = "deliverAt";
    public static final String EVENT_TIME = "eventTime";
    public static final String TIMEOUT_MS = "timeoutMs";
    public static final String DELIVERY_MODE = "deliveryMode";
    public static final String PROCESS_PROPERTIES = "processProperties";
    public static final String TRACEPARENT = "traceparent";
    public static final String TRACESTATE = "tracestate";

    /** All parameter names, in documentation order. */
    public static final List<String> PARAMETERS = List.of(
            TOPIC,
            KEY,
            VALUE,
            PROPERTIES,
            DELIVER_AFTER_MS,
            DELIVER_AT,
            EVENT_TIME,
            TIMEOUT_MS,
            DELIVERY_MODE,
            PROCESS_PROPERTIES,
            TRACEPARENT,
            TRACESTATE);

    public static final String PROPERTY_PROCESS_INSTANCE_ID = "operaton-process-instance-id";
    public static final String PROPERTY_PROCESS_DEFINITION_ID = "operaton-process-definition-id";
    public static final String PROPERTY_BUSINESS_KEY = "operaton-business-key";
    public static final String PROPERTY_ACTIVITY_ID = "operaton-activity-id";

    private static final Logger LOG = LoggerFactory.getLogger(ProduceAction.class);
    private static final Pattern TRACEPARENT_FORMAT =
            Pattern.compile("[0-9a-f]{2}-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}");

    private ProduceAction() {}

    /**
     * What happened.
     *
     * @param mode the delivery mode that was used
     * @param topic the topic
     * @param result the broker's answer, only for {@link DeliveryMode#IMMEDIATE}; {@code null} when the send is
     *     pending until the commit
     */
    public record Outcome(DeliveryMode mode, String topic, SendResult result) {}

    /**
     * Builds and sends (or schedules) the message.
     *
     * @param sender the sender
     * @param parameters the parameters, see the class documentation
     * @param execution the current execution for the process properties and trace context; {@code null} outside a
     *     process
     * @throws IllegalArgumentException for a missing or malformed parameter
     * @throws PulsarDeliveryException for a failed {@link DeliveryMode#IMMEDIATE} send
     */
    public static Outcome execute(
            PulsarMessageSender sender, Map<String, Object> parameters, DelegateExecution execution) {
        Objects.requireNonNull(sender, "sender");
        OutboundMessage message = buildMessage(parameters, execution);
        DeliveryMode mode = deliveryMode(parameters.get(DELIVERY_MODE));
        if (mode == DeliveryMode.IMMEDIATE) {
            return new Outcome(mode, message.topic(), sender.sendNow(message));
        }
        sender.sendAfterCommit(message);
        return new Outcome(mode, message.topic(), null);
    }

    /** Builds the message without sending it. */
    public static OutboundMessage buildMessage(Map<String, Object> parameters, DelegateExecution execution) {
        String topic = Values.toText(parameters.get(TOPIC));
        if (topic == null || topic.isBlank()) {
            throw new IllegalArgumentException("Pulsar produce: parameter '%s' is required".formatted(TOPIC));
        }
        OutboundMessage.Builder builder = OutboundMessage.builder(topic)
                .key(Values.toText(parameters.get(KEY)))
                .value(Values.utf8(Values.toText(parameters.get(VALUE))));
        Integer timeoutMs = integer(TIMEOUT_MS, parameters.get(TIMEOUT_MS));
        if (timeoutMs != null) {
            builder.timeout(Duration.ofMillis(timeoutMs));
        }
        Long delay = longValue(DELIVER_AFTER_MS, parameters.get(DELIVER_AFTER_MS));
        if (delay != null) {
            builder.deliverAfter(Duration.ofMillis(delay));
        }
        builder.deliverAt(instant(DELIVER_AT, parameters.get(DELIVER_AT)));
        builder.eventTime(instant(EVENT_TIME, parameters.get(EVENT_TIME)));

        Map<String, String> properties = new LinkedHashMap<>();
        if (execution != null && bool(PROCESS_PROPERTIES, parameters.get(PROCESS_PROPERTIES), true)) {
            addIfPresent(properties, PROPERTY_PROCESS_INSTANCE_ID, execution.getProcessInstanceId());
            addIfPresent(properties, PROPERTY_PROCESS_DEFINITION_ID, execution.getProcessDefinitionId());
            addIfPresent(properties, PROPERTY_BUSINESS_KEY, execution.getProcessBusinessKey());
            addIfPresent(properties, PROPERTY_ACTIVITY_ID, execution.getCurrentActivityId());
        }
        addTraceContext(properties, parameters, execution);
        addExplicitProperties(properties, parameters.get(PROPERTIES));
        return builder.properties(properties).build();
    }

    private static void addTraceContext(
            Map<String, String> properties, Map<String, Object> parameters, DelegateExecution execution) {
        String traceparent = Values.toText(parameters.get(TRACEPARENT));
        if (traceparent != null && !TRACEPARENT_FORMAT.matcher(traceparent).matches()) {
            throw new IllegalArgumentException(
                    "Pulsar produce: parameter '%s' is not a W3C traceparent (version-traceid-parentid-flags)"
                            .formatted(TRACEPARENT));
        }
        String tracestate = Values.toText(parameters.get(TRACESTATE));
        if (traceparent == null && execution != null) {
            Object variable = execution.getVariable(TRACEPARENT);
            String text = variable == null ? null : variable.toString();
            if (text != null && TRACEPARENT_FORMAT.matcher(text).matches()) {
                traceparent = text;
                if (tracestate == null && execution.getVariable(TRACESTATE) != null) {
                    tracestate = execution.getVariable(TRACESTATE).toString();
                }
            } else if (text != null) {
                LOG.warn("Process variable '{}' is not a W3C traceparent, not propagated", TRACEPARENT);
            }
        }
        addIfPresent(properties, TRACEPARENT, traceparent);
        if (traceparent != null) {
            addIfPresent(properties, TRACESTATE, tracestate);
        }
    }

    private static void addExplicitProperties(Map<String, String> properties, Object explicit) {
        if (explicit == null) {
            return;
        }
        if (!(explicit instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException(
                    "Pulsar produce: parameter '%s' must be a map of property names to values, got %s"
                            .formatted(PROPERTIES, explicit.getClass().getName()));
        }
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            String name = Values.toText(entry.getKey());
            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException("Pulsar produce: property names must not be blank");
            }
            String text = Values.toText(entry.getValue());
            if (text == null) {
                throw new IllegalArgumentException("Pulsar produce: property '%s' has no value".formatted(name));
            }
            properties.put(name, text);
        }
    }

    private static void addIfPresent(Map<String, String> properties, String name, String value) {
        if (value != null && !value.isEmpty()) {
            properties.put(name, value);
        }
    }

    private static DeliveryMode deliveryMode(Object raw) {
        String text = Values.toText(raw);
        if (text == null || text.isBlank()) {
            return DeliveryMode.AFTER_COMMIT;
        }
        try {
            return DeliveryMode.valueOf(text.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(
                    "Pulsar produce: parameter '%s' must be AFTER_COMMIT or IMMEDIATE, got '%s'"
                            .formatted(DELIVERY_MODE, text),
                    e);
        }
    }

    private static Integer integer(String name, Object raw) {
        Long value = longValue(name, raw);
        if (value == null) {
            return null;
        }
        if (value > Integer.MAX_VALUE || value < Integer.MIN_VALUE) {
            throw new IllegalArgumentException(
                    "Pulsar produce: parameter '%s' is out of range: %s".formatted(name, value));
        }
        return value.intValue();
    }

    private static Long longValue(String name, Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof Number number) {
            return number.longValue();
        }
        try {
            return Long.valueOf(raw.toString().trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(
                    "Pulsar produce: parameter '%s' must be a number, got '%s'".formatted(name, raw), e);
        }
    }

    private static Instant instant(String name, Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof Instant instant) {
            return instant;
        }
        if (raw instanceof Date date) {
            return date.toInstant();
        }
        if (raw instanceof Number number) {
            return Instant.ofEpochMilli(number.longValue());
        }
        String text = raw.toString().trim();
        try {
            return Instant.ofEpochMilli(Long.parseLong(text));
        } catch (NumberFormatException notEpoch) {
            try {
                return Instant.parse(text);
            } catch (DateTimeParseException e) {
                throw new IllegalArgumentException(
                        "Pulsar produce: parameter '%s' must be epoch milliseconds or an ISO-8601 instant, got '%s'"
                                .formatted(name, raw),
                        e);
            }
        }
    }

    private static boolean bool(String name, Object raw, boolean fallback) {
        if (raw == null) {
            return fallback;
        }
        if (raw instanceof Boolean b) {
            return b;
        }
        String text = raw.toString().trim();
        if (text.equalsIgnoreCase("true") || text.equalsIgnoreCase("false")) {
            return Boolean.parseBoolean(text);
        }
        throw new IllegalArgumentException(
                "Pulsar produce: parameter '%s' must be true or false, got '%s'".formatted(name, raw));
    }
}
