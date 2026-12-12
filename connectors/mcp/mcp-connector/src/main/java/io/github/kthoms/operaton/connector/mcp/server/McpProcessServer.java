/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.mcp.server;

import io.github.kthoms.operaton.connector.mcp.McpException;
import io.github.kthoms.operaton.connector.mcp.internal.Json;
import io.github.kthoms.operaton.connector.mcp.internal.LongText;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpStatelessSyncServer;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpStatelessServerTransport;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.history.HistoricProcessInstance;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The inbound side: exposes configured process definitions as MCP tools, so an AI agent can start a process
 * and ask for the state of the instance it started. The class knows nothing about the HTTP framework: it
 * builds an SDK server on the transport it is given ({@link #buildServer}) and authenticates bearer tokens
 * ({@link #authenticate}); the Spring Boot starter provides the servlet transport and the filter.
 *
 * <p>Every instance started through a tool carries the process variables {@value #VAR_CLIENT} (the caller)
 * and {@value #VAR_TOOL} (the tool). The status tool answers only for the caller's own instances, and
 * reports another caller's instance exactly as an unknown one. The server reads results from the history, so
 * it needs the history level {@code audit} or {@code full}.
 */
public final class McpProcessServer {

    /** Process variable holding the client that started the instance: the client's name, {@code client-<hash>} for a bare bearer token, or {@code anonymous}. */
    public static final String VAR_CLIENT = "mcpClient";

    /** Process variable holding the name of the tool that started the instance. */
    public static final String VAR_TOOL = "mcpTool";

    /** Name of the built-in status tool. */
    public static final String STATUS_TOOL = "get_process_instance_status";

    /** Key of the caller in the {@link McpTransportContext} the transport builds for a request. */
    public static final String CONTEXT_CLIENT = "operaton.mcp.client";

    private static final Logger LOG = LoggerFactory.getLogger(McpProcessServer.class);
    /** The client of a server that allows anonymous callers. */
    public static final String ANONYMOUS = "anonymous";

    private static final int MAX_BEARER_PREFIX = 7;

    private final RuntimeService runtime;
    private final HistoryService history;
    private final McpServerConfig config;
    private final ProcessEngineConfigurationImpl engineConfiguration;
    /** One accepted token: its SHA-256 digest, the client it identifies and the tools it may call (null: all). */
    private record Credential(byte[] digest, String client, java.util.Set<String> tools) {}

    private final List<Credential> credentials = new ArrayList<>();

    /**
     * @param engine the engine that runs the tools' processes
     * @param config the configuration; validated and snapshotted here, later changes to this object have no effect
     * @throws McpException if the configuration is invalid or the engine's history level is too low
     */
    public McpProcessServer(ProcessEngine engine, McpServerConfig config) {
        McpServerConfig snapshot = config.copy();
        snapshot.validate();
        if (!(engine.getProcessEngineConfiguration() instanceof ProcessEngineConfigurationImpl impl)) {
            throw new McpException("The MCP server needs an engine with a ProcessEngineConfigurationImpl");
        }
        String level = impl.getHistoryLevel().getName();
        if (!level.equals("audit") && !level.equals("full")) {
            throw new McpException("The MCP server reads the results of finished process instances from the "
                    + "history; the engine's history level is '" + level + "', it must be audit or full");
        }
        this.runtime = engine.getRuntimeService();
        this.history = engine.getHistoryService();
        this.config = snapshot;
        this.engineConfiguration = impl;
        for (String token : snapshot.getBearerTokens()) {
            byte[] digest = sha256(token);
            credentials.add(new Credential(digest, "client-" + hex(digest, 6), null));
        }
        snapshot.getClients()
                .forEach((name, client) -> credentials.add(new Credential(
                        sha256(client.getToken()),
                        name,
                        client.getTools().isEmpty() ? null : java.util.Set.copyOf(client.getTools()))));
        requireDistinctClients(credentials.stream().map(Credential::client).toList());
        if (credentials.isEmpty()) {
            LOG.warn("The MCP server allows anonymous callers: every caller is the same client and can call every "
                    + "tool; only the Origin and Host checks protect it");
        }
    }

    /** @throws McpException naming the id if two tokens map to the same client (a digest prefix collision) */
    static void requireDistinctClients(List<String> clientIds) {
        java.util.Set<String> ids = new java.util.HashSet<>();
        for (String id : clientIds) {
            if (!ids.add(id)) {
                throw new McpException("MCP server: two tokens share the client id '" + id
                        + "' (a digest prefix collision); change one of the tokens");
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

    // ---------------------------------------------------------------- authentication

    /**
     * Identifies the caller.
     *
     * @param authorization the value of the {@code Authorization} header, or null
     * @return the client id of the matching token (the name of a configured client, else {@code client-<12
     *     hex digits of the token's SHA-256>}, which does not depend on the other tokens), {@code anonymous} when
     *     the server allows anonymous callers, or null when the caller is not authenticated
     */
    public String authenticate(String authorization) {
        if (credentials.isEmpty()) {
            return ANONYMOUS;
        }
        if (authorization == null
                || authorization.length() <= MAX_BEARER_PREFIX
                || !authorization.regionMatches(true, 0, "Bearer ", 0, MAX_BEARER_PREFIX)) {
            return null;
        }
        byte[] presented = sha256(authorization.substring(MAX_BEARER_PREFIX).trim());
        String client = null;
        // compare against every token (no early exit) so the time does not tell which one matched
        for (Credential credential : credentials) {
            if (MessageDigest.isEqual(credential.digest(), presented)) {
                client = credential.client();
            }
        }
        return client;
    }

    /** Whether the client may call the tool: every tool unless the client's configuration lists some. */
    boolean mayCall(String client, String tool) {
        for (Credential credential : credentials) {
            if (credential.client().equals(client)) {
                return credential.tools() == null || credential.tools().contains(tool);
            }
        }
        return client.equals(ANONYMOUS);
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new McpException("SHA-256 is not available in this JVM", e);
        }
    }

    // ---------------------------------------------------------------- the SDK server

    /**
     * Builds the MCP server on {@code transport}: the configured tools and, unless disabled, the status
     * tool. Streamable HTTP, stateless: a request needs no session, so any node of a cluster can answer it.
     */
    public McpStatelessSyncServer buildServer(McpStatelessServerTransport transport) {
        McpServer.StatelessSyncSpecification spec = McpServer.sync(transport)
                .serverInfo(config.getName(), config.getVersion())
                .capabilities(
                        McpSchema.ServerCapabilities.builder().tools(false).build());
        if (config.getInstructions() != null && !config.getInstructions().isBlank()) {
            spec.instructions(config.getInstructions());
        }
        config.getTools()
                .forEach((name, tool) -> spec.toolCall(toolDescription(name, tool), (context, request) -> {
                    String client = client(context);
                    return mayCall(client, name)
                            ? startProcess(name, tool, client, request.arguments())
                            : forbidden(name);
                }));
        // a client sees only the tools it may call
        spec.addToolFilter((context, tool) -> mayCall(client(context), tool.name()));
        if (config.isStatusTool()) {
            spec.toolCall(statusToolDescription(), (context, request) -> {
                String client = client(context);
                return mayCall(client, STATUS_TOOL) ? status(client, request.arguments()) : forbidden(STATUS_TOOL);
            });
        }
        return spec.build();
    }

    private static String client(McpTransportContext context) {
        Object client = context.get(CONTEXT_CLIENT);
        if (!(client instanceof String name) || name.isBlank()) {
            // the transport's context extractor sets it for every authenticated request: failing here means the server
            // was wired without it
            throw new McpException("The request carries no authenticated client; the transport's context "
                    + "extractor must set '" + CONTEXT_CLIENT + "'");
        }
        return name;
    }

    private static McpSchema.Tool toolDescription(String name, McpServerConfig.Tool tool) {
        Map<String, Object> properties = new LinkedHashMap<>();
        List<String> required = new ArrayList<>();
        tool.getInputs().forEach((inputName, input) -> {
            Map<String, Object> property = new LinkedHashMap<>();
            property.put("type", input.getType());
            property.put("description", input.getDescription());
            properties.put(inputName, property);
            if (input.isRequired()) {
                required.add(inputName);
            }
        });
        return McpSchema.Tool.builder()
                .name(name)
                .title(tool.getTitle() == null || tool.getTitle().isBlank() ? name : tool.getTitle())
                .description(tool.getDescription())
                .inputSchema(new McpSchema.JsonSchema("object", properties, required, false, null, null))
                .annotations(McpSchema.ToolAnnotations.builder()
                        .readOnlyHint(false)
                        .destructiveHint(false)
                        .idempotentHint(false)
                        .openWorldHint(false)
                        .build())
                .build();
    }

    private McpSchema.Tool statusToolDescription() {
        Map<String, Object> id = new LinkedHashMap<>();
        id.put("type", "string");
        id.put("description", "The processInstanceId returned when the process was started");
        return McpSchema.Tool.builder()
                .name(STATUS_TOOL)
                .title("Process instance status")
                .description("Returns the status (running, completed, failed, canceled or suspended) of a process "
                        + "instance started through this server and, once completed, its outputs.")
                .inputSchema(new McpSchema.JsonSchema(
                        "object", Map.of("processInstanceId", id), List.of("processInstanceId"), false, null, null))
                .annotations(McpSchema.ToolAnnotations.builder()
                        .readOnlyHint(true)
                        .idempotentHint(true)
                        .openWorldHint(false)
                        .build())
                .build();
    }

    // ---------------------------------------------------------------- starting a process

    private McpSchema.CallToolResult startProcess(
            String name, McpServerConfig.Tool tool, String client, Map<String, Object> arguments) {
        Map<String, Object> variables;
        try {
            variables = variables(tool, arguments);
        } catch (InvalidArgumentException e) {
            return failure(e.getMessage());
        }
        variables.put(VAR_CLIENT, client);
        variables.put(VAR_TOOL, name);
        try {
            storable(variables);
        } catch (McpException e) {
            // an argument longer than the string-variable-limit needs a JSON serializer in the engine: say so
            LOG.error("MCP tool '{}': an argument cannot be stored as a process variable: {}", name, e.getMessage());
            return failure("The process could not be started: " + e.getMessage());
        }
        ProcessInstance instance;
        try {
            instance = runtime.startProcessInstanceByKey(tool.getProcessDefinitionKey(), variables);
        } catch (RuntimeException e) {
            LOG.error("MCP tool '{}': starting the process '{}' failed", name, tool.getProcessDefinitionKey(), e);
            return failure("The process could not be started; the engine log has the reason");
        }
        String id = instance.getProcessInstanceId();
        long deadline = System.nanoTime() + config.getBlockingTimeout().toNanos();
        Snapshot snapshot = snapshot(id, name, tool);
        while (snapshot.waiting() && System.nanoTime() < deadline) {
            pause(Math.min(config.getPollInterval().toNanos(), Math.max(1, deadline - System.nanoTime())));
            snapshot = snapshot(id, name, tool);
        }
        return result(snapshot);
    }

    /**
     * Replaces every text longer than the {@code string-variable-limit} by a JSON object value, which the engine
     * stores in a byte array row and which reads back as the same {@code String}: the argument of an agent is never
     * refused for its length, and never reaches the database as a string variable it cannot hold.
     *
     * @throws McpException when such a value is needed and the engine has no JSON serializer
     */
    private void storable(Map<String, Object> variables) {
        int limit = config.getStringVariableLimit();
        variables.replaceAll((variable, value) -> LongText.value(value, limit, engineConfiguration));
    }

    private static final class InvalidArgumentException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        InvalidArgumentException(String message) {
            super(message);
        }
    }

    private static Map<String, Object> variables(McpServerConfig.Tool tool, Map<String, Object> arguments) {
        Map<String, Object> given = arguments == null ? Map.of() : arguments;
        for (String argument : given.keySet()) {
            if (!tool.getInputs().containsKey(argument)) {
                throw new InvalidArgumentException("Unknown argument '" + argument + "'; the tool accepts "
                        + tool.getInputs().keySet());
            }
        }
        Map<String, Object> variables = new LinkedHashMap<>();
        tool.getInputs().forEach((inputName, input) -> {
            Object value = given.get(inputName);
            if (value == null) {
                if (input.isRequired()) {
                    throw new InvalidArgumentException("The argument '" + inputName + "' is required");
                }
                return;
            }
            variables.put(inputName, convert(inputName, input.getType(), value));
        });
        return variables;
    }

    private static Object convert(String name, String type, Object value) {
        switch (type) {
            case "string":
                if (value instanceof CharSequence text) {
                    return text.toString();
                }
                break;
            case "integer":
                if (value instanceof Number number) {
                    java.math.BigDecimal exact = number instanceof java.math.BigDecimal big
                            ? big
                            : number instanceof java.math.BigInteger integer
                                    ? new java.math.BigDecimal(integer)
                                    : number instanceof Double || number instanceof Float
                                            ? exactOrNull(number.doubleValue())
                                            : java.math.BigDecimal.valueOf(number.longValue());
                    try {
                        if (exact != null) {
                            return exact.longValueExact();
                        }
                    } catch (ArithmeticException e) {
                        throw new InvalidArgumentException("The argument '" + name
                                + "' must be a whole number within the range of a 64-bit integer");
                    }
                }
                break;
            case "number":
                if (value instanceof Number number) {
                    return number.doubleValue();
                }
                break;
            case "boolean":
                if (value instanceof Boolean) {
                    return value;
                }
                break;
            case "object":
                if (value instanceof Map<?, ?>) {
                    return Json.write(value);
                }
                break;
            case "array":
                if (value instanceof List<?>) {
                    return Json.write(value);
                }
                break;
            default:
                throw new McpException("unsupported input type '" + type + "'");
        }
        throw new InvalidArgumentException("The argument '" + name + "' must be of type " + type);
    }

    /** The value as a decimal, or null for NaN and infinity. */
    private static java.math.BigDecimal exactOrNull(double value) {
        return Double.isNaN(value) || Double.isInfinite(value) ? null : java.math.BigDecimal.valueOf(value);
    }

    private static void pause(long nanos) {
        try {
            Thread.sleep(Math.max(1, nanos / 1_000_000));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new McpException("Interrupted while waiting for the process instance", e);
        }
    }

    // ---------------------------------------------------------------- the status tool

    private McpSchema.CallToolResult status(String client, Map<String, Object> arguments) {
        Object id = arguments == null ? null : arguments.get("processInstanceId");
        if (!(id instanceof String instanceId) || instanceId.isBlank()) {
            return failure("The argument 'processInstanceId' is required");
        }
        Optional<Snapshot> snapshot = snapshotOf(instanceId.trim(), client);
        if (snapshot.isEmpty()) {
            return failure("No process instance '" + instanceId.trim() + "' was started through this server by you");
        }
        return result(snapshot.get());
    }

    // ---------------------------------------------------------------- reading the instance

    /** The state of one instance as reported to the caller. */
    private record Snapshot(
            String processInstanceId, String tool, String status, String message, Map<String, Object> outputs) {

        /** Running and not blocked: worth waiting for. */
        boolean waiting() {
            return status.equals("running") && message == null;
        }
    }

    private Optional<Snapshot> snapshotOf(String processInstanceId, String client) {
        Map<String, HistoricVariableInstance> own = ownVariables(processInstanceId);
        HistoricVariableInstance owner = own.get(VAR_CLIENT);
        HistoricVariableInstance toolVariable = own.get(VAR_TOOL);
        if (owner == null || toolVariable == null || !client.equals(owner.getValue())) {
            return Optional.empty();
        }
        String name = String.valueOf(toolVariable.getValue());
        McpServerConfig.Tool tool = config.getTools().get(name);
        if (tool == null) {
            LOG.warn(
                    "Process instance {} was started by the MCP tool '{}', which is no longer configured; "
                            + "reporting its status without outputs",
                    processInstanceId,
                    name);
            tool = new McpServerConfig.Tool();
        }
        return Optional.of(snapshot(processInstanceId, name, tool));
    }

    private Map<String, HistoricVariableInstance> ownVariables(String processInstanceId) {
        Map<String, HistoricVariableInstance> variables = new LinkedHashMap<>();
        history.createHistoricVariableInstanceQuery()
                .processInstanceId(processInstanceId)
                .variableNameIn(VAR_CLIENT, VAR_TOOL)
                .list()
                .forEach(variable -> variables.put(variable.getName(), variable));
        return variables;
    }

    private Snapshot snapshot(String processInstanceId, String name, McpServerConfig.Tool tool) {
        HistoricProcessInstance instance = history.createHistoricProcessInstanceQuery()
                .processInstanceId(processInstanceId)
                .singleResult();
        if (instance == null) {
            throw new McpException("The process instance " + processInstanceId
                    + " is not in the history; check the history level and the history cleanup settings");
        }
        String state = instance.getState();
        switch (state) {
            case HistoricProcessInstance.STATE_ACTIVE:
                if (runtime.createIncidentQuery()
                                .processInstanceId(processInstanceId)
                                .count()
                        > 0) {
                    return new Snapshot(
                            processInstanceId,
                            name,
                            "running",
                            "The process is blocked by an incident and waits for an operator",
                            null);
                }
                return new Snapshot(processInstanceId, name, "running", null, null);
            case HistoricProcessInstance.STATE_SUSPENDED:
                return new Snapshot(processInstanceId, name, "suspended", null, null);
            case HistoricProcessInstance.STATE_EXTERNALLY_TERMINATED:
                return new Snapshot(processInstanceId, name, "canceled", "The process was canceled", null);
            case HistoricProcessInstance.STATE_INTERNALLY_TERMINATED:
                return new Snapshot(processInstanceId, name, "failed", "The process was terminated", null);
            case HistoricProcessInstance.STATE_COMPLETED:
                return completed(processInstanceId, name, tool);
            default:
                throw new McpException(
                        "The process instance " + processInstanceId + " is in the unknown state '" + state + "'");
        }
    }

    private Snapshot completed(String processInstanceId, String name, McpServerConfig.Tool tool) {
        Map<String, Object> outputs = new LinkedHashMap<>();
        if (!tool.getOutputVariables().isEmpty()) {
            Map<String, HistoricVariableInstance> found = new LinkedHashMap<>();
            history.createHistoricVariableInstanceQuery()
                    .processInstanceId(processInstanceId)
                    .variableNameIn(tool.getOutputVariables().toArray(new String[0]))
                    .list()
                    .forEach(variable -> found.put(variable.getName(), variable));
            List<String> missing = new ArrayList<>();
            for (String variable : tool.getOutputVariables()) {
                HistoricVariableInstance value = found.get(variable);
                if (value == null) {
                    missing.add(variable);
                } else {
                    outputs.put(variable, Json.toTree(value.getValue(), "The output variable '" + variable + "'"));
                }
            }
            if (!missing.isEmpty()) {
                LOG.warn(
                        "Process instance {} of the MCP tool '{}' ended without the output variables {}",
                        processInstanceId,
                        name,
                        missing);
                return new Snapshot(
                        processInstanceId,
                        name,
                        "failed",
                        "The process ended without setting the output variables " + missing,
                        null);
            }
        }
        return new Snapshot(processInstanceId, name, "completed", null, outputs);
    }

    // ---------------------------------------------------------------- building results

    private static McpSchema.CallToolResult result(Snapshot snapshot) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("processInstanceId", snapshot.processInstanceId());
        body.put("tool", snapshot.tool());
        body.put("status", snapshot.status());
        if (snapshot.message() != null) {
            body.put("message", snapshot.message());
        }
        if (snapshot.outputs() != null) {
            body.put("outputs", snapshot.outputs());
        }
        return McpSchema.CallToolResult.builder()
                .addTextContent(Json.write(body))
                .structuredContent(body)
                .isError(snapshot.status().equals("failed"))
                .build();
    }

    private static McpSchema.CallToolResult forbidden(String tool) {
        LOG.warn("An MCP client called the tool '{}' that its configuration does not allow", tool);
        return failure("This client is not allowed to call the tool '" + tool + "'");
    }

    private static McpSchema.CallToolResult failure(String message) {
        return McpSchema.CallToolResult.builder()
                .addTextContent(message)
                .isError(true)
                .build();
    }
}
