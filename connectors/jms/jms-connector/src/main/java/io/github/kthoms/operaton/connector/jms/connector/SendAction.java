/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.jms.connector;

import io.github.kthoms.operaton.connector.jms.DestinationType;
import io.github.kthoms.operaton.connector.jms.broker.JmsBroker;
import io.github.kthoms.operaton.connector.jms.broker.JmsBrokers;
import io.github.kthoms.operaton.connector.jms.internal.Values;
import io.github.kthoms.operaton.connector.jms.publisher.DeliveryMode;
import io.github.kthoms.operaton.connector.jms.publisher.MessageType;
import io.github.kthoms.operaton.connector.jms.publisher.OutboundMessage;
import java.math.BigDecimal;
import java.time.Duration;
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
 * Turns the parameters of a {@code jms-send} call (connector input parameters, or the input parameters of the
 * service task for the delegate) into a message and sends it; also builds the message of a {@code jms-request}.
 * Stateless and thread-safe.
 *
 * <table>
 *   <caption>Parameters</caption>
 *   <tr><td>{@code broker}</td><td>name of the broker; optional when there is a default broker</td></tr>
 *   <tr><td>{@code destination}</td><td>required: name of the queue or topic</td></tr>
 *   <tr><td>{@code destinationType}</td><td>{@code QUEUE} (default) or {@code TOPIC}</td></tr>
 *   <tr><td>{@code body}</td><td>bytes, text, or a map, list or bean written as JSON; a map for a map message</td></tr>
 *   <tr><td>{@code messageType}</td><td>{@code TEXT}, {@code BYTES} or {@code MAP}; default {@code BYTES} for a byte
 *       array, otherwise {@code TEXT}</td></tr>
 *   <tr><td>{@code properties}</td><td>map of property name to text, number or boolean</td></tr>
 *   <tr><td>{@code correlationId}, {@code jmsType}</td><td>the JMS headers</td></tr>
 *   <tr><td>{@code replyTo}, {@code replyToType}</td><td>destination the responder answers to (send only)</td></tr>
 *   <tr><td>{@code persistent}</td><td>default true ({@code PERSISTENT} delivery mode)</td></tr>
 *   <tr><td>{@code priority}</td><td>0 to 9, default 4</td></tr>
 *   <tr><td>{@code timeToLiveMs}</td><td>message expiry, default 0: none</td></tr>
 *   <tr><td>{@code deliveryMode}</td><td>{@code AFTER_COMMIT} (default) or {@code IMMEDIATE} (send only)</td></tr>
 *   <tr><td>{@code processProperties}</td><td>add the {@code operaton*} properties, default true</td></tr>
 *   <tr><td>{@code traceparent}, {@code tracestate}</td><td>W3C trace context; default: the process variables of the
 *       same name when {@code traceparent} is valid</td></tr>
 * </table>
 */
public final class SendAction {

    public static final String BROKER = "broker";
    public static final String DESTINATION = "destination";
    public static final String DESTINATION_TYPE = "destinationType";
    public static final String BODY = "body";
    public static final String MESSAGE_TYPE = "messageType";
    public static final String PROPERTIES = "properties";
    public static final String CORRELATION_ID = "correlationId";
    public static final String JMS_TYPE = "jmsType";
    public static final String REPLY_TO = "replyTo";
    public static final String REPLY_TO_TYPE = "replyToType";
    public static final String PERSISTENT = "persistent";
    public static final String PRIORITY = "priority";
    public static final String TIME_TO_LIVE_MS = "timeToLiveMs";
    public static final String DELIVERY_MODE = "deliveryMode";
    public static final String PROCESS_PROPERTIES = "processProperties";
    public static final String TRACEPARENT = "traceparent";
    public static final String TRACESTATE = "tracestate";

    /** Parameters of {@code jms-send}, in documentation order. */
    public static final List<String> PARAMETERS = List.of(
            BROKER,
            DESTINATION,
            DESTINATION_TYPE,
            BODY,
            MESSAGE_TYPE,
            PROPERTIES,
            CORRELATION_ID,
            JMS_TYPE,
            REPLY_TO,
            REPLY_TO_TYPE,
            PERSISTENT,
            PRIORITY,
            TIME_TO_LIVE_MS,
            DELIVERY_MODE,
            PROCESS_PROPERTIES,
            TRACEPARENT,
            TRACESTATE);

    public static final String PROP_PROCESS_INSTANCE_ID = "operatonProcessInstanceId";
    public static final String PROP_PROCESS_DEFINITION_ID = "operatonProcessDefinitionId";
    public static final String PROP_BUSINESS_KEY = "operatonBusinessKey";
    public static final String PROP_ACTIVITY_ID = "operatonActivityId";

    private static final Logger LOG = LoggerFactory.getLogger(SendAction.class);
    private static final Pattern TRACEPARENT_FORMAT =
            Pattern.compile("[0-9a-f]{2}-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}");

    private SendAction() {}

    /**
     * What happened.
     *
     * @param mode the delivery mode that was used
     * @param broker the name of the broker
     * @param destination the destination name
     * @param destinationType the destination type
     * @param confirmed {@code true} when the broker accepted the message ({@code IMMEDIATE}); {@code false} while the
     *     send is pending until the commit
     */
    public record Outcome(
            DeliveryMode mode, String broker, String destination, DestinationType destinationType, boolean confirmed) {}

    /**
     * Builds and sends (or schedules) the message.
     *
     * @param brokers the configured brokers
     * @param parameters the parameters, see the class documentation
     * @param execution the current execution for the process properties and trace context; {@code null} outside a
     *     process
     * @throws IllegalArgumentException for a missing or malformed parameter or an unknown broker
     * @throws io.github.kthoms.operaton.connector.jms.publisher.JmsDeliveryException for a failed {@code IMMEDIATE} send
     */
    public static Outcome execute(JmsBrokers brokers, Map<String, Object> parameters, DelegateExecution execution) {
        Objects.requireNonNull(brokers, "brokers");
        JmsBroker broker = brokers.get(Values.toText(parameters.get(BROKER)));
        OutboundMessage message = buildMessage(parameters, execution, true);
        DeliveryMode mode = deliveryMode(parameters.get(DELIVERY_MODE));
        if (mode == DeliveryMode.IMMEDIATE) {
            broker.publisher().sendNow(message);
            return new Outcome(mode, broker.name(), message.destination(), message.destinationType(), true);
        }
        broker.publisher().sendAfterCommit(message);
        return new Outcome(mode, broker.name(), message.destination(), message.destinationType(), false);
    }

    /**
     * Builds the message without sending it.
     *
     * @param allowReplyTo whether {@code replyTo} is accepted ({@code jms-send}; a request has its own reply queue)
     */
    public static OutboundMessage buildMessage(
            Map<String, Object> parameters, DelegateExecution execution, boolean allowReplyTo) {
        String destination = Values.toText(parameters.get(DESTINATION));
        if (destination == null || destination.isBlank()) {
            throw new IllegalArgumentException("JMS: parameter '%s' is required".formatted(DESTINATION));
        }
        Object body = parameters.get(BODY);
        MessageType type = messageType(parameters.get(MESSAGE_TYPE), body);
        OutboundMessage.Builder builder = OutboundMessage.builder(destination)
                .destinationType(destinationType(DESTINATION_TYPE, parameters.get(DESTINATION_TYPE)))
                .messageType(type, bodyFor(type, body))
                .correlationId(Values.toText(parameters.get(CORRELATION_ID)))
                .jmsType(Values.toText(parameters.get(JMS_TYPE)))
                .persistent(bool(PERSISTENT, parameters.get(PERSISTENT), true));
        Long priority = number(PRIORITY, parameters.get(PRIORITY));
        if (priority != null) {
            // out of range values stay out of range after the clamp and are rejected by the message
            builder.priority((int) Math.max(-1, Math.min(10, priority)));
        }
        Long ttl = number(TIME_TO_LIVE_MS, parameters.get(TIME_TO_LIVE_MS));
        if (ttl != null) {
            if (ttl < 0) {
                throw new IllegalArgumentException(
                        "JMS: parameter '%s' must not be negative".formatted(TIME_TO_LIVE_MS));
            }
            builder.timeToLive(Duration.ofMillis(ttl));
        }
        String replyTo = Values.toText(parameters.get(REPLY_TO));
        if (replyTo != null && !replyTo.isBlank()) {
            if (!allowReplyTo) {
                throw new IllegalArgumentException(
                        "JMS request: parameter '%s' is not allowed, the request creates its own reply queue"
                                .formatted(REPLY_TO));
            }
            builder.replyTo(replyTo, destinationType(REPLY_TO_TYPE, parameters.get(REPLY_TO_TYPE)));
        }

        Map<String, Object> properties = new LinkedHashMap<>();
        if (execution != null && bool(PROCESS_PROPERTIES, parameters.get(PROCESS_PROPERTIES), true)) {
            addIfPresent(properties, PROP_PROCESS_INSTANCE_ID, execution.getProcessInstanceId());
            addIfPresent(properties, PROP_PROCESS_DEFINITION_ID, execution.getProcessDefinitionId());
            addIfPresent(properties, PROP_BUSINESS_KEY, execution.getProcessBusinessKey());
            addIfPresent(properties, PROP_ACTIVITY_ID, execution.getCurrentActivityId());
        }
        addTraceContext(properties, parameters, execution);
        addExplicitProperties(properties, parameters.get(PROPERTIES));
        return builder.properties(properties).build();
    }

    private static MessageType messageType(Object raw, Object body) {
        String text = Values.toText(raw);
        if (text == null || text.isBlank()) {
            return body instanceof byte[] ? MessageType.BYTES : MessageType.TEXT;
        }
        try {
            return MessageType.valueOf(text.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(
                    "JMS: parameter '%s' must be TEXT, BYTES or MAP, got '%s'".formatted(MESSAGE_TYPE, text), e);
        }
    }

    private static Object bodyFor(MessageType type, Object body) {
        return switch (type) {
            case TEXT -> body == null ? "" : Values.toText(body);
            case BYTES -> {
                if (body == null) {
                    yield new byte[0];
                }
                if (body instanceof byte[] raw) {
                    yield raw;
                }
                if (body instanceof CharSequence text) {
                    yield Values.utf8(text.toString());
                }
                throw new IllegalArgumentException("JMS: a BYTES message needs a byte array or text as body, got "
                        + body.getClass().getName());
            }
            case MAP -> {
                if (!(body instanceof Map<?, ?>)) {
                    throw new IllegalArgumentException("JMS: a MAP message needs a map as body, got "
                            + (body == null ? "no body" : body.getClass().getName()));
                }
                yield body;
            }
        };
    }

    private static DestinationType destinationType(String name, Object raw) {
        String text = Values.toText(raw);
        if (text == null || text.isBlank()) {
            return DestinationType.QUEUE;
        }
        try {
            return DestinationType.valueOf(text.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(
                    "JMS: parameter '%s' must be QUEUE or TOPIC, got '%s'".formatted(name, text), e);
        }
    }

    private static void addTraceContext(
            Map<String, Object> properties, Map<String, Object> parameters, DelegateExecution execution) {
        String traceparent = Values.toText(parameters.get(TRACEPARENT));
        if (traceparent != null && !TRACEPARENT_FORMAT.matcher(traceparent).matches()) {
            throw new IllegalArgumentException(
                    "JMS: parameter '%s' is not a W3C traceparent (version-traceid-parentid-flags)"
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

    private static void addExplicitProperties(Map<String, Object> properties, Object explicit) {
        if (explicit == null) {
            return;
        }
        if (!(explicit instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("JMS: parameter '%s' must be a map of property names to values, got %s"
                    .formatted(PROPERTIES, explicit.getClass().getName()));
        }
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            String name = Values.toText(entry.getKey());
            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException("JMS: property names must not be blank");
            }
            Object value = entry.getValue();
            if (value == null) {
                throw new IllegalArgumentException("JMS: property '%s' has no value".formatted(name));
            }
            properties.put(name, propertyValue(name, value));
        }
    }

    /** Booleans and primitive numbers stay typed; everything else (including decimals) is text. */
    private static Object propertyValue(String name, Object value) {
        if (value instanceof Boolean
                || value instanceof Integer
                || value instanceof Long
                || value instanceof Short
                || value instanceof Byte
                || value instanceof Float
                || value instanceof Double) {
            return value;
        }
        if (value instanceof BigDecimal decimal) {
            if (expandsPastLimit(decimal)) {
                throw new IllegalArgumentException(
                        "JMS: property '%s' is a number whose plain text would exceed 1000 digits, the limit"
                                .formatted(name));
            }
            return decimal.toPlainString();
        }
        return Values.toText(value);
    }

    /** Refuses a decimal whose plain text would exceed 1000 digits: {@code 1e500000000} is 12 characters but expands to about 500 MB. */
    private static boolean expandsPastLimit(BigDecimal decimal) {
        long scale = decimal.scale();
        long integerDigits = (long) decimal.precision() - scale;
        return Math.abs(scale) > 1000 || integerDigits > 1000;
    }

    private static void addIfPresent(Map<String, Object> properties, String name, String value) {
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
                    "JMS: parameter '%s' must be AFTER_COMMIT or IMMEDIATE, got '%s'".formatted(DELIVERY_MODE, text),
                    e);
        }
    }

    static Long number(String name, Object raw) {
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
                    "JMS: parameter '%s' must be a number, got '%s'".formatted(name, raw), e);
        }
    }

    static boolean bool(String name, Object raw, boolean fallback) {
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
        throw new IllegalArgumentException("JMS: parameter '%s' must be true or false, got '%s'".formatted(name, raw));
    }
}
