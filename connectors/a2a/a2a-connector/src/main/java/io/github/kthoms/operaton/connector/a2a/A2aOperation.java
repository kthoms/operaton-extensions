/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.kthoms.operaton.connector.a2a.internal.JobMessageKey;
import io.github.kthoms.operaton.connector.a2a.internal.Json;
import io.github.kthoms.operaton.connector.a2a.internal.LongText;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.operaton.bpm.engine.delegate.BpmnError;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity;
import org.operaton.bpm.engine.impl.persistence.entity.JobEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The operations of the A2A connector, shared by the connector ({@code a2a}) and the delegates. Inputs
 * and outputs are plain maps with the names below.
 *
 * <p>{@link #SEND} sends a message and waits for the task to settle (polling {@code GetTask}),
 * {@link #GET_TASK} reads one task, {@link #CANCEL_TASK} cancels one. See the README for the inputs and
 * outputs.
 */
public enum A2aOperation {
    SEND("send"),
    GET_TASK("getTask"),
    CANCEL_TASK("cancelTask");

    // inputs
    public static final String OPERATION = "operation";
    public static final String CONNECTION = "connection";
    public static final String URL = "url";
    public static final String MESSAGE = "message";
    public static final String DATA = "data";
    public static final String PARTS = "parts";
    public static final String CONTEXT_ID = "contextId";
    public static final String TASK_ID = "taskId";
    public static final String REFERENCE_TASK_IDS = "referenceTaskIds";
    public static final String MESSAGE_ID = "messageId";
    public static final String METADATA = "metadata";
    public static final String ACCEPTED_OUTPUT_MODES = "acceptedOutputModes";
    public static final String HISTORY_LENGTH = "historyLength";
    public static final String HEADERS = "headers";
    public static final String WAIT_TIMEOUT = "waitTimeout";
    public static final String POLL_INTERVAL = "pollInterval";
    public static final String ON_AGENT_FAILURE = "onAgentFailure";
    public static final String ERROR_VARIABLE_PREFIX = "errorVariablePrefix";
    /** Delegates only: the variable that receives {@link #TEXT}. */
    public static final String RESULT_VARIABLE = "resultVariable";

    // outputs
    public static final String RESPONSE_TYPE = "responseType";
    public static final String STATE = "state";
    public static final String TEXT = "text";
    public static final String STATUS_MESSAGE = "statusMessage";
    public static final String ARTIFACT_TEXT = "artifactText";
    public static final String ARTIFACTS = "artifacts";
    public static final String TASK = "task";

    /** Default of {@link #ERROR_VARIABLE_PREFIX}. */
    public static final String DEFAULT_ERROR_VARIABLE_PREFIX = "a2a";

    private static final String ROLE_USER = "ROLE_USER";
    private static final Logger LOG = LoggerFactory.getLogger(A2aOperation.class);

    private final String id;

    A2aOperation(String id) {
        this.id = id;
    }

    /** Whether the operation changes the agent's task (send, cancelTask); getTask only reads it. */
    public boolean changesAgent() {
        return switch (this) {
            case SEND, CANCEL_TASK -> true;
            case GET_TASK -> false;
        };
    }

    /** The value of the {@code operation} input. */
    public String id() {
        return id;
    }

    /** Reads the {@code operation} input; {@code send} when absent. @throws A2aException for an unknown operation */
    public static A2aOperation from(Object value) {
        if (value == null || value.toString().isBlank()) {
            return SEND;
        }
        String text = value.toString().trim();
        for (A2aOperation operation : values()) {
            if (operation.id.equalsIgnoreCase(text)) {
                return operation;
            }
        }
        throw new A2aException("Unknown A2A operation '" + text + "'; use send, getTask or cancelTask");
    }

    /** What to do when the agent ends a sent task in a state other than completed. */
    enum FailureMode {
        BPMN_ERROR,
        INCIDENT,
        RESULT;

        static FailureMode parse(String value) {
            if (value == null) {
                return BPMN_ERROR;
            }
            return switch (value.toLowerCase(Locale.ROOT)) {
                case "bpmnerror" -> BPMN_ERROR;
                case "incident" -> INCIDENT;
                case "result" -> RESULT;
                default ->
                    throw new A2aException("onAgentFailure must be bpmnError, incident or result, not '" + value + "'");
            };
        }
    }

    /**
     * Runs the operation.
     *
     * @param inputs the input parameters (see the constants)
     * @param service the client of the engine's {@link A2aPlugin}
     * @param execution the calling execution; may be null outside a process (then no error variables are set)
     * @return the output parameters
     * @throws BpmnError when {@code send} ends in a state other than completed and {@code onAgentFailure} is {@code bpmnError}
     * @throws A2aTaskOutcomeException the same with {@code onAgentFailure=incident}
     * @throws A2aException on every other failure (bad input, transport, protocol error, timeout)
     */
    public Map<String, Object> execute(Map<String, Object> inputs, A2aService service, DelegateExecution execution) {
        Map<String, String> headers = stringMap(inputs.get(HEADERS), HEADERS);
        headers.keySet().forEach(name -> A2aService.requireSettableHeader(name, "input headers"));
        A2aService.Target target = service.resolve(string(inputs, CONNECTION), string(inputs, URL));
        A2aService.requireNotConnectionHeader(target, headers);
        A2aService.Endpoint endpoint = service.endpoint(target);
        return switch (this) {
            case SEND -> send(inputs, service, execution, target, endpoint, headers);
            case GET_TASK -> read("GetTask", inputs, service, target, endpoint, headers);
            case CANCEL_TASK -> read("CancelTask", inputs, service, target, endpoint, headers);
        };
    }

    // ---------------------------------------------------------------- send

    private Map<String, Object> send(
            Map<String, Object> inputs,
            A2aService service,
            DelegateExecution execution,
            A2aService.Target target,
            A2aService.Endpoint endpoint,
            Map<String, String> headers) {
        FailureMode mode = FailureMode.parse(string(inputs, ON_AGENT_FAILURE));
        Duration wait = duration(inputs, WAIT_TIMEOUT, service.defaultWaitTimeout());
        Duration poll = duration(inputs, POLL_INTERVAL, service.defaultPollInterval());
        Integer historyLength = integer(inputs, HISTORY_LENGTH);

        ObjectNode params = Json.MAPPER.createObjectNode();
        if (endpoint.tenant() != null) {
            params.put("tenant", endpoint.tenant());
        }
        params.set("message", message(inputs, execution, service));
        ObjectNode configuration = params.putObject("configuration");
        configuration.put("returnImmediately", true);
        List<String> modes = stringList(inputs.get(ACCEPTED_OUTPUT_MODES), ACCEPTED_OUTPUT_MODES);
        if (!modes.isEmpty()) {
            ArrayNode array = configuration.putArray("acceptedOutputModes");
            modes.forEach(array::add);
        }
        if (historyLength != null) {
            configuration.put("historyLength", historyLength);
        }

        JsonNode result = service.call(target, endpoint, "SendMessage", params, headers);
        JsonNode reply = result.get("message");
        if (reply != null) {
            return messageOutputs(reply, service);
        }
        JsonNode task = result.get("task");
        if (task == null) {
            throw new A2aException("The agent's SendMessage result holds neither a task nor a message");
        }
        long deadline = System.nanoTime() + wait.toNanos();
        while (!state(task).isSettled()) {
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) {
                throw new A2aTimeoutException(
                        Json.text(task, "id"),
                        "The agent task " + Json.text(task, "id") + " is still " + state(task) + " after " + wait
                                + "; it keeps running at the agent. Raise waitTimeout or poll with the getTask operation");
            }
            pause(Math.min(poll.toNanos(), remaining));
            ObjectNode get = Json.MAPPER.createObjectNode();
            if (endpoint.tenant() != null) {
                get.put("tenant", endpoint.tenant());
            }
            get.put("id", Json.text(task, "id"));
            if (historyLength != null) {
                get.put("historyLength", historyLength);
            }
            task = service.call(target, endpoint, "GetTask", get, headers);
        }
        Map<String, Object> outputs = taskOutputs(task, service);
        A2aTaskState state = state(task);
        if (state != A2aTaskState.COMPLETED && mode != FailureMode.RESULT) {
            throw outcome(
                    state,
                    outputs,
                    mode,
                    execution,
                    string(inputs, ERROR_VARIABLE_PREFIX),
                    service.stringVariableLimit());
        }
        return outputs;
    }

    private static RuntimeException outcome(
            A2aTaskState state,
            Map<String, Object> outputs,
            FailureMode mode,
            DelegateExecution execution,
            String prefixInput,
            int stringVariableLimit) {
        String statusMessage = (String) outputs.get(STATUS_MESSAGE);
        A2aTaskOutcomeException outcome = new A2aTaskOutcomeException(
                state,
                (String) outputs.get(TASK_ID),
                (String) outputs.get(CONTEXT_ID),
                statusMessage,
                nullSafe(outputs));
        if (mode == FailureMode.INCIDENT) {
            return outcome;
        }
        if (execution != null) {
            String prefix = prefixInput == null ? DEFAULT_ERROR_VARIABLE_PREFIX : prefixInput;
            ProcessEngineConfigurationImpl configuration = (ProcessEngineConfigurationImpl)
                    execution.getProcessEngine().getProcessEngineConfiguration();
            try {
                // a text longer than the string-variable-limit becomes a JSON object value, never a database error
                execution.setVariable(prefix + "State", state.name());
                execution.setVariable(
                        prefix + "TaskId", LongText.textValue(outcome.taskId(), stringVariableLimit, configuration));
                execution.setVariable(
                        prefix + "ContextId",
                        LongText.textValue(outcome.contextId(), stringVariableLimit, configuration));
                execution.setVariable(
                        prefix + "StatusMessage",
                        LongText.textValue(statusMessage, stringVariableLimit, configuration));
            } catch (A2aException e) {
                // the agent already ended the task in this state: the storage problem must not hide it
                LOG.error(
                        "The error variables of the A2A task {} could not be stored: {}",
                        outcome.taskId(),
                        e.getMessage());
                return new A2aException(
                        outcome.getMessage() + " (not raised as the BPMN error " + outcome.errorCode()
                                + " because its variables cannot be stored: " + e.getMessage() + ")",
                        outcome);
            }
        }
        return new BpmnError(outcome.errorCode(), outcome.getMessage());
    }

    /** Map.copyOf rejects null values, the outputs may hold them. */
    private static Map<String, Object> nullSafe(Map<String, Object> outputs) {
        Map<String, Object> copy = new LinkedHashMap<>();
        outputs.forEach((key, value) -> {
            if (value != null) {
                copy.put(key, value);
            }
        });
        return copy;
    }

    private static void pause(long nanos) {
        try {
            Thread.sleep(Math.max(1, nanos / 1_000_000));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new A2aException("Interrupted while waiting for the agent task", e);
        }
    }

    // ---------------------------------------------------------------- getTask, cancelTask

    private Map<String, Object> read(
            String method,
            Map<String, Object> inputs,
            A2aService service,
            A2aService.Target target,
            A2aService.Endpoint endpoint,
            Map<String, String> headers) {
        String taskId = string(inputs, TASK_ID);
        if (taskId == null) {
            throw new A2aException("The " + id + " operation needs the input taskId");
        }
        ObjectNode params = Json.MAPPER.createObjectNode();
        if (endpoint.tenant() != null) {
            params.put("tenant", endpoint.tenant());
        }
        params.put("id", taskId);
        Integer historyLength = integer(inputs, HISTORY_LENGTH);
        if (historyLength != null && this == GET_TASK) {
            params.put("historyLength", historyLength);
        }
        return taskOutputs(service.call(target, endpoint, method, params, headers), service);
    }

    // ---------------------------------------------------------------- building the message

    private static ObjectNode message(Map<String, Object> inputs, DelegateExecution execution, A2aService service) {
        ObjectNode message = Json.MAPPER.createObjectNode();
        message.put("messageId", messageId(inputs, execution, service));
        message.put("role", ROLE_USER);
        ArrayNode parts = message.putArray("parts");
        String text = string(inputs, MESSAGE);
        if (text != null) {
            parts.addObject().put("text", text).put("mediaType", "text/plain");
        }
        if (inputs.get(DATA) != null) {
            ObjectNode dataPart = parts.addObject();
            dataPart.set("data", json(inputs.get(DATA), DATA));
            dataPart.put("mediaType", "application/json");
        }
        Object extra = inputs.get(PARTS);
        if (extra != null) {
            if (!(extra instanceof Collection<?> collection)) {
                throw new A2aException("The input parts must be a list of part maps");
            }
            for (Object item : collection) {
                parts.add(part(item));
            }
        }
        if (parts.isEmpty()) {
            throw new A2aException("A message needs content: set message, data or parts");
        }
        putIfPresent(message, "contextId", string(inputs, CONTEXT_ID));
        putIfPresent(message, "taskId", string(inputs, TASK_ID));
        List<String> references = stringList(inputs.get(REFERENCE_TASK_IDS), REFERENCE_TASK_IDS);
        if (!references.isEmpty()) {
            ArrayNode array = message.putArray("referenceTaskIds");
            references.forEach(array::add);
        }
        if (inputs.get(METADATA) != null) {
            JsonNode metadata = json(inputs.get(METADATA), METADATA);
            if (!metadata.isObject()) {
                throw new A2aException("The input metadata must be a map / JSON object");
            }
            message.set("metadata", metadata);
        }
        return message;
    }

    /**
     * The messageId: the input, else a name-based UUID that is stable across the retries of one job.
     *
     * <p>Inside a job (an {@code asyncBefore} task, a retry after an incident) the UUID is named from the job id and
     * the place of the send in the process ({@link JobMessageKey}): the activity and the number of its send in this
     * run of the job (the first one keeps the id of 0.2.0), or, in an instance a signal or message thrown in the job
     * continues, its root process instance and the path to the send.
     * The job keeps its id when it is retried and runs the same steps again, so an agent that deduplicates by
     * messageId does not start a second task; every send within one run (a loop back to the task, the items of a
     * multi-instance activity, the children of a call activity, the instances a signal continues) gets its own id.
     * The activity instance id cannot serve there, because it is generated inside the job's transaction, which
     * rolls back on a failure. Outside a job (the call runs in the caller's transaction) the key is the activity
     * instance, so each execution of the task sends a new id.
     */
    private static String messageId(Map<String, Object> inputs, DelegateExecution execution, A2aService service) {
        String given = string(inputs, MESSAGE_ID);
        if (given != null) {
            return given;
        }
        if (execution != null) {
            return derivedMessageId(execution, service);
        }
        return UUID.randomUUID().toString();
    }

    /** The default messageId of a send by {@code execution} (see {@link #messageId}); visible for the key tests. */
    static String derivedMessageId(DelegateExecution execution, A2aService service) {
        String key;
        // a DelegateExecution exists only inside an engine command, so there is always a command context
        CommandContext commandContext = Context.getCommandContext();
        JobEntity job = commandContext.getCurrentJob();
        if (job != null) {
            if (!(execution instanceof ExecutionEntity entity)) {
                throw new A2aException("Cannot derive a messageId from an execution of type "
                        + execution.getClass().getName() + "; set the input messageId");
            }
            key = JobMessageKey.derive(entity, job, commandContext, service.messagePasses());
        } else if (execution.getActivityInstanceId() != null) {
            key = execution.getProcessInstanceId() + ":" + execution.getActivityInstanceId();
        } else {
            return UUID.randomUUID().toString();
        }
        return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)).toString();
    }

    private static ObjectNode part(Object item) {
        if (!(item instanceof Map<?, ?> map)) {
            throw new A2aException("Every entry of parts must be a map with text, url, raw or data");
        }
        ObjectNode part = Json.MAPPER.createObjectNode();
        int content = 0;
        for (String key : List.of("text", "url", "raw", "data")) {
            if (map.get(key) != null) {
                content++;
                if (key.equals("data")) {
                    part.set(key, json(map.get(key), "parts.data"));
                } else {
                    part.put(key, map.get(key).toString());
                }
            }
        }
        if (content != 1) {
            throw new A2aException("Every entry of parts needs exactly one of text, url, raw, data");
        }
        for (String key : List.of("mediaType", "filename")) {
            if (map.get(key) != null) {
                part.put(key, map.get(key).toString());
            }
        }
        if (map.get("metadata") != null) {
            part.set("metadata", json(map.get("metadata"), "parts.metadata"));
        }
        return part;
    }

    // ---------------------------------------------------------------- mapping the answer

    private static A2aTaskState state(JsonNode task) {
        JsonNode status = task.get("status");
        if (status == null) {
            throw new A2aException("The agent returned a task without status");
        }
        return A2aTaskState.fromWire(Json.text(status, "state"));
    }

    private static Map<String, Object> messageOutputs(JsonNode message, A2aService service) {
        Map<String, Object> outputs = new LinkedHashMap<>();
        outputs.put(RESPONSE_TYPE, "message");
        outputs.put(TASK_ID, Json.text(message, "taskId"));
        outputs.put(CONTEXT_ID, Json.text(message, "contextId"));
        outputs.put(STATE, null);
        String text = text(message.get("parts"));
        outputs.put(TEXT, text);
        outputs.put(STATUS_MESSAGE, null);
        outputs.put(ARTIFACT_TEXT, null);
        outputs.put(ARTIFACTS, null);
        outputs.put(TASK, null);
        limit(outputs, service);
        return outputs;
    }

    private static Map<String, Object> taskOutputs(JsonNode task, A2aService service) {
        A2aTaskState state = state(task);
        String statusMessage = text(task.path("status").path("message").get("parts"));
        StringBuilder artifactText = new StringBuilder();
        JsonNode artifacts = task.get("artifacts");
        if (artifacts != null && artifacts.isArray()) {
            for (JsonNode artifact : artifacts) {
                String text = text(artifact.get("parts"));
                if (text != null) {
                    if (artifactText.length() > 0) {
                        artifactText.append('\n');
                    }
                    artifactText.append(text);
                }
            }
        }
        String artifactResult = artifactText.length() == 0 ? null : artifactText.toString();
        Map<String, Object> outputs = new LinkedHashMap<>();
        outputs.put(RESPONSE_TYPE, "task");
        outputs.put(TASK_ID, Json.text(task, "id"));
        outputs.put(CONTEXT_ID, Json.text(task, "contextId"));
        outputs.put(STATE, state.name());
        outputs.put(TEXT, artifactResult != null ? artifactResult : statusMessage);
        outputs.put(STATUS_MESSAGE, statusMessage);
        outputs.put(ARTIFACT_TEXT, artifactResult);
        outputs.put(
                ARTIFACTS,
                artifacts != null && artifacts.isArray() && !artifacts.isEmpty() ? Json.write(artifacts) : null);
        outputs.put(TASK, Json.write(task));
        limit(outputs, service);
        return outputs;
    }

    /** The text parts of a part array, joined by a newline; null when there are none. */
    private static String text(JsonNode parts) {
        if (parts == null || !parts.isArray()) {
            return null;
        }
        List<String> texts = new ArrayList<>();
        for (JsonNode part : parts) {
            String text = Json.text(part, "text");
            if (text != null) {
                texts.add(text);
            }
        }
        return texts.isEmpty() ? null : String.join("\n", texts);
    }

    private static void limit(Map<String, Object> outputs, A2aService service) {
        outputs.forEach((name, value) -> {
            if (value instanceof String text && text.length() > service.maxResultChars()) {
                throw new A2aException("The output '" + name + "' has " + text.length() + " characters, more than "
                        + "max-result-chars (" + service.maxResultChars() + "); raise the limit or ask the agent "
                        + "for less (acceptedOutputModes, historyLength)");
            }
        });
    }

    // ---------------------------------------------------------------- reading inputs

    private static String string(Map<String, Object> inputs, String name) {
        Object value = inputs.get(name);
        if (value == null) {
            return null;
        }
        if (!(value instanceof CharSequence)) {
            throw new A2aException("The input " + name + " must be a string, not "
                    + value.getClass().getSimpleName());
        }
        String text = value.toString().trim();
        return text.isEmpty() ? null : text;
    }

    private static Integer integer(Map<String, Object> inputs, String name) {
        Object value = inputs.get(name);
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            return Integer.valueOf(value.toString().trim());
        } catch (NumberFormatException e) {
            throw new A2aException("The input " + name + " must be a whole number, not '" + value + "'", e);
        }
    }

    private static Duration duration(Map<String, Object> inputs, String name, Duration fallback) {
        String value = string(inputs, name);
        if (value == null) {
            return fallback;
        }
        try {
            Duration duration = Duration.parse(value);
            if (duration.isNegative() || duration.isZero()) {
                throw new A2aException("The input " + name + " must be a positive duration, not '" + value + "'");
            }
            return duration;
        } catch (DateTimeParseException e) {
            throw new A2aException(
                    "The input " + name + " must be an ISO-8601 duration such as PT30S, not '" + value + "'", e);
        }
    }

    private static List<String> stringList(Object value, String name) {
        if (value == null) {
            return List.of();
        }
        if (value instanceof CharSequence text) {
            return text.toString().isBlank()
                    ? List.of()
                    : List.of(text.toString().trim());
        }
        if (value instanceof Collection<?> collection) {
            List<String> result = new ArrayList<>();
            for (Object item : collection) {
                if (item == null) {
                    throw new A2aException("The input " + name + " must not contain null");
                }
                result.add(item.toString());
            }
            return result;
        }
        throw new A2aException("The input " + name + " must be a list of strings");
    }

    private static Map<String, String> stringMap(Object value, String name) {
        Map<String, String> result = new LinkedHashMap<>();
        if (value == null) {
            return result;
        }
        if (!(value instanceof Map<?, ?> map)) {
            throw new A2aException("The input " + name + " must be a map");
        }
        map.forEach((key, entry) -> {
            if (key == null || entry == null) {
                throw new A2aException("The input " + name + " must not contain null keys or values");
            }
            result.put(key.toString(), entry.toString());
        });
        return result;
    }

    /** A map, a list, or a string holding JSON (also anything whose toString() is JSON, such as a Spin node). */
    private static JsonNode json(Object value, String name) {
        if (value instanceof Map<?, ?> || value instanceof Collection<?>) {
            return Json.toTree(value, "The input " + name);
        }
        return Json.parse(value.toString(), "The input " + name);
    }

    private static void putIfPresent(ObjectNode node, String field, String value) {
        if (value != null) {
            node.put(field, value);
        }
    }
}
