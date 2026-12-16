/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.outbound;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.cloudevents.CloudEvent;
import io.cloudevents.core.builder.CloudEventBuilder;
import io.github.kthoms.operaton.connector.cloudevents.internal.JsonErrors;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.Collection;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Builds a CloudEvents 1.0 event from the parameters of a service task and sends it to a target. Shared by the
 * {@code cloudevents} connector and the {@code cloudevents} delegate. Stateless and thread-safe.
 *
 * <table>
 *   <caption>Parameters (unknown parameters fail the task)</caption>
 *   <tr><td>{@code target}</td><td>name of a configured target; optional when there is a default</td></tr>
 *   <tr><td>{@code type}</td><td>required: the event type, for example {@code com.acme.order.shipped}</td></tr>
 *   <tr><td>{@code source}</td><td>URI reference; defaults to the target's {@code defaultSource}</td></tr>
 *   <tr><td>{@code id}</td><td>defaults to a random UUID; set it for a deterministic id that receivers can
 *       deduplicate across job retries</td></tr>
 *   <tr><td>{@code subject}</td><td>optional</td></tr>
 *   <tr><td>{@code time}</td><td>ISO-8601 text, {@code Date}, {@code Instant}, {@code OffsetDateTime} or
 *       {@code ZonedDateTime}; defaults to now</td></tr>
 *   <tr><td>{@code data}</td><td>text (sent as is), {@code byte[]} (as is), or a map, list, number, boolean or
 *       Jackson node (serialized to JSON)</td></tr>
 *   <tr><td>{@code dataContentType}</td><td>default {@code application/json}; JSON-serialized data needs a JSON type;
 *       text with a JSON type must be valid JSON</td></tr>
 *   <tr><td>{@code dataSchema}</td><td>optional URI</td></tr>
 *   <tr><td>{@code extensions}</td><td>map of extension attributes: names of 1-20 lower-case letters and digits,
 *       values text, boolean, 32-bit integer, URI, timestamp or bytes</td></tr>
 *   <tr><td>{@code processContext}</td><td>{@code true} adds the extensions {@code processinstanceid},
 *       {@code processdefinitionkey}, {@code businesskey} and {@code activityid}</td></tr>
 *   <tr><td>{@code mode}</td><td>{@code BINARY} or {@code STRUCTURED}; defaults to the target's</td></tr>
 *   <tr><td>{@code deliveryMode}</td><td>{@code AFTER_COMMIT} (default) or {@code IMMEDIATE}</td></tr>
 * </table>
 *
 * Outputs: {@code id}, {@code type}, {@code source}, {@code target}, {@code mode}, {@code deliveryMode}, and
 * {@code status} (the receiver's HTTP status; {@code IMMEDIATE} only).
 */
public final class EmitAction {

    /** The parameter {@code target}. */
    public static final String TARGET = "target";

    /** The parameter {@code type}. */
    public static final String TYPE = "type";

    /** The parameter {@code source}. */
    public static final String SOURCE = "source";

    /** The parameter {@code id}. */
    public static final String ID = "id";

    /** The parameter {@code subject}. */
    public static final String SUBJECT = "subject";

    /** The parameter {@code time}. */
    public static final String TIME = "time";

    /** The parameter {@code data}. */
    public static final String DATA = "data";

    /** The parameter {@code dataContentType}. */
    public static final String DATA_CONTENT_TYPE = "dataContentType";

    /** The parameter {@code dataSchema}. */
    public static final String DATA_SCHEMA = "dataSchema";

    /** The parameter {@code extensions}. */
    public static final String EXTENSIONS = "extensions";

    /** The parameter {@code processContext}. */
    public static final String PROCESS_CONTEXT = "processContext";

    /** The parameter {@code mode}. */
    public static final String MODE = "mode";

    /** The parameter {@code deliveryMode}. */
    public static final String DELIVERY_MODE = "deliveryMode";

    /** All parameter names. */
    public static final Set<String> PARAMETERS = Set.of(
            TARGET,
            TYPE,
            SOURCE,
            ID,
            SUBJECT,
            TIME,
            DATA,
            DATA_CONTENT_TYPE,
            DATA_SCHEMA,
            EXTENSIONS,
            PROCESS_CONTEXT,
            MODE,
            DELIVERY_MODE);

    private static final Logger LOG = LoggerFactory.getLogger(EmitAction.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern EXTENSION_NAME = Pattern.compile("[a-z0-9]{1,20}");
    private static final Set<String> CONTEXT_ATTRIBUTES =
            Set.of("specversion", "id", "source", "type", "datacontenttype", "dataschema", "subject", "time", "data");

    private EmitAction() {}

    /**
     * Builds and sends (now or after commit) an event.
     *
     * @param targets the configured targets
     * @param parameters the task's parameters
     * @param execution the running activity, {@code null} outside a process
     * @return the outputs
     * @throws IllegalArgumentException for an invalid or unknown parameter, naming it
     * @throws CloudEventDeliveryException for an {@code IMMEDIATE} delivery that failed
     * @throws IllegalStateException for {@code AFTER_COMMIT} outside an engine command
     */
    public static Map<String, Object> execute(
            CloudEventTargets targets, Map<String, Object> parameters, DelegateExecution execution) {
        return execute(targets, parameters, execution, outputs -> outputs);
    }

    /**
     * Like {@link #execute(CloudEventTargets, Map, DelegateExecution)}, but passes the outputs known before the send
     * ({@code id}, {@code type}, {@code source}, {@code target}, {@code mode}, {@code deliveryMode}) through
     * {@code beforeSend} first, and returns what it returns (plus {@code status}). The hook runs before anything is
     * sent, so it can refuse an event whose outputs could not be stored.
     *
     * @param beforeSend maps the outputs; an exception it throws stops the send
     */
    public static Map<String, Object> execute(
            CloudEventTargets targets,
            Map<String, Object> parameters,
            DelegateExecution execution,
            UnaryOperator<Map<String, Object>> beforeSend) {
        for (String name : parameters.keySet()) {
            if (!PARAMETERS.contains(name)) {
                throw new IllegalArgumentException("Unknown parameter '%s' for CloudEvents; known: %s"
                        .formatted(name, new java.util.TreeSet<>(PARAMETERS)));
            }
        }
        CloudEventSender sender = targets.get(text(parameters, TARGET));
        CloudEventTarget target = sender.target();
        EncodingMode mode = enumValue(parameters, MODE, EncodingMode.class, target.defaultMode());
        DeliveryMode deliveryMode = enumValue(parameters, DELIVERY_MODE, DeliveryMode.class, DeliveryMode.AFTER_COMMIT);
        CloudEvent event = buildEvent(parameters, target, execution);

        Map<String, Object> outputs = new LinkedHashMap<>();
        outputs.put("id", event.getId());
        outputs.put("type", event.getType());
        outputs.put("source", event.getSource().toString());
        outputs.put("target", target.name());
        outputs.put("mode", mode.name());
        outputs.put("deliveryMode", deliveryMode.name());
        outputs = new LinkedHashMap<>(beforeSend.apply(outputs));
        if (deliveryMode == DeliveryMode.IMMEDIATE) {
            outputs.put("status", sender.send(event, mode));
        } else {
            afterCommit(targets, sender, event, mode);
        }
        return outputs;
    }

    /** Builds the event from the parameters; public for tests and callers that send themselves. */
    public static CloudEvent buildEvent(
            Map<String, Object> parameters, CloudEventTarget target, DelegateExecution execution) {
        String type = text(parameters, TYPE);
        if (type == null || type.isBlank()) {
            throw new IllegalArgumentException("CloudEvents: parameter '%s' is required".formatted(TYPE));
        }
        String source = text(parameters, SOURCE);
        if (source == null || source.isBlank()) {
            source = target.defaultSource();
        }
        if (source == null) {
            throw new IllegalArgumentException(
                    "CloudEvents: parameter '%s' is required (or set a default source on target '%s')"
                            .formatted(SOURCE, target.name()));
        }
        String id = text(parameters, ID);
        CloudEventBuilder builder = CloudEventBuilder.v1()
                .withId(id == null || id.isBlank() ? UUID.randomUUID().toString() : id)
                .withType(type)
                .withSource(uri(SOURCE, source))
                .withTime(time(parameters.get(TIME)));
        String subject = text(parameters, SUBJECT);
        if (subject != null && !subject.isEmpty()) {
            builder.withSubject(subject);
        }
        String schema = text(parameters, DATA_SCHEMA);
        if (schema != null && !schema.isEmpty()) {
            builder.withDataSchema(uri(DATA_SCHEMA, schema));
        }
        applyData(builder, parameters);
        applyExtensions(builder, parameters.get(EXTENSIONS));
        if (flag(parameters.get(PROCESS_CONTEXT))) {
            if (execution == null) {
                throw new IllegalArgumentException(
                        "CloudEvents: '%s' needs a process execution, but the event is not sent from a process"
                                .formatted(PROCESS_CONTEXT));
            }
            builder.withExtension("processinstanceid", execution.getProcessInstanceId());
            builder.withExtension("processdefinitionkey", processDefinitionKey(execution));
            if (execution.getProcessBusinessKey() != null) {
                builder.withExtension("businesskey", execution.getProcessBusinessKey());
            }
            if (execution.getCurrentActivityId() != null) {
                builder.withExtension("activityid", execution.getCurrentActivityId());
            }
        }
        try {
            return builder.build();
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("CloudEvents: the event is invalid: " + e.getMessage(), e);
        }
    }

    private static String processDefinitionKey(DelegateExecution execution) {
        return execution
                .getProcessEngineServices()
                .getRepositoryService()
                .getProcessDefinition(execution.getProcessDefinitionId())
                .getKey();
    }

    private static void applyData(CloudEventBuilder builder, Map<String, Object> parameters) {
        Object data = parameters.get(DATA);
        String contentType = text(parameters, DATA_CONTENT_TYPE);
        if (data == null) {
            if (contentType != null && !contentType.isBlank()) {
                throw new IllegalArgumentException(
                        "CloudEvents: '%s' is set but there is no '%s'".formatted(DATA_CONTENT_TYPE, DATA));
            }
            return;
        }
        String type = contentType == null || contentType.isBlank() ? "application/json" : contentType.trim();
        boolean json = isJson(type);
        byte[] bytes;
        if (data instanceof byte[] raw) {
            bytes = raw;
        } else if (data instanceof CharSequence chars) {
            String textual = chars.toString();
            if (json) {
                try {
                    JSON.readTree(textual);
                } catch (JsonProcessingException e) {
                    // no cause: Jackson's exception carries a snippet of the text, and the stack trace of a failed task
                    // is
                    // stored in the engine database
                    throw new IllegalArgumentException(
                            "CloudEvents: '%s' is declared as %s but the text is not valid JSON: %s"
                                    .formatted(DATA, type, JsonErrors.describe(e)));
                }
            }
            bytes = textual.getBytes(StandardCharsets.UTF_8);
        } else if (data instanceof Map<?, ?>
                || data instanceof Collection<?>
                || data instanceof Number
                || data instanceof Boolean
                || data instanceof JsonNode) {
            if (!json) {
                throw new IllegalArgumentException(
                        "CloudEvents: '%s' of type %s is serialized to JSON, but '%s' is %s; pass text or bytes for other formats"
                                .formatted(DATA, data.getClass().getSimpleName(), DATA_CONTENT_TYPE, type));
            }
            try {
                bytes = JSON.writeValueAsBytes(data);
            } catch (JsonProcessingException e) {
                throw new IllegalArgumentException(
                        "CloudEvents: '%s' cannot be serialized to JSON: %s".formatted(DATA, JsonErrors.describe(e)));
            }
        } else {
            throw new IllegalArgumentException(
                    "CloudEvents: '%s' of type %s is not supported; use text, bytes, a map, a list, a number, a boolean or a JSON node"
                            .formatted(DATA, data.getClass().getName()));
        }
        builder.withData(type, bytes);
    }

    private static boolean isJson(String contentType) {
        String lower = contentType.toLowerCase(Locale.ROOT);
        int semicolon = lower.indexOf(';');
        String media = (semicolon < 0 ? lower : lower.substring(0, semicolon)).trim();
        return media.equals("application/json") || media.endsWith("+json");
    }

    private static void applyExtensions(CloudEventBuilder builder, Object extensions) {
        if (extensions == null) {
            return;
        }
        if (!(extensions instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("CloudEvents: '%s' must be a map, got %s"
                    .formatted(EXTENSIONS, extensions.getClass().getName()));
        }
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            String name = String.valueOf(entry.getKey());
            if (!EXTENSION_NAME.matcher(name).matches()) {
                throw new IllegalArgumentException(
                        "CloudEvents: extension name '%s' is invalid: use 1-20 lower-case letters and digits"
                                .formatted(name));
            }
            if (CONTEXT_ATTRIBUTES.contains(name)) {
                throw new IllegalArgumentException(
                        "CloudEvents: '%s' is a context attribute, not an extension".formatted(name));
            }
            Object value = entry.getValue();
            if (value == null) {
                throw new IllegalArgumentException("CloudEvents: extension '%s' has no value".formatted(name));
            }
            if (value instanceof String text) {
                builder.withExtension(name, text);
            } else if (value instanceof Boolean flag) {
                builder.withExtension(name, flag);
            } else if (value instanceof Byte || value instanceof Short || value instanceof Integer) {
                builder.withExtension(name, ((Number) value).intValue());
            } else if (value instanceof Long number) {
                if (number < Integer.MIN_VALUE || number > Integer.MAX_VALUE) {
                    throw new IllegalArgumentException(
                            "CloudEvents: extension '%s' is %d, which does not fit the 32-bit Integer type; pass text"
                                    .formatted(name, number));
                }
                builder.withExtension(name, number.intValue());
            } else if (value instanceof URI uri) {
                builder.withExtension(name, uri);
            } else if (value instanceof OffsetDateTime time) {
                builder.withExtension(name, time);
            } else if (value instanceof byte[] bytes) {
                builder.withExtension(name, bytes);
            } else {
                throw new IllegalArgumentException(
                        "CloudEvents: extension '%s' has the unsupported type %s; use text, boolean, 32-bit integer, URI, timestamp or bytes"
                                .formatted(name, value.getClass().getName()));
            }
        }
    }

    private static OffsetDateTime time(Object value) {
        if (value == null) {
            return OffsetDateTime.now(ZoneOffset.UTC);
        }
        if (value instanceof OffsetDateTime offset) {
            return offset;
        }
        if (value instanceof ZonedDateTime zoned) {
            return zoned.toOffsetDateTime();
        }
        if (value instanceof Instant instant) {
            return instant.atOffset(ZoneOffset.UTC);
        }
        if (value instanceof Date date) {
            return date.toInstant().atOffset(ZoneOffset.UTC);
        }
        if (value instanceof CharSequence chars) {
            try {
                return OffsetDateTime.parse(chars);
            } catch (DateTimeParseException e) {
                throw new IllegalArgumentException(
                        "CloudEvents: '%s' is not an RFC 3339 / ISO-8601 timestamp with offset: '%s'"
                                .formatted(TIME, chars),
                        e);
            }
        }
        throw new IllegalArgumentException("CloudEvents: '%s' of type %s is not supported"
                .formatted(TIME, value.getClass().getName()));
    }

    private static URI uri(String parameter, String value) {
        try {
            return URI.create(value.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(
                    "CloudEvents: '%s' is not a valid URI reference: '%s'".formatted(parameter, value), e);
        }
    }

    private static boolean flag(Object value) {
        if (value == null) {
            return false;
        }
        if (value instanceof Boolean flag) {
            return flag;
        }
        String text = value.toString().trim();
        if (text.equalsIgnoreCase("true")) {
            return true;
        }
        if (text.equalsIgnoreCase("false")) {
            return false;
        }
        throw new IllegalArgumentException(
                "CloudEvents: '%s' must be true or false, got '%s'".formatted(PROCESS_CONTEXT, text));
    }

    private static String text(Map<String, Object> parameters, String name) {
        Object value = parameters.get(name);
        return value == null ? null : value.toString();
    }

    private static <E extends Enum<E>> E enumValue(
            Map<String, Object> parameters, String name, Class<E> type, E fallback) {
        String text = text(parameters, name);
        if (text == null || text.isBlank()) {
            return fallback;
        }
        try {
            return Enum.valueOf(type, text.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(
                    "CloudEvents: '%s' must be one of %s, got '%s'"
                            .formatted(name, List.of(type.getEnumConstants()), text),
                    e);
        }
    }

    /**
     * Sends the event after the current engine transaction committed, on the sender threads; a failed delivery goes to
     * the failure handler, an event that cannot be queued to its {@code onRejected}.
     */
    private static void afterCommit(
            CloudEventTargets targets, CloudEventSender sender, CloudEvent event, EncodingMode mode) {
        String description = "CloudEvent '%s' (id %s) to target '%s'"
                .formatted(event.getType(), event.getId(), sender.target().name());
        CommandContext commandContext;
        try {
            commandContext = Context.getCommandContext();
        } catch (IllegalStateException e) {
            throw noCommand(description, e);
        }
        if (commandContext == null) {
            throw noCommand(description, null);
        }
        DeliveryFailureHandler failureHandler = targets.failureHandler();
        // The engine fires COMMITTED before it closes the command's database connection: a send with retries and
        // back-off in here would hold that connection (and the job thread) for as long as the receiver is down. Only
        // hand the send over to the bounded sender threads and return.
        AfterCommitBuffer.add(
                commandContext,
                targets.dispatcher(),
                sender.target().name(),
                description,
                failureHandler,
                new AfterCommitSend(sender, event, mode, description, failureHandler));
    }

    /** One queued after-commit send; carries what is needed to report it when it cannot be sent. */
    private record AfterCommitSend(
            CloudEventSender sender,
            CloudEvent event,
            EncodingMode mode,
            String description,
            DeliveryFailureHandler failureHandler)
            implements AfterCommitDispatcher.Task {

        @Override
        public void run() {
            try {
                sender.send(event, mode);
            } catch (RuntimeException e) {
                report(e);
            }
        }

        @Override
        public void onAbandoned(RuntimeException reason) {
            report(new CloudEventDeliveryException(
                    reason.getMessage(), sender.target().name(), 0, 0, reason));
        }

        private void report(RuntimeException failure) {
            try {
                failureHandler.onFailure(description, failure);
            } catch (RuntimeException | Error handlerFailure) {
                if (handlerFailure instanceof VirtualMachineError vme) {
                    // rethrown, not swallowed: on the abandon path the dispatcher logs it and close() rethrows it
                    // after the last abandoned message; on a sender thread the uncaught-exception handler prints it
                    throw vme;
                }
                // nobody is waiting on a sender thread: the failure of the handler itself must still be visible
                handlerFailure.addSuppressed(failure);
                LOG.error("The CloudEvents failure handler failed for {}", description, handlerFailure);
            }
        }
    }

    private static IllegalStateException noCommand(String description, Throwable cause) {
        return new IllegalStateException(
                "Cannot send %s after commit: no engine command is active; use deliveryMode IMMEDIATE outside a process"
                        .formatted(description),
                cause);
    }
}
