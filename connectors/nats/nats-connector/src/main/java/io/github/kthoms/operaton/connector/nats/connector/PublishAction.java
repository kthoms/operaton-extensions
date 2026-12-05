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
package io.github.kthoms.operaton.connector.nats.connector;

import io.github.kthoms.operaton.connector.nats.internal.HeaderValues;
import io.github.kthoms.operaton.connector.nats.internal.Values;
import io.github.kthoms.operaton.connector.nats.publisher.DeliveryMode;
import io.github.kthoms.operaton.connector.nats.publisher.OutboundMessage;
import io.github.kthoms.operaton.connector.nats.publisher.PublishResult;
import io.github.kthoms.operaton.connector.nats.server.NatsServer;
import io.github.kthoms.operaton.connector.nats.server.NatsServers;
import java.time.Duration;
import java.util.ArrayList;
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
 * Turns the parameters of a {@code nats-publish} call (connector input parameters, or the input parameters of the
 * service task for the delegate) into a message and publishes it; also builds the message of a
 * {@code nats-request}. Stateless and thread-safe.
 *
 * <table>
 *   <caption>Parameters</caption>
 *   <tr><td>{@code server}</td><td>name of the server; optional when there is a default server</td></tr>
 *   <tr><td>{@code subject}</td><td>required: the subject to publish to (no wildcards)</td></tr>
 *   <tr><td>{@code body}</td><td>bytes, text, or a map, list or bean written as JSON; default empty</td></tr>
 *   <tr><td>{@code headers}</td><td>map of header name to text, number, boolean or a list of those</td></tr>
 *   <tr><td>{@code jetStream}</td><td>{@code true} to publish with JetStream and wait for the stream's
 *       acknowledgement; default {@code false} (core NATS)</td></tr>
 *   <tr><td>{@code stream}</td><td>JetStream only: the stream that must store the message</td></tr>
 *   <tr><td>{@code messageId}</td><td>JetStream only: {@code Nats-Msg-Id} for the stream's deduplication</td></tr>
 *   <tr><td>{@code timeoutMs}</td><td>how long to wait for the acknowledgement (JetStream) or for the server to
 *       take the message (core), default 5000</td></tr>
 *   <tr><td>{@code deliveryMode}</td><td>{@code AFTER_COMMIT} (default) or {@code IMMEDIATE} (publish only)</td></tr>
 *   <tr><td>{@code processHeaders}</td><td>add the {@code Operaton-*} headers (process instance, definition, business key, activity), default false: the
 *       business key must not reach every consumer unasked; text outside printable ASCII is percent-encoded</td></tr>
 *   <tr><td>{@code traceparent}, {@code tracestate}</td><td>W3C trace context headers; default: the process
 *       variables of the same name when {@code traceparent} is valid</td></tr>
 * </table>
 */
public final class PublishAction {

    public static final String SERVER = "server";
    public static final String SUBJECT = "subject";
    public static final String BODY = "body";
    public static final String HEADERS = "headers";
    public static final String JET_STREAM = "jetStream";
    public static final String STREAM = "stream";
    public static final String MESSAGE_ID = "messageId";
    public static final String TIMEOUT_MS = "timeoutMs";
    public static final String DELIVERY_MODE = "deliveryMode";
    public static final String PROCESS_HEADERS = "processHeaders";
    public static final String TRACEPARENT = "traceparent";
    public static final String TRACESTATE = "tracestate";

    /** Parameters of {@code nats-publish}, in documentation order. */
    public static final List<String> PARAMETERS = List.of(
            SERVER,
            SUBJECT,
            BODY,
            HEADERS,
            JET_STREAM,
            STREAM,
            MESSAGE_ID,
            TIMEOUT_MS,
            DELIVERY_MODE,
            PROCESS_HEADERS,
            TRACEPARENT,
            TRACESTATE);

    /**
     * Largest {@code timeoutMs} of a publish. After the commit the publish runs inside the engine's commit, holding
     * the job thread and a database connection, so the wait is bounded tightly.
     */
    public static final long MAX_TIMEOUT_MS = 60_000;

    public static final String HEADER_PROCESS_INSTANCE_ID = "Operaton-Process-Instance-Id";
    public static final String HEADER_PROCESS_DEFINITION_ID = "Operaton-Process-Definition-Id";
    public static final String HEADER_BUSINESS_KEY = "Operaton-Business-Key";
    public static final String HEADER_ACTIVITY_ID = "Operaton-Activity-Id";

    private static final Logger LOG = LoggerFactory.getLogger(PublishAction.class);
    private static final Pattern TRACEPARENT_FORMAT =
            Pattern.compile("[0-9a-f]{2}-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}");

    private PublishAction() {}

    /**
     * What happened.
     *
     * @param mode the delivery mode that was used
     * @param server the name of the server
     * @param subject the subject
     * @param jetStream whether the publish goes through JetStream
     * @param result what the server confirmed ({@code IMMEDIATE}); {@code null} while the publish is pending until
     *     the commit
     */
    public record Outcome(DeliveryMode mode, String server, String subject, boolean jetStream, PublishResult result) {

        /** {@code true} when the server accepted the message already ({@code IMMEDIATE}). */
        public boolean confirmed() {
            return result != null;
        }
    }

    /**
     * Builds and publishes (or schedules) the message.
     *
     * @param servers the configured servers
     * @param parameters the parameters, see the class documentation
     * @param execution the current execution for the process headers and trace context; {@code null} outside a
     *     process
     * @throws IllegalArgumentException for a missing or malformed parameter or an unknown server
     * @throws io.github.kthoms.operaton.connector.nats.publisher.NatsDeliveryException for a failed
     *     {@code IMMEDIATE} publish
     */
    public static Outcome execute(NatsServers servers, Map<String, Object> parameters, DelegateExecution execution) {
        Objects.requireNonNull(servers, "servers");
        NatsServer server = servers.get(Values.toText(parameters.get(SERVER)));
        OutboundMessage message = buildMessage(parameters, execution);
        DeliveryMode mode = deliveryMode(parameters.get(DELIVERY_MODE));
        if (mode == DeliveryMode.IMMEDIATE) {
            PublishResult result = server.publisher().sendNow(message);
            return new Outcome(mode, server.name(), message.subject(), message.jetStream(), result);
        }
        server.publisher().sendAfterCommit(message);
        return new Outcome(mode, server.name(), message.subject(), message.jetStream(), null);
    }

    /** Builds the message of a {@code nats-publish} without sending it. */
    public static OutboundMessage buildMessage(Map<String, Object> parameters, DelegateExecution execution) {
        String subject = Values.toText(parameters.get(SUBJECT));
        if (subject == null || subject.isBlank()) {
            throw new IllegalArgumentException("NATS: parameter '%s' is required".formatted(SUBJECT));
        }
        boolean jetStream = bool(JET_STREAM, parameters.get(JET_STREAM), false);
        OutboundMessage.Builder builder =
                baseMessage(subject, parameters, execution).jetStream(jetStream);
        String stream = blankToNull(Values.toText(parameters.get(STREAM)));
        String messageId = blankToNull(Values.toText(parameters.get(MESSAGE_ID)));
        if (!jetStream && (stream != null || messageId != null)) {
            throw new IllegalArgumentException(
                    "NATS: parameters '%s' and '%s' need %s=true".formatted(STREAM, MESSAGE_ID, JET_STREAM));
        }
        builder.stream(stream).messageId(messageId);
        Long timeoutMs = number(TIMEOUT_MS, parameters.get(TIMEOUT_MS));
        if (timeoutMs != null) {
            if (timeoutMs <= 0 || timeoutMs > MAX_TIMEOUT_MS) {
                throw new IllegalArgumentException(
                        "NATS: parameter '%s' must be between 1 and %d".formatted(TIMEOUT_MS, MAX_TIMEOUT_MS));
            }
            builder.timeout(Duration.ofMillis(timeoutMs));
        }
        return builder.build();
    }

    /** Subject, body and headers, shared with the request. */
    static OutboundMessage.Builder baseMessage(
            String subject, Map<String, Object> parameters, DelegateExecution execution) {
        OutboundMessage.Builder builder = OutboundMessage.builder(subject).body(bodyBytes(parameters.get(BODY)));
        Map<String, List<String>> headers = new LinkedHashMap<>();
        if (execution != null && bool(PROCESS_HEADERS, parameters.get(PROCESS_HEADERS), false)) {
            // process data is free text (a business key, an activity id with a non-ASCII name): encoded, see
            // HeaderValues
            addEncodedIfPresent(headers, HEADER_PROCESS_INSTANCE_ID, execution.getProcessInstanceId());
            addEncodedIfPresent(headers, HEADER_PROCESS_DEFINITION_ID, execution.getProcessDefinitionId());
            addEncodedIfPresent(headers, HEADER_BUSINESS_KEY, execution.getProcessBusinessKey());
            addEncodedIfPresent(headers, HEADER_ACTIVITY_ID, execution.getCurrentActivityId());
        }
        addTraceContext(headers, parameters, execution);
        addExplicitHeaders(headers, parameters.get(HEADERS));
        return builder.headers(headers);
    }

    private static byte[] bodyBytes(Object body) {
        if (body == null) {
            return new byte[0];
        }
        if (body instanceof byte[] raw) {
            return raw;
        }
        return Values.utf8(Values.toText(body));
    }

    private static void addTraceContext(
            Map<String, List<String>> headers, Map<String, Object> parameters, DelegateExecution execution) {
        String traceparent = Values.toText(parameters.get(TRACEPARENT));
        if (traceparent != null && !TRACEPARENT_FORMAT.matcher(traceparent).matches()) {
            throw new IllegalArgumentException(
                    "NATS: parameter '%s' is not a W3C traceparent (version-traceid-parentid-flags)"
                            .formatted(TRACEPARENT));
        }
        String tracestate = Values.toText(parameters.get(TRACESTATE));
        if (traceparent == null && execution != null) {
            Object variable = execution.getVariable(TRACEPARENT);
            String text = variable == null ? null : variable.toString();
            if (text != null && TRACEPARENT_FORMAT.matcher(text).matches()) {
                traceparent = text;
                if (tracestate == null && execution.getVariable(TRACESTATE) != null) {
                    String variableState = execution.getVariable(TRACESTATE).toString();
                    if (HeaderValues.isRepresentable(variableState)) {
                        tracestate = variableState;
                    } else {
                        LOG.warn("Process variable '{}' is not printable ASCII, not propagated", TRACESTATE);
                    }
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

    private static void addExplicitHeaders(Map<String, List<String>> headers, Object explicit) {
        if (explicit == null) {
            return;
        }
        if (!(explicit instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("NATS: parameter '%s' must be a map of header names to values, got %s"
                    .formatted(HEADERS, explicit.getClass().getName()));
        }
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            String name = Values.toText(entry.getKey());
            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException("NATS: header names must not be blank");
            }
            Object value = entry.getValue();
            if (value == null) {
                throw new IllegalArgumentException("NATS: header '%s' has no value".formatted(name));
            }
            List<String> values = new ArrayList<>();
            if (value instanceof Iterable<?> iterable) {
                for (Object element : iterable) {
                    values.add(headerValue(name, element));
                }
            } else {
                values.add(headerValue(name, value));
            }
            headers.put(name, values);
        }
    }

    private static String headerValue(String name, Object value) {
        if (value == null) {
            throw new IllegalArgumentException("NATS: header '%s' has no value".formatted(name));
        }
        return Values.toText(value);
    }

    private static void addEncodedIfPresent(Map<String, List<String>> headers, String name, String value) {
        addIfPresent(headers, name, HeaderValues.encode(value));
    }

    private static void addIfPresent(Map<String, List<String>> headers, String name, String value) {
        if (value != null && !value.isEmpty()) {
            headers.put(name, List.of(value));
        }
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text;
    }

    private static DeliveryMode deliveryMode(Object raw) {
        String text = Values.toText(raw);
        if (text == null || text.isBlank()) {
            return DeliveryMode.AFTER_COMMIT;
        }
        try {
            return DeliveryMode.valueOf(text.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) { // no cause: the library message quotes the text
            throw new IllegalArgumentException(
                    "NATS: parameter '%s' must be AFTER_COMMIT or IMMEDIATE".formatted(DELIVERY_MODE));
        }
    }

    static Long number(String name, Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof Number number) {
            double value = number.doubleValue();
            if (Double.isNaN(value) || Double.isInfinite(value)) {
                throw new IllegalArgumentException("NATS: parameter '%s' must be a finite number".formatted(name));
            }
            return number.longValue();
        }
        try {
            return Long.valueOf(raw.toString().trim());
        } catch (NumberFormatException e) {
            // no cause: the library's message quotes the text
            throw new IllegalArgumentException("NATS: parameter '%s' must be a number".formatted(name));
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
        throw new IllegalArgumentException("NATS: parameter '%s' must be true or false".formatted(name));
    }
}
