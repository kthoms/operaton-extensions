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
package io.github.kthoms.operaton.connector.mqtt.connector;

import io.github.kthoms.operaton.connector.mqtt.MqttVersion;
import io.github.kthoms.operaton.connector.mqtt.QosLevel;
import io.github.kthoms.operaton.connector.mqtt.broker.MqttBroker;
import io.github.kthoms.operaton.connector.mqtt.broker.MqttBrokers;
import io.github.kthoms.operaton.connector.mqtt.internal.Values;
import io.github.kthoms.operaton.connector.mqtt.publisher.DeliveryMode;
import io.github.kthoms.operaton.connector.mqtt.publisher.OutboundMessage;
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
 * Turns the parameters of an {@code mqtt-publish} call (connector input parameters, or the input parameters of the
 * service task for the delegate) into a message and publishes it. Stateless and thread-safe.
 *
 * <table>
 *   <caption>Parameters</caption>
 *   <tr><td>{@code broker}</td><td>name of the broker; optional when there is a default broker</td></tr>
 *   <tr><td>{@code topic}</td><td>required: the topic name (no wildcards)</td></tr>
 *   <tr><td>{@code body}</td><td>bytes, text, or a map, list or bean written as JSON; default: empty</td></tr>
 *   <tr><td>{@code qos}</td><td>0, 1 (default) or 2</td></tr>
 *   <tr><td>{@code retain}</td><td>retained message, default false</td></tr>
 *   <tr><td>{@code contentType}</td><td>MQTT 5; default {@code application/json} for a body written as JSON</td></tr>
 *   <tr><td>{@code messageExpiryInterval}</td><td>MQTT 5: seconds the broker keeps the message for subscribers</td></tr>
 *   <tr><td>{@code responseTopic}, {@code correlationData}</td><td>MQTT 5 request/response properties</td></tr>
 *   <tr><td>{@code userProperties}</td><td>MQTT 5: map of name to text, number or boolean</td></tr>
 *   <tr><td>{@code deliveryMode}</td><td>{@code AFTER_COMMIT} (default) or {@code IMMEDIATE}</td></tr>
 *   <tr><td>{@code processProperties}</td><td>MQTT 5: add the {@code operaton*} user properties; default true with
 *       MQTT 5, never with 3.1.1</td></tr>
 *   <tr><td>{@code traceparent}, {@code tracestate}</td><td>MQTT 5: W3C trace context as user properties; default:
 *       the process variables of the same name when {@code traceparent} is valid</td></tr>
 * </table>
 *
 * A parameter that needs MQTT 5 is rejected for a 3.1.1 broker instead of being dropped.
 */
public final class PublishAction {

    public static final String BROKER = "broker";
    public static final String TOPIC = "topic";
    public static final String BODY = "body";
    public static final String QOS = "qos";
    public static final String RETAIN = "retain";
    public static final String CONTENT_TYPE = "contentType";
    public static final String MESSAGE_EXPIRY_INTERVAL = "messageExpiryInterval";
    public static final String RESPONSE_TOPIC = "responseTopic";
    public static final String CORRELATION_DATA = "correlationData";
    public static final String USER_PROPERTIES = "userProperties";
    public static final String DELIVERY_MODE = "deliveryMode";
    public static final String PROCESS_PROPERTIES = "processProperties";
    public static final String TRACEPARENT = "traceparent";
    public static final String TRACESTATE = "tracestate";

    /** Parameters of {@code mqtt-publish}, in documentation order. */
    public static final List<String> PARAMETERS = List.of(
            BROKER,
            TOPIC,
            BODY,
            QOS,
            RETAIN,
            CONTENT_TYPE,
            MESSAGE_EXPIRY_INTERVAL,
            RESPONSE_TOPIC,
            CORRELATION_DATA,
            USER_PROPERTIES,
            DELIVERY_MODE,
            PROCESS_PROPERTIES,
            TRACEPARENT,
            TRACESTATE);

    private static final List<String> V5_ONLY = List.of(
            CONTENT_TYPE,
            MESSAGE_EXPIRY_INTERVAL,
            RESPONSE_TOPIC,
            CORRELATION_DATA,
            USER_PROPERTIES,
            TRACEPARENT,
            TRACESTATE);

    public static final String PROP_PROCESS_INSTANCE_ID = "operatonProcessInstanceId";
    public static final String PROP_PROCESS_DEFINITION_ID = "operatonProcessDefinitionId";
    public static final String PROP_BUSINESS_KEY = "operatonBusinessKey";
    public static final String PROP_ACTIVITY_ID = "operatonActivityId";

    private static final Logger LOG = LoggerFactory.getLogger(PublishAction.class);
    private static final Pattern TRACEPARENT_FORMAT =
            Pattern.compile("[0-9a-f]{2}-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}");

    private PublishAction() {}

    /**
     * What happened.
     *
     * @param mode the delivery mode that was used
     * @param broker the name of the broker
     * @param topic the topic
     * @param qos the quality of service
     * @param confirmed {@code true} when the broker acknowledged the message ({@code IMMEDIATE} with QoS 1 or 2);
     *     {@code false} while the publish is pending until the commit, or for QoS 0, which is never acknowledged
     */
    public record Outcome(DeliveryMode mode, String broker, String topic, QosLevel qos, boolean confirmed) {}

    /**
     * Builds and publishes (or schedules) the message.
     *
     * @param brokers the configured brokers
     * @param parameters the parameters, see the class documentation
     * @param execution the current execution for the process properties and trace context; {@code null} outside a
     *     process
     * @throws IllegalArgumentException for a missing or malformed parameter or an unknown broker
     * @throws io.github.kthoms.operaton.connector.mqtt.publisher.MqttDeliveryException for a failed
     *     {@code IMMEDIATE} publish
     */
    public static Outcome execute(MqttBrokers brokers, Map<String, Object> parameters, DelegateExecution execution) {
        Objects.requireNonNull(brokers, "brokers");
        MqttBroker broker = brokers.get(Values.toText(parameters.get(BROKER)));
        OutboundMessage message = buildMessage(broker.config().version(), parameters, execution);
        DeliveryMode mode = deliveryMode(parameters.get(DELIVERY_MODE));
        if (mode == DeliveryMode.IMMEDIATE) {
            broker.publisher().publishNow(message);
            return new Outcome(
                    mode, broker.name(), message.topic(), message.qos(), message.qos() != QosLevel.AT_MOST_ONCE);
        }
        broker.publisher().publishAfterCommit(message);
        return new Outcome(mode, broker.name(), message.topic(), message.qos(), false);
    }

    /** Builds the message without publishing it. */
    public static OutboundMessage buildMessage(
            MqttVersion version, Map<String, Object> parameters, DelegateExecution execution) {
        boolean v5 = version == MqttVersion.V5;
        if (!v5) {
            for (String name : V5_ONLY) {
                if (parameters.get(name) != null) {
                    throw new IllegalArgumentException(
                            "MQTT: parameter '%s' needs MQTT 5, but the broker is configured for MQTT 3.1.1"
                                    .formatted(name));
                }
            }
        }
        String topic = Values.toText(parameters.get(TOPIC));
        if (topic == null || topic.isBlank()) {
            throw new IllegalArgumentException("MQTT: parameter '%s' is required".formatted(TOPIC));
        }
        OutboundMessage.Builder builder = OutboundMessage.builder(topic)
                .qos(qos(parameters.get(QOS)))
                .retain(bool(RETAIN, parameters.get(RETAIN), false));
        Object body = parameters.get(BODY);
        if (body instanceof byte[] bytes) {
            builder.payload(bytes);
        } else {
            builder.text(body == null ? "" : Values.toText(body));
        }
        String contentType = Values.toText(parameters.get(CONTENT_TYPE));
        if (contentType == null && v5 && Values.isWrittenAsJson(body)) {
            contentType = "application/json";
        }
        builder.contentType(contentType);
        Long expiry = number(MESSAGE_EXPIRY_INTERVAL, parameters.get(MESSAGE_EXPIRY_INTERVAL));
        if (expiry != null) {
            if (expiry < 0) {
                throw new IllegalArgumentException(
                        "MQTT: parameter '%s' must not be negative".formatted(MESSAGE_EXPIRY_INTERVAL));
            }
            builder.messageExpiry(Duration.ofSeconds(expiry));
        }
        builder.responseTopic(Values.toText(parameters.get(RESPONSE_TOPIC)));
        Object correlation = parameters.get(CORRELATION_DATA);
        if (correlation != null) {
            builder.correlationData(correlation instanceof byte[] raw ? raw : Values.utf8(Values.toText(correlation)));
        }

        Map<String, String> properties = new LinkedHashMap<>();
        Object explicitProcess = parameters.get(PROCESS_PROPERTIES);
        boolean processProperties = bool(PROCESS_PROPERTIES, explicitProcess, v5);
        if (!v5 && processProperties) {
            throw new IllegalArgumentException(
                    "MQTT: parameter '%s' needs MQTT 5, but the broker is configured for MQTT 3.1.1"
                            .formatted(PROCESS_PROPERTIES));
        }
        if (execution != null && processProperties) {
            addIfPresent(properties, PROP_PROCESS_INSTANCE_ID, execution.getProcessInstanceId());
            addIfPresent(properties, PROP_PROCESS_DEFINITION_ID, execution.getProcessDefinitionId());
            addIfPresent(properties, PROP_BUSINESS_KEY, execution.getProcessBusinessKey());
            addIfPresent(properties, PROP_ACTIVITY_ID, execution.getCurrentActivityId());
        }
        if (v5) {
            addTraceContext(properties, parameters, execution);
        }
        addExplicitProperties(properties, parameters.get(USER_PROPERTIES));
        return builder.userProperties(properties).build();
    }

    private static QosLevel qos(Object raw) {
        if (raw == null) {
            return QosLevel.AT_LEAST_ONCE;
        }
        if (raw instanceof Number number) {
            long level = integral(QOS, number);
            if (level < 0 || level > 2) {
                throw new IllegalArgumentException("MQTT: QoS must be 0, 1 or 2, got " + level);
            }
            return QosLevel.of((int) level);
        }
        String text = raw.toString().trim();
        try {
            return QosLevel.of(Integer.parseInt(text));
        } catch (NumberFormatException notANumber) {
            try {
                return QosLevel.valueOf(text.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(
                        "MQTT: parameter '%s' must be 0, 1 or 2 (or AT_MOST_ONCE, AT_LEAST_ONCE, EXACTLY_ONCE), got '%s'"
                                .formatted(QOS, text),
                        e);
            }
        }
    }

    private static void addTraceContext(
            Map<String, String> properties, Map<String, Object> parameters, DelegateExecution execution) {
        String traceparent = Values.toText(parameters.get(TRACEPARENT));
        if (traceparent != null && !TRACEPARENT_FORMAT.matcher(traceparent).matches()) {
            throw new IllegalArgumentException(
                    "MQTT: parameter '%s' is not a W3C traceparent (version-traceid-parentid-flags)"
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
            throw new IllegalArgumentException("MQTT: parameter '%s' must be a map of names to values, got %s"
                    .formatted(USER_PROPERTIES, explicit.getClass().getName()));
        }
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            String name = Values.toText(entry.getKey());
            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException("MQTT: user property names must not be blank");
            }
            Object value = entry.getValue();
            if (value == null) {
                throw new IllegalArgumentException("MQTT: user property '%s' has no value".formatted(name));
            }
            if (value instanceof BigDecimal decimal && expandsPastLimit(decimal)) {
                throw new IllegalArgumentException(
                        "MQTT: user property '%s' is a number whose plain text would exceed 1000 digits, the limit"
                                .formatted(name));
            }
            properties.put(name, value instanceof BigDecimal decimal ? decimal.toPlainString() : Values.toText(value));
        }
    }

    /** Refuses a decimal whose plain text would exceed 1000 digits: {@code 1e500000000} is 12 characters but expands to about 500 MB. */
    private static boolean expandsPastLimit(BigDecimal decimal) {
        long scale = decimal.scale();
        long integerDigits = (long) decimal.precision() - scale;
        return Math.abs(scale) > 1000 || integerDigits > 1000;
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
                    "MQTT: parameter '%s' must be AFTER_COMMIT or IMMEDIATE, got '%s'".formatted(DELIVERY_MODE, text),
                    e);
        }
    }

    /**
     * The whole number a {@link Number} stands for; a fraction ({@code 1.7}) is rejected instead of being truncated.
     */
    private static long integral(String name, Number number) {
        if (number instanceof Float || number instanceof Double) {
            double value = number.doubleValue();
            if (Double.isNaN(value) || Double.isInfinite(value) || value != Math.rint(value)) {
                throw new IllegalArgumentException(
                        "MQTT: parameter '%s' must be a whole number, got %s".formatted(name, number));
            }
            return (long) value;
        }
        if (number instanceof java.math.BigDecimal decimal) {
            try {
                return decimal.longValueExact();
            } catch (ArithmeticException e) {
                throw new IllegalArgumentException(
                        "MQTT: parameter '%s' must be a whole number, got %s".formatted(name, number), e);
            }
        }
        if (number instanceof java.math.BigInteger big) {
            try {
                return big.longValueExact();
            } catch (ArithmeticException e) {
                throw new IllegalArgumentException(
                        "MQTT: parameter '%s' is out of range, got %s".formatted(name, number), e);
            }
        }
        return number.longValue();
    }

    static Long number(String name, Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof Number number) {
            return integral(name, number);
        }
        try {
            return Long.valueOf(raw.toString().trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(
                    "MQTT: parameter '%s' must be a number, got '%s'".formatted(name, raw), e);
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
        throw new IllegalArgumentException("MQTT: parameter '%s' must be true or false, got '%s'".formatted(name, raw));
    }
}
