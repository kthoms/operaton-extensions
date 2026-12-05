/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp.connector;

import io.github.kthoms.operaton.connector.amqp.broker.AmqpBroker;
import io.github.kthoms.operaton.connector.amqp.broker.AmqpBrokers;
import io.github.kthoms.operaton.connector.amqp.internal.Values;
import io.github.kthoms.operaton.connector.amqp.publisher.DeliveryMode;
import io.github.kthoms.operaton.connector.amqp.publisher.OutboundMessage;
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
 * Turns the parameters of an {@code amqp-publish} call (connector input parameters, or the input parameters of the
 * service task for the delegate) into a message and publishes it. Stateless and thread-safe.
 *
 * <table>
 *   <caption>Parameters</caption>
 *   <tr><td>{@code broker}</td><td>name of the broker; optional when there is a default broker</td></tr>
 *   <tr><td>{@code exchange}</td><td>default: the default exchange (routing key = queue name)</td></tr>
 *   <tr><td>{@code routingKey}</td><td>default: empty</td></tr>
 *   <tr><td>{@code body}</td><td>bytes, text, or a map, list or bean written as JSON; default empty</td></tr>
 *   <tr><td>{@code contentType}</td><td>default derived from the body type</td></tr>
 *   <tr><td>{@code headers}</td><td>a map of name to text, number or boolean</td></tr>
 *   <tr><td>{@code persistent}</td><td>default true</td></tr>
 *   <tr><td>{@code mandatory}</td><td>default true: an unroutable message fails the publish</td></tr>
 *   <tr><td>{@code confirmTimeoutMs}</td><td>wait for the broker's confirm, default of the broker</td></tr>
 *   <tr><td>{@code messageId}, {@code correlationId}</td><td>message properties</td></tr>
 *   <tr><td>{@code deliveryMode}</td><td>{@code AFTER_COMMIT} (default) or {@code IMMEDIATE}</td></tr>
 *   <tr><td>{@code processHeaders}</td><td>add the {@code operaton-*} headers, default true</td></tr>
 *   <tr><td>{@code traceparent}, {@code tracestate}</td><td>W3C trace context; default: the process variables of the
 *       same name when {@code traceparent} is valid</td></tr>
 * </table>
 */
public final class PublishAction {

    public static final String BROKER = "broker";
    public static final String EXCHANGE = "exchange";
    public static final String ROUTING_KEY = "routingKey";
    public static final String BODY = "body";
    public static final String CONTENT_TYPE = "contentType";
    public static final String HEADERS = "headers";
    public static final String PERSISTENT = "persistent";
    public static final String MANDATORY = "mandatory";
    public static final String CONFIRM_TIMEOUT_MS = "confirmTimeoutMs";
    public static final String MESSAGE_ID = "messageId";
    public static final String CORRELATION_ID = "correlationId";
    public static final String DELIVERY_MODE = "deliveryMode";
    public static final String PROCESS_HEADERS = "processHeaders";
    public static final String TRACEPARENT = "traceparent";
    public static final String TRACESTATE = "tracestate";

    /** All parameter names, in documentation order. */
    public static final List<String> PARAMETERS = List.of(
            BROKER,
            EXCHANGE,
            ROUTING_KEY,
            BODY,
            CONTENT_TYPE,
            HEADERS,
            PERSISTENT,
            MANDATORY,
            CONFIRM_TIMEOUT_MS,
            MESSAGE_ID,
            CORRELATION_ID,
            DELIVERY_MODE,
            PROCESS_HEADERS,
            TRACEPARENT,
            TRACESTATE);

    public static final String HEADER_PROCESS_INSTANCE_ID = "operaton-process-instance-id";
    public static final String HEADER_PROCESS_DEFINITION_ID = "operaton-process-definition-id";
    public static final String HEADER_BUSINESS_KEY = "operaton-business-key";
    public static final String HEADER_ACTIVITY_ID = "operaton-activity-id";

    private static final Logger LOG = LoggerFactory.getLogger(PublishAction.class);
    private static final Pattern TRACEPARENT_FORMAT =
            Pattern.compile("[0-9a-f]{2}-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}");

    private PublishAction() {}

    /**
     * What happened.
     *
     * @param mode the delivery mode that was used
     * @param broker the name of the broker
     * @param exchange the exchange
     * @param routingKey the routing key
     * @param confirmed {@code true} when the broker confirmed the message ({@code IMMEDIATE}); {@code false} while
     *     the publish is pending until the commit
     */
    public record Outcome(DeliveryMode mode, String broker, String exchange, String routingKey, boolean confirmed) {}

    /**
     * Builds and publishes (or schedules) the message.
     *
     * @param brokers the configured brokers
     * @param parameters the parameters, see the class documentation
     * @param execution the current execution for the process headers and trace context; {@code null} outside a process
     * @throws IllegalArgumentException for a missing or malformed parameter or an unknown broker
     * @throws io.github.kthoms.operaton.connector.amqp.publisher.AmqpDeliveryException for a failed {@code IMMEDIATE}
     *     publish
     */
    public static Outcome execute(AmqpBrokers brokers, Map<String, Object> parameters, DelegateExecution execution) {
        Objects.requireNonNull(brokers, "brokers");
        AmqpBroker broker = brokers.get(Values.toText(parameters.get(BROKER)));
        OutboundMessage message = buildMessage(parameters, execution);
        DeliveryMode mode = deliveryMode(parameters.get(DELIVERY_MODE));
        if (mode == DeliveryMode.IMMEDIATE) {
            broker.publisher().sendNow(message);
            return new Outcome(mode, broker.name(), message.exchange(), message.routingKey(), true);
        }
        broker.publisher().sendAfterCommit(message);
        return new Outcome(mode, broker.name(), message.exchange(), message.routingKey(), false);
    }

    /** Builds the message without publishing it. */
    public static OutboundMessage buildMessage(Map<String, Object> parameters, DelegateExecution execution) {
        Object body = parameters.get(BODY);
        String contentType = Values.toText(parameters.get(CONTENT_TYPE));
        byte[] bytes = body instanceof byte[] raw ? raw : Values.utf8(Values.toText(body));
        OutboundMessage.Builder builder = OutboundMessage.builder()
                .exchange(Values.toText(parameters.get(EXCHANGE)))
                .routingKey(Values.toText(parameters.get(ROUTING_KEY)))
                .body(bytes)
                .persistent(bool(PERSISTENT, parameters.get(PERSISTENT), true))
                .mandatory(bool(MANDATORY, parameters.get(MANDATORY), true))
                .messageId(Values.toText(parameters.get(MESSAGE_ID)))
                .correlationId(Values.toText(parameters.get(CORRELATION_ID)));
        if (contentType != null && !contentType.isBlank()) {
            builder.contentType(contentType);
        } else if (body != null) {
            builder.contentType(Values.defaultContentType(body));
        }
        Long timeoutMs = number(CONFIRM_TIMEOUT_MS, parameters.get(CONFIRM_TIMEOUT_MS));
        if (timeoutMs != null) {
            if (timeoutMs <= 0) {
                throw new IllegalArgumentException(
                        "AMQP publish: parameter '%s' must be positive".formatted(CONFIRM_TIMEOUT_MS));
            }
            builder.timeout(Duration.ofMillis(timeoutMs));
        }

        Map<String, Object> headers = new LinkedHashMap<>();
        if (execution != null && bool(PROCESS_HEADERS, parameters.get(PROCESS_HEADERS), true)) {
            addIfPresent(headers, HEADER_PROCESS_INSTANCE_ID, execution.getProcessInstanceId());
            addIfPresent(headers, HEADER_PROCESS_DEFINITION_ID, execution.getProcessDefinitionId());
            addIfPresent(headers, HEADER_BUSINESS_KEY, execution.getProcessBusinessKey());
            addIfPresent(headers, HEADER_ACTIVITY_ID, execution.getCurrentActivityId());
        }
        addTraceContext(headers, parameters, execution);
        addExplicitHeaders(headers, parameters.get(HEADERS));
        return builder.headers(headers).build();
    }

    private static void addTraceContext(
            Map<String, Object> headers, Map<String, Object> parameters, DelegateExecution execution) {
        String traceparent = Values.toText(parameters.get(TRACEPARENT));
        if (traceparent != null && !TRACEPARENT_FORMAT.matcher(traceparent).matches()) {
            throw new IllegalArgumentException(
                    "AMQP publish: parameter '%s' is not a W3C traceparent (version-traceid-parentid-flags)"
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
        addIfPresent(headers, TRACEPARENT, traceparent);
        if (traceparent != null) {
            addIfPresent(headers, TRACESTATE, tracestate);
        }
    }

    private static void addExplicitHeaders(Map<String, Object> headers, Object explicit) {
        if (explicit == null) {
            return;
        }
        if (!(explicit instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException(
                    "AMQP publish: parameter '%s' must be a map of header names to values, got %s"
                            .formatted(HEADERS, explicit.getClass().getName()));
        }
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            String name = Values.toText(entry.getKey());
            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException("AMQP publish: header names must not be blank");
            }
            Object value = entry.getValue();
            if (value == null) {
                throw new IllegalArgumentException("AMQP publish: header '%s' has no value".formatted(name));
            }
            headers.put(name, headerValue(value));
        }
    }

    /** Booleans and whole or decimal numbers stay typed in the header table; everything else is text. */
    private static Object headerValue(Object value) {
        if (value instanceof Boolean
                || value instanceof Integer
                || value instanceof Long
                || value instanceof Short
                || value instanceof Byte
                || value instanceof Float
                || value instanceof Double
                || value instanceof BigDecimal) {
            return value;
        }
        return Values.toText(value);
    }

    private static void addIfPresent(Map<String, Object> headers, String name, String value) {
        if (value != null && !value.isEmpty()) {
            headers.put(name, value);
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
                    "AMQP publish: parameter '%s' must be AFTER_COMMIT or IMMEDIATE, got '%s'"
                            .formatted(DELIVERY_MODE, text),
                    e);
        }
    }

    private static Long number(String name, Object raw) {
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
                    "AMQP publish: parameter '%s' must be a number, got '%s'".formatted(name, raw), e);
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
                "AMQP publish: parameter '%s' must be true or false, got '%s'".formatted(name, raw));
    }
}
