/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.kthoms.operaton.connector.a2a.A2aException;
import io.github.kthoms.operaton.connector.a2a.A2aService;
import io.github.kthoms.operaton.connector.a2a.A2aTaskState;
import io.github.kthoms.operaton.connector.a2a.internal.Json;
import io.github.kthoms.operaton.connector.a2a.internal.LongText;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.history.HistoricProcessInstance;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.impl.MessageCorrelationBuilderImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.runtime.MessageCorrelationBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Exposes configured process definitions as an A2A 1.0 agent (JSON-RPC binding, no streaming and no push
 * notifications). The class knows nothing about HTTP frameworks: the servlet layer passes the request body
 * and headers to {@link #handle} and the Agent Card request to {@link #agentCard}.
 *
 * <p>Each skill is a process definition. SendMessage starts an instance; the A2A task <em>is</em> the
 * process instance (task id = process instance id) and its state follows the instance: running is
 * {@code working}, waiting for the skill's input message is {@code input-required}, completed is
 * {@code completed} (the skill's output variables become artifacts), canceled through CancelTask or deleted by an operator is
 * {@code canceled}, terminated by the process is {@code failed}. The server keeps no state of its own; it
 * reads the engine's runtime and history data, so it needs history level {@code audit} or {@code full}.
 * Process instances not started through A2A are never visible as tasks.
 */
public final class A2aServer {

    /** Process variable with the text of the message (parts joined by a newline). */
    public static final String VAR_TEXT = "a2aText";
    /** Process variable with the first data part as JSON, when the message has one. */
    public static final String VAR_DATA = "a2aData";
    /** Process variable with the whole message as JSON. */
    public static final String VAR_MESSAGE = "a2aMessage";
    /** Process variable with the messageId of the latest message. */
    public static final String VAR_MESSAGE_ID = "a2aMessageId";
    /** Process variable with the context id of the task. */
    public static final String VAR_CONTEXT_ID = "a2aContextId";
    /** Process variable with the id of the skill the instance was started for. */
    public static final String VAR_SKILL_ID = "a2aSkillId";
    /**
     * Process variable with the caller that started the task: the name of a configured client, else
     * {@code client-<first 12 hex digits of the token's SHA-256>} for a bare bearer token (independent of the
     * other tokens), {@code anonymous} when the server serves callers without credentials.
     * A task is visible only to the caller that started it.
     */
    public static final String VAR_CLIENT = "a2aClient";
    /** Process variable a process sets to ask the client for input while its task is input-required. */
    public static final String VAR_PROMPT = "a2aPrompt";

    /** The name of the {@code message.metadata} entry that selects a skill. */
    public static final String SKILL_METADATA = "skillId";

    private static final String CANCEL_REASON = "Canceled via A2A CancelTask";
    private static final String ANONYMOUS = "anonymous";
    private static final int MAX_MESSAGE_ID_CHARS = 255;
    private static final int STRIPES = 64;
    private static final int MAX_REPORTED_TASKS = 1000;
    private static final Logger LOG = LoggerFactory.getLogger(A2aServer.class);
    private static final String DOMAIN = "a2a-protocol.org";
    private static final String ERROR_INFO = "type.googleapis.com/google.rpc.ErrorInfo";
    private static final String BAD_REQUEST = "type.googleapis.com/google.rpc.BadRequest";
    private static final DateTimeFormatter TIMESTAMP =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    private static final int PARSE_ERROR = -32700;
    private static final int INVALID_REQUEST = -32600;
    private static final int METHOD_NOT_FOUND = -32601;
    private static final int INVALID_PARAMS = -32602;
    private static final int INTERNAL_ERROR = -32603;
    private static final int TASK_NOT_FOUND = -32001;
    private static final int TASK_NOT_CANCELABLE = -32002;
    private static final int PUSH_NOT_SUPPORTED = -32003;
    private static final int UNSUPPORTED_OPERATION = -32004;
    private static final int VERSION_NOT_SUPPORTED = -32009;

    /** A JSON-RPC error with the A2A error details. */
    private static final class RpcError extends RuntimeException {
        private static final long serialVersionUID = 1L;

        final int code;
        final String reason;
        final transient Map<String, String> metadata;
        final transient String field;

        RpcError(int code, String reason, String message, Map<String, String> metadata, String field) {
            super(message);
            this.code = code;
            this.reason = reason;
            this.metadata = metadata;
            this.field = field;
        }
    }

    private final RuntimeService runtime;
    private final HistoryService history;
    private final A2aServerConfig config;
    private final ProcessEngineConfigurationImpl engineConfiguration;
    private final Clock clock;
    /** One accepted token: its SHA-256 digest and the client it identifies. */
    private record Credential(byte[] digest, String client) {}

    private final List<Credential> credentials = new ArrayList<>();
    private final Object[] startLocks = new Object[STRIPES];
    /** Tasks whose missing output variable was already logged at WARN (bounded, least recently added dropped). */
    private final java.util.Set<String> reportedTasks = java.util.Collections.newSetFromMap(
            java.util.Collections.synchronizedMap(new LinkedHashMap<String, Boolean>() {
                private static final long serialVersionUID = 1L;

                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
                    return size() > MAX_REPORTED_TASKS;
                }
            }));

    /** Same as {@link #A2aServer(ProcessEngine, A2aServerConfig, Clock)} with the system clock. */
    public A2aServer(ProcessEngine engine, A2aServerConfig config) {
        this(engine, config, Clock.systemUTC());
    }

    /**
     * @param engine the engine that runs the skills' processes
     * @param config validated and snapshotted; later changes to this object have no effect
     * @param clock time source for the task timestamps
     * @throws A2aException if the configuration is invalid or the engine's history level is too low
     */
    public A2aServer(ProcessEngine engine, A2aServerConfig config, Clock clock) {
        A2aServerConfig snapshot = config.copy();
        snapshot.validate();
        if (!(engine.getProcessEngineConfiguration() instanceof ProcessEngineConfigurationImpl impl)) {
            throw new A2aException("The A2A server needs an engine with a ProcessEngineConfigurationImpl");
        }
        String level = impl.getHistoryLevel().getName();
        if (!level.equals("audit") && !level.equals("full")) {
            throw new A2aException("The A2A server reads the results of finished process instances from the "
                    + "history; the engine's history level is '" + level + "', it must be audit or full");
        }
        this.engineConfiguration = impl;
        this.runtime = engine.getRuntimeService();
        this.history = engine.getHistoryService();
        this.config = snapshot;
        verifyEngine();
        this.clock = clock;
        for (String token : snapshot.getBearerTokens()) {
            byte[] digest = sha256(token);
            credentials.add(new Credential(digest, "client-" + hex(digest, 6)));
        }
        snapshot.getClients()
                .forEach((name, client) -> credentials.add(new Credential(sha256(client.getToken()), name)));
        requireDistinctClientIds(credentials.stream().map(Credential::client).toList());
        for (int i = 0; i < STRIPES; i++) {
            startLocks[i] = new Object();
        }
    }

    /**
     * Fails loudly, when the server is built, if the engine's correlation builder cannot be restricted to waiting
     * executions: otherwise every follow-up message to a task would fail with a reason that hides the cause. Builds a
     * correlation builder without executing it.
     *
     * @throws A2aException when a skill takes input and the engine's builder is not the expected class
     */
    private void verifyEngine() {
        config.getSkills().values().stream()
                .map(A2aServerConfig.Skill::getInputMessageName)
                .filter(java.util.Objects::nonNull)
                .findFirst()
                .ifPresent(name -> executionsOnly(runtime.createMessageCorrelation(name)));
    }

    /**
     * Restricts the correlation to waiting executions. The public builder interface has no such switch; the
     * implementation class has it on every supported minor (2.0, 2.1, 2.2, covered by the tests of each).
     */
    private static void executionsOnly(MessageCorrelationBuilder builder) {
        if (!(builder instanceof MessageCorrelationBuilderImpl impl)) {
            throw new A2aException(
                    "the engine's message correlation builder is a %s: only %s can be restricted to waiting executions, which follow-up messages to a task need"
                            .formatted(builder.getClass().getName(), MessageCorrelationBuilderImpl.class.getName()));
        }
        impl.executionsOnly();
    }

    // ---------------------------------------------------------------- Agent Card

    /**
     * The Agent Card.
     *
     * @param requestEndpointUrl the JSON-RPC endpoint URL as seen by this request; used when
     *     {@code publicUrl} is not configured
     */
    public A2aHttpResponse agentCard(String requestEndpointUrl) {
        boolean configured =
                config.getPublicUrl() != null && !config.getPublicUrl().isBlank();
        String endpoint = configured ? config.getPublicUrl() : requestEndpointUrl;
        ObjectNode card = Json.MAPPER.createObjectNode();
        card.put("name", config.getName());
        card.put("description", config.getDescription());
        ObjectNode iface = card.putArray("supportedInterfaces").addObject();
        iface.put("url", endpoint);
        iface.put("protocolBinding", "JSONRPC");
        iface.put("protocolVersion", A2aService.A2A_VERSION);
        if (config.getProviderOrganization() != null && config.getProviderUrl() != null) {
            ObjectNode provider = card.putObject("provider");
            provider.put("organization", config.getProviderOrganization());
            provider.put("url", config.getProviderUrl());
        }
        card.put("version", config.getVersion());
        if (config.getDocumentationUrl() != null) {
            card.put("documentationUrl", config.getDocumentationUrl());
        }
        ObjectNode capabilities = card.putObject("capabilities");
        capabilities.put("streaming", false);
        capabilities.put("pushNotifications", false);
        capabilities.put("extendedAgentCard", false);
        if (!credentials.isEmpty()) {
            card.putObject("securitySchemes")
                    .putObject("bearer")
                    .putObject("httpAuthSecurityScheme")
                    .put("scheme", "Bearer");
            card.putArray("securityRequirements")
                    .addObject()
                    .putObject("schemes")
                    .putObject("bearer")
                    .putArray("list");
        }
        ArrayNode modes = card.putArray("defaultInputModes");
        modes.add("text/plain").add("application/json");
        ArrayNode outputModes = card.putArray("defaultOutputModes");
        outputModes.add("text/plain").add("application/json");
        ArrayNode skills = card.putArray("skills");
        config.getSkills().forEach((id, skill) -> {
            ObjectNode node = skills.addObject();
            node.put("id", id);
            node.put("name", skill.getName() == null || skill.getName().isBlank() ? id : skill.getName());
            node.put("description", skill.getDescription());
            ArrayNode tags = node.putArray("tags");
            skill.getTags().forEach(tags::add);
            if (!skill.getExamples().isEmpty()) {
                ArrayNode examples = node.putArray("examples");
                skill.getExamples().forEach(examples::add);
            }
        });
        // a card whose URL comes from the request's Host header must not be served to other callers by a shared cache
        Map<String, String> cacheHeaders = configured
                ? Map.of("Cache-Control", "max-age=60")
                : Map.of("Cache-Control", "private, max-age=60", "Vary", "Host");
        return new A2aHttpResponse(200, cacheHeaders, Json.write(card));
    }

    // ---------------------------------------------------------------- JSON-RPC

    /**
     * Handles one JSON-RPC request.
     *
     * @param body the request body
     * @param headers the request headers; names are matched case-insensitively
     */
    public A2aHttpResponse handle(String body, Map<String, List<String>> headers) {
        String caller = authenticate(headers);
        if (caller == null) {
            return new A2aHttpResponse(
                    401,
                    Map.of("WWW-Authenticate", "Bearer"),
                    "{\"error\":{\"code\":401,\"status\":\"UNAUTHENTICATED\",\"message\":\"A valid bearer token is required\"}}");
        }
        JsonNode id = null;
        try {
            JsonNode request;
            try {
                request = Json.MAPPER.readTree(body);
            } catch (java.io.IOException e) {
                throw new RpcError(PARSE_ERROR, null, "Invalid JSON payload", Map.of(), null);
            }
            if (request == null || !request.isObject()) {
                throw new RpcError(INVALID_REQUEST, null, "Request payload validation error", Map.of(), null);
            }
            id = request.get("id");
            if (id == null
                    || !(id.isTextual() || id.isNumber())
                    || !"2.0".equals(Json.text(request, "jsonrpc"))
                    || Json.text(request, "method") == null) {
                id = id != null && (id.isTextual() || id.isNumber()) ? id : null;
                throw new RpcError(INVALID_REQUEST, null, "Request payload validation error", Map.of(), null);
            }
            requireSupportedVersion(headers);
            JsonNode params = request.get("params");
            JsonNode result = dispatch(request.get("method").asText(), params, caller);
            ObjectNode response = envelope(id);
            response.set("result", result);
            return ok(response);
        } catch (RpcError e) {
            return ok(errorResponse(id, e));
        } catch (RuntimeException e) {
            LOG.error("A2A request failed", e);
            return ok(errorResponse(id, new RpcError(INTERNAL_ERROR, null, "Internal error", Map.of(), null)));
        }
    }

    private JsonNode dispatch(String method, JsonNode params, String caller) {
        switch (method) {
            case "SendMessage":
                return sendMessage(object(params), caller);
            case "GetTask":
                return getTask(object(params), caller);
            case "CancelTask":
                return cancelTask(object(params), caller);
            case "SendStreamingMessage":
            case "SubscribeToTask":
            case "ListTasks":
            case "GetExtendedAgentCard":
                throw new RpcError(
                        UNSUPPORTED_OPERATION,
                        "UNSUPPORTED_OPERATION",
                        "This agent does not support " + method,
                        Map.of("method", method),
                        null);
            case "CreateTaskPushNotificationConfig":
            case "GetTaskPushNotificationConfig":
            case "ListTaskPushNotificationConfigs":
            case "DeleteTaskPushNotificationConfig":
                throw new RpcError(
                        PUSH_NOT_SUPPORTED,
                        "PUSH_NOTIFICATION_NOT_SUPPORTED",
                        "This agent does not support push notifications",
                        Map.of(),
                        null);
            default:
                throw new RpcError(METHOD_NOT_FOUND, null, "Method not found", Map.of("method", method), null);
        }
    }

    private static ObjectNode object(JsonNode params) {
        if (params == null || !params.isObject()) {
            throw invalid("params", "params must be an object");
        }
        return (ObjectNode) params;
    }

    private static RpcError invalid(String field, String description) {
        return new RpcError(INVALID_PARAMS, null, "Invalid parameters: " + description, Map.of(), field);
    }

    // ---------------------------------------------------------------- SendMessage

    private JsonNode sendMessage(ObjectNode params, String caller) {
        String tenant = Json.text(params, "tenant");
        if (tenant != null && !tenant.isBlank()) {
            throw invalid("tenant", "this agent does not use tenants");
        }
        JsonNode message = params.get("message");
        if (message == null || !message.isObject()) {
            throw invalid("message", "message is required");
        }
        String messageId = Json.text(message, "messageId");
        if (messageId == null || messageId.isBlank()) {
            throw invalid("message.messageId", "messageId is required");
        }
        if (messageId.length() > MAX_MESSAGE_ID_CHARS) {
            throw invalid("message.messageId", "messageId must have at most " + MAX_MESSAGE_ID_CHARS + " characters");
        }
        if (!"ROLE_USER".equals(Json.text(message, "role"))) {
            throw invalid("message.role", "role must be ROLE_USER");
        }
        JsonNode parts = message.get("parts");
        if (parts == null || !parts.isArray() || parts.isEmpty()) {
            throw invalid("message.parts", "At least one part is required");
        }
        boolean returnImmediately =
                params.path("configuration").path("returnImmediately").asBoolean(false);
        String taskId = Json.text(message, "taskId");
        String id = taskId == null || taskId.isBlank()
                ? startTask(message, messageId, caller)
                : continueTask(taskId, message, messageId, caller);
        ObjectNode task = awaitTask(id, returnImmediately, caller);
        ObjectNode result = Json.MAPPER.createObjectNode();
        result.set("task", task);
        return result;
    }

    private String startTask(JsonNode message, String messageId, String caller) {
        String skillId = skillId(message);
        A2aServerConfig.Skill skill = config.getSkills().get(skillId);
        String key = skill.getProcessDefinitionKey();
        // serialize the check and the start per messageId within this JVM; see the README for several nodes
        synchronized (startLocks[Math.floorMod((caller + ':' + messageId).hashCode(), STRIPES)]) {
            List<HistoricProcessInstance> existing = history.createHistoricProcessInstanceQuery()
                    .processDefinitionKey(key)
                    .processInstanceBusinessKey(messageId)
                    .variableValueEquals(VAR_CLIENT, caller)
                    .list();
            if (!existing.isEmpty()) {
                LOG.debug("A2A SendMessage with the known messageId; returning the task it started");
                return existing.get(0).getId();
            }
            return start(key, skillId, message, messageId, caller);
        }
    }

    private String start(String key, String skillId, JsonNode message, String messageId, String caller) {
        Map<String, Object> variables = messageVariables(message, messageId);
        variables.put(VAR_CLIENT, caller);
        String contextId = Json.text(message, "contextId");
        variables.put(
                VAR_CONTEXT_ID,
                contextId == null || contextId.isBlank() ? UUID.randomUUID().toString() : contextId);
        variables.put(VAR_SKILL_ID, skillId);
        storable(variables);
        String id = runtime.startProcessInstanceByKey(key, messageId, variables).getProcessInstanceId();
        LOG.debug("A2A SendMessage started process instance {} of skill {}", id, skillId);
        return id;
    }

    private String skillId(JsonNode message) {
        String requested = Json.text(message.path("metadata"), SKILL_METADATA);
        if (requested != null) {
            if (!config.getSkills().containsKey(requested)) {
                throw invalid(
                        "message.metadata." + SKILL_METADATA,
                        "unknown skill '" + requested + "'; the agent has "
                                + config.getSkills().keySet());
            }
            return requested;
        }
        if (config.getSkills().size() == 1) {
            return config.getSkills().keySet().iterator().next();
        }
        throw invalid(
                "message.metadata." + SKILL_METADATA,
                "this agent has several skills " + config.getSkills().keySet() + "; name one in message.metadata."
                        + SKILL_METADATA);
    }

    private String continueTask(String taskId, JsonNode message, String messageId, String caller) {
        TaskView view = view(taskId, caller);
        String contextId = Json.text(message, "contextId");
        if (contextId != null && !contextId.isBlank() && !contextId.equals(view.contextId)) {
            throw invalid("message.contextId", "contextId does not belong to task " + taskId);
        }
        A2aTaskState state = view.state;
        if (state.isFinal()) {
            throw new RpcError(
                    UNSUPPORTED_OPERATION,
                    "UNSUPPORTED_OPERATION",
                    "The task is in the terminal state " + state.wireValue() + " and takes no more messages",
                    Map.of("taskId", taskId),
                    null);
        }
        String messageName = view.skill.getInputMessageName();
        if (state != A2aTaskState.INPUT_REQUIRED || messageName == null) {
            throw new RpcError(
                    UNSUPPORTED_OPERATION,
                    "UNSUPPORTED_OPERATION",
                    "The task is not waiting for input",
                    Map.of("taskId", taskId),
                    null);
        }
        try {
            MessageCorrelationBuilder builder =
                    runtime.createMessageCorrelation(messageName).processInstanceId(taskId);
            // A follow-up must only ever reach the waiting task. Without this the engine falls back to a message START
            // event of the same name when the task stopped waiting meanwhile (even with a process instance id), and
            // the follow-up would start a new process.
            executionsOnly(builder);
            Map<String, Object> variables = messageVariables(message, messageId);
            storable(variables);
            builder.setVariables(variables).correlate();
        } catch (org.operaton.bpm.engine.MismatchingMessageCorrelationException e) {
            throw new RpcError(
                    UNSUPPORTED_OPERATION,
                    "UNSUPPORTED_OPERATION",
                    "The task is not waiting for input any more",
                    Map.of("taskId", taskId),
                    null);
        }
        return taskId;
    }

    /**
     * Replaces every text longer than the {@code string-variable-limit} by a JSON object value, which the engine
     * stores in a byte array row and which reads back as the same {@code String}: a message is never refused for its
     * length, and never reaches the database as a string variable it cannot hold. Runs before anything is started or
     * correlated.
     *
     * @throws A2aException when such a value is needed and the engine has no JSON serializer
     */
    private void storable(Map<String, Object> variables) {
        int limit = config.getStringVariableLimit();
        variables.replaceAll((name, value) -> LongText.value(value, limit, engineConfiguration));
    }

    private static Map<String, Object> messageVariables(JsonNode message, String messageId) {
        Map<String, Object> variables = new LinkedHashMap<>();
        List<String> texts = new ArrayList<>();
        String data = null;
        for (JsonNode part : message.get("parts")) {
            String text = Json.text(part, "text");
            if (text != null) {
                texts.add(text);
            } else if (part.has("data") && data == null) {
                data = Json.write(part.get("data"));
            }
        }
        variables.put(VAR_TEXT, String.join("\n", texts));
        if (data != null) {
            variables.put(VAR_DATA, data);
        }
        variables.put(VAR_MESSAGE, Json.write(message));
        variables.put(VAR_MESSAGE_ID, messageId);
        return variables;
    }

    /** Returns the task; unless {@code returnImmediately}, waits until it ends, needs input or the blocking timeout passes. */
    private ObjectNode awaitTask(String id, boolean returnImmediately, String caller) {
        long deadline = System.nanoTime() + config.getBlockingTimeout().toNanos();
        TaskView view = view(id, caller);
        while (!returnImmediately && !view.state.isSettled() && System.nanoTime() < deadline) {
            try {
                Thread.sleep(config.getPollInterval().toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new A2aException("Interrupted while waiting for task " + id, e);
            }
            view = view(id, caller);
        }
        return view.toJson();
    }

    // ---------------------------------------------------------------- GetTask, CancelTask

    private JsonNode getTask(ObjectNode params, String caller) {
        return view(requiredId(params), caller).toJson();
    }

    private JsonNode cancelTask(ObjectNode params, String caller) {
        String id = requiredId(params);
        TaskView view = view(id, caller);
        if (view.state.isFinal()) {
            throw new RpcError(
                    TASK_NOT_CANCELABLE,
                    "TASK_NOT_CANCELABLE",
                    "The task is already in the terminal state " + view.state.wireValue(),
                    Map.of("taskId", id),
                    null);
        }
        runtime.deleteProcessInstance(id, CANCEL_REASON);
        return view(id, caller).toJson();
    }

    private static String requiredId(ObjectNode params) {
        String id = Json.text(params, "id");
        if (id == null || id.isBlank()) {
            throw invalid("id", "id is required");
        }
        return id;
    }

    // ---------------------------------------------------------------- the task view of a process instance

    private final class TaskView {
        final String id;
        final String contextId;
        final A2aServerConfig.Skill skill;
        final A2aTaskState state;
        final String statusMessage;
        final long timestamp;
        final ObjectNode artifacts;

        TaskView(
                String id,
                String contextId,
                A2aServerConfig.Skill skill,
                A2aTaskState state,
                String statusMessage,
                long timestamp,
                ObjectNode artifacts) {
            this.id = id;
            this.contextId = contextId;
            this.skill = skill;
            this.state = state;
            this.statusMessage = statusMessage;
            this.timestamp = timestamp;
            this.artifacts = artifacts;
        }

        ObjectNode toJson() {
            ObjectNode task = Json.MAPPER.createObjectNode();
            task.put("id", id);
            task.put("contextId", contextId);
            ObjectNode status = task.putObject("status");
            status.put("state", state.wireValue());
            if (statusMessage != null) {
                ObjectNode message = status.putObject("message");
                message.put(
                        "messageId",
                        UUID.nameUUIDFromBytes((id + ":" + state).getBytes(StandardCharsets.UTF_8))
                                .toString());
                message.put("role", "ROLE_AGENT");
                message.put("contextId", contextId);
                message.put("taskId", id);
                message.putArray("parts").addObject().put("text", statusMessage);
            }
            status.put("timestamp", TIMESTAMP.format(java.time.Instant.ofEpochMilli(timestamp)));
            if (artifacts != null) {
                task.set("artifacts", artifacts.get("artifacts"));
            }
            return task;
        }
    }

    private TaskView view(String id, String caller) {
        HistoricProcessInstance instance = history.createHistoricProcessInstanceQuery()
                .processInstanceId(id)
                .singleResult();
        Map<String, HistoricVariableInstance> variables = new LinkedHashMap<>();
        if (instance != null) {
            history.createHistoricVariableInstanceQuery()
                    .processInstanceId(id)
                    .list()
                    .forEach(variable -> variables.put(variable.getName(), variable));
        }
        HistoricVariableInstance context = variables.get(VAR_CONTEXT_ID);
        HistoricVariableInstance skillVariable = variables.get(VAR_SKILL_ID);
        HistoricVariableInstance client = variables.get(VAR_CLIENT);
        A2aServerConfig.Skill skill =
                skillVariable == null ? null : config.getSkills().get(String.valueOf(skillVariable.getValue()));
        if (instance == null
                || context == null
                || skill == null
                || client == null
                || !caller.equals(client.getValue())
                || !skill.getProcessDefinitionKey().equals(instance.getProcessDefinitionKey())) {
            throw new RpcError(TASK_NOT_FOUND, "TASK_NOT_FOUND", "Task not found", Map.of("taskId", id), null);
        }
        String contextId = String.valueOf(context.getValue());
        String message = null;
        ObjectNode artifacts = null;
        A2aTaskState state;
        long timestamp = clock.millis();
        switch (instance.getState()) {
            case HistoricProcessInstance.STATE_COMPLETED:
                timestamp = instance.getEndTime() == null
                        ? timestamp
                        : instance.getEndTime().getTime();
                artifacts = Json.MAPPER.createObjectNode();
                String missing = collectArtifacts(skill, variables, artifacts.putArray("artifacts"));
                if (missing == null) {
                    state = A2aTaskState.COMPLETED;
                    if (artifacts.get("artifacts").isEmpty()) {
                        artifacts = null;
                    }
                } else {
                    state = A2aTaskState.FAILED;
                    artifacts = null;
                    message = "The process ended without setting the output variable '" + missing + "'";
                    if (reportedTasks.add(id)) {
                        LOG.warn("A2A skill process {} ended without the output variable {}", id, missing);
                    }
                }
                break;
            case HistoricProcessInstance.STATE_EXTERNALLY_TERMINATED:
                state = A2aTaskState.CANCELED;
                // the delete reason is an operator's text; it stays in the engine's history
                message = "Canceled";
                timestamp = instance.getEndTime() == null
                        ? timestamp
                        : instance.getEndTime().getTime();
                break;
            case HistoricProcessInstance.STATE_INTERNALLY_TERMINATED:
                // the engine reports a deletion through the Java API as internally terminated
                state = CANCEL_REASON.equals(instance.getDeleteReason()) ? A2aTaskState.CANCELED : A2aTaskState.FAILED;
                message = state == A2aTaskState.CANCELED ? "Canceled" : "The process was terminated";
                timestamp = instance.getEndTime() == null
                        ? timestamp
                        : instance.getEndTime().getTime();
                break;
            default:
                if (skill.getInputMessageName() != null && waitsFor(id, skill.getInputMessageName())) {
                    state = A2aTaskState.INPUT_REQUIRED;
                    HistoricVariableInstance prompt = variables.get(VAR_PROMPT);
                    message = prompt == null || prompt.getValue() == null
                            ? null
                            : prompt.getValue().toString();
                } else {
                    state = A2aTaskState.WORKING;
                    if (runtime.createIncidentQuery().processInstanceId(id).count() > 0) {
                        // A2A has no state for "stuck"; say so without the incident's internal message
                        message = "The process is blocked by an incident and waits for an operator";
                    }
                }
        }
        return new TaskView(id, contextId, skill, state, message, timestamp, artifacts);
    }

    private boolean waitsFor(String id, String messageName) {
        return runtime.createEventSubscriptionQuery()
                        .processInstanceId(id)
                        .eventType("message")
                        .eventName(messageName)
                        .count()
                > 0;
    }

    /** Adds one artifact per output variable; returns the name of the first one that is not set, or null. */
    private static String collectArtifacts(
            A2aServerConfig.Skill skill, Map<String, HistoricVariableInstance> variables, ArrayNode artifacts) {
        for (String name : skill.getOutputVariables()) {
            HistoricVariableInstance variable = variables.get(name);
            if (variable == null) {
                return name;
            }
            Object value = variable.getValue();
            ObjectNode artifact = artifacts.addObject();
            artifact.put("artifactId", name);
            artifact.put("name", name);
            ObjectNode part = artifact.putArray("parts").addObject();
            if (value instanceof CharSequence text) {
                part.put("text", text.toString());
                part.put("mediaType", "text/plain");
            } else {
                part.set("data", Json.toTree(value, "The output variable '" + name + "'"));
                part.put("mediaType", "application/json");
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- protocol plumbing

    /** The caller key of the request ({@link #VAR_CLIENT}), or null when the credentials are missing or wrong. */
    private String authenticate(Map<String, List<String>> headers) {
        if (credentials.isEmpty()) {
            return ANONYMOUS;
        }
        String authorization = header(headers, "Authorization");
        if (authorization == null || !authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return null;
        }
        byte[] presented = sha256(authorization.substring(7).trim());
        String client = null;
        // compare against every token (no early exit) so the time does not tell which one matched
        for (Credential credential : credentials) {
            if (MessageDigest.isEqual(credential.digest(), presented)) {
                client = credential.client();
            }
        }
        return client;
    }

    private static void requireSupportedVersion(Map<String, List<String>> headers) {
        String version = header(headers, "A2A-Version");
        // spec 3.6.2: an empty value means 0.3
        boolean supported = version != null
                && (version.trim().equals(A2aService.A2A_VERSION)
                        || version.trim().startsWith(A2aService.A2A_VERSION + "."));
        if (!supported) {
            throw new RpcError(
                    VERSION_NOT_SUPPORTED,
                    "VERSION_NOT_SUPPORTED",
                    "The A2A version '" + (version == null ? "" : version) + "' is not supported; send A2A-Version: "
                            + A2aService.A2A_VERSION,
                    Map.of(
                            "requestedVersion",
                            version == null ? "" : version,
                            "supportedVersions",
                            A2aService.A2A_VERSION),
                    null);
        }
    }

    private static String header(Map<String, List<String>> headers, String name) {
        for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
            if (entry.getKey().equalsIgnoreCase(name) && !entry.getValue().isEmpty()) {
                return entry.getValue().get(0);
            }
        }
        return null;
    }

    /** Two tokens that share a client id would share their tasks: refuse to start. */
    static void requireDistinctClientIds(List<String> clientIds) {
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (String id : clientIds) {
            if (!seen.add(id)) {
                throw new A2aException("A2A server: two tokens derive the same client id '" + id
                        + "' and would share their tasks; replace one of the tokens or configure it as a named client");
            }
        }
    }

    private static String hex(byte[] bytes, int count) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < count; i++) {
            text.append(String.format("%02x", bytes[i]));
        }
        return text.toString();
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new A2aException("SHA-256 is not available in this JVM", e);
        }
    }

    private static ObjectNode envelope(JsonNode id) {
        ObjectNode response = Json.MAPPER.createObjectNode();
        response.put("jsonrpc", "2.0");
        if (id == null) {
            response.putNull("id");
        } else {
            response.set("id", id);
        }
        return response;
    }

    private static ObjectNode errorResponse(JsonNode id, RpcError error) {
        ObjectNode response = envelope(id);
        ObjectNode node = response.putObject("error");
        node.put("code", error.code);
        node.put("message", error.getMessage());
        ArrayNode data = node.putArray("data");
        if (error.reason != null) {
            ObjectNode info = data.addObject();
            info.put("@type", ERROR_INFO);
            info.put("reason", error.reason);
            info.put("domain", DOMAIN);
            ObjectNode metadata = info.putObject("metadata");
            error.metadata.forEach(metadata::put);
            metadata.put("timestamp", TIMESTAMP.format(java.time.Instant.now()));
        }
        if (error.field != null) {
            ObjectNode bad = data.addObject();
            bad.put("@type", BAD_REQUEST);
            ObjectNode violation = bad.putArray("fieldViolations").addObject();
            violation.put("field", error.field);
            violation.put("description", error.getMessage());
        }
        if (data.isEmpty()) {
            node.remove("data");
        }
        return response;
    }

    private static A2aHttpResponse ok(ObjectNode response) {
        return new A2aHttpResponse(200, Map.of(), Json.write(response));
    }
}
