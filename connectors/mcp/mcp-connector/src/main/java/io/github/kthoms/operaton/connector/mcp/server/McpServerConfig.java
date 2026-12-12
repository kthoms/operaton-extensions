/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.mcp.server;

import io.github.kthoms.operaton.connector.mcp.McpException;
import io.github.kthoms.operaton.connector.mcp.internal.LongText;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Configuration of the inbound side: the MCP server a Spring Boot (or any servlet) application exposes.
 * Each {@link Tool} makes one process definition callable as an MCP tool; the built-in status tool reads
 * the state of a process instance started that way.
 */
public class McpServerConfig {

    /** Default of {@link #setBlockingTimeout}. */
    public static final Duration DEFAULT_BLOCKING_TIMEOUT = Duration.ofSeconds(5);

    /** Largest accepted {@link #setBlockingTimeout}: a waiting call holds a servlet thread. */
    public static final Duration MAX_BLOCKING_TIMEOUT = Duration.ofMinutes(1);

    /** What the SDK accepts as a client name: letters, digits, {@code _}, {@code .}, {@code -}. */
    static final Pattern CLIENT_NAME = Pattern.compile("[A-Za-z0-9_.-]{1,64}");

    /** Default of {@link #setPollInterval}. */
    public static final Duration DEFAULT_POLL_INTERVAL = Duration.ofMillis(100);

    /** The types an {@link Input} may declare (JSON Schema types). */
    public static final Set<String> INPUT_TYPES = Set.of("string", "integer", "number", "boolean", "object", "array");

    /** What the SDK accepts as a tool name. */
    static final Pattern TOOL_NAME = Pattern.compile("[A-Za-z0-9_.-]{1,128}");

    /** One input of a tool: a process variable the caller supplies. */
    public static class Input {

        private String type = "string";
        private String description;
        private boolean required;

        public String getType() {
            return type;
        }

        /**
         * The JSON Schema type: {@code string} (default), {@code integer}, {@code number}, {@code boolean},
         * {@code object} or {@code array}. Objects and arrays reach the process as JSON strings.
         */
        public void setType(String type) {
            this.type = type;
        }

        public String getDescription() {
            return description;
        }

        /** What the input means, for the calling agent. Required. */
        public void setDescription(String description) {
            this.description = description;
        }

        public boolean isRequired() {
            return required;
        }

        /** Whether the caller must supply the input. Default false. */
        public void setRequired(boolean required) {
            this.required = required;
        }

        Input copy() {
            Input copy = new Input();
            copy.type = type;
            copy.description = description;
            copy.required = required;
            return copy;
        }
    }

    /** One named client: its bearer token and, optionally, the tools it may call. */
    public static class Client {

        private String token;
        private List<String> tools = new ArrayList<>();

        public String getToken() {
            return token;
        }

        /** The client's bearer token. Required. */
        public void setToken(String token) {
            this.token = token;
        }

        public List<String> getTools() {
            return tools;
        }

        /**
         * The tools this client may call (tool names, and the status tool's name). Empty (the default): every
         * tool. A call of any other tool is refused with a tool error.
         */
        public void setTools(List<String> tools) {
            this.tools = tools == null ? new ArrayList<>() : new ArrayList<>(tools);
        }

        Client copy() {
            Client copy = new Client();
            copy.token = token;
            copy.tools = new ArrayList<>(tools);
            return copy;
        }
    }

    /** One tool of the server: a process definition and how its instance maps to a tool result. */
    public static class Tool {

        private String processDefinitionKey;
        private String title;
        private String description;
        private Map<String, Input> inputs = new LinkedHashMap<>();
        private List<String> outputVariables = new ArrayList<>();

        public String getProcessDefinitionKey() {
            return processDefinitionKey;
        }

        /** Key of the process definition (latest version) the tool starts. Required. */
        public void setProcessDefinitionKey(String processDefinitionKey) {
            this.processDefinitionKey = processDefinitionKey;
        }

        public String getTitle() {
            return title;
        }

        /** Display title. Default: the tool name. */
        public void setTitle(String title) {
            this.title = title;
        }

        public String getDescription() {
            return description;
        }

        /** What the tool does, for the calling agent. Required. */
        public void setDescription(String description) {
            this.description = description;
        }

        public Map<String, Input> getInputs() {
            return inputs;
        }

        /**
         * The tool's arguments by name; each becomes a process variable of the same name and an entry of the
         * tool's input schema. Undeclared arguments are rejected.
         */
        public void setInputs(Map<String, Input> inputs) {
            this.inputs = inputs == null ? new LinkedHashMap<>() : new LinkedHashMap<>(inputs);
        }

        public List<String> getOutputVariables() {
            return outputVariables;
        }

        /**
         * Process variables returned as {@code outputs} once the instance has completed. Each must be set
         * when the instance ends; otherwise the status is {@code failed}.
         */
        public void setOutputVariables(List<String> outputVariables) {
            this.outputVariables = outputVariables == null ? new ArrayList<>() : new ArrayList<>(outputVariables);
        }

        Tool copy() {
            Tool copy = new Tool();
            copy.processDefinitionKey = processDefinitionKey;
            copy.title = title;
            copy.description = description;
            copy.inputs = new LinkedHashMap<>();
            inputs.forEach((inputName, input) -> copy.inputs.put(inputName, input == null ? null : input.copy()));
            copy.outputVariables = new ArrayList<>(outputVariables);
            return copy;
        }
    }

    private String name;
    private String version = "1.0.0";
    private String instructions;
    private Map<String, Tool> tools = new LinkedHashMap<>();
    private boolean statusTool = true;
    private List<String> bearerTokens = new ArrayList<>();
    private Map<String, Client> clients = new LinkedHashMap<>();
    private List<String> allowedOrigins = new ArrayList<>();
    private List<String> allowedHosts = new ArrayList<>();
    private boolean allowAnonymous;
    private Duration blockingTimeout = DEFAULT_BLOCKING_TIMEOUT;
    private Duration pollInterval = DEFAULT_POLL_INTERVAL;
    private int stringVariableLimit = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    public String getName() {
        return name;
    }

    /** Server name announced to clients. Required. */
    public void setName(String name) {
        this.name = name;
    }

    public String getVersion() {
        return version;
    }

    /** The server's own version announced to clients. Default 1.0.0. */
    public void setVersion(String version) {
        this.version = version;
    }

    public String getInstructions() {
        return instructions;
    }

    /** Free text announced to clients: what this server is for and how to use its tools together. Optional. */
    public void setInstructions(String instructions) {
        this.instructions = instructions;
    }

    public Map<String, Tool> getTools() {
        return tools;
    }

    /** The tools by name (letters, digits, {@code _}, {@code .}, {@code -}). At least one is required. */
    public void setTools(Map<String, Tool> tools) {
        this.tools = tools == null ? new LinkedHashMap<>() : new LinkedHashMap<>(tools);
    }

    public boolean isStatusTool() {
        return statusTool;
    }

    /**
     * Whether to offer the tool {@value io.github.kthoms.operaton.connector.mcp.server.McpProcessServer#STATUS_TOOL},
     * which returns the status (and the outputs once completed) of a process instance the caller started.
     * Default true.
     */
    public void setStatusTool(boolean statusTool) {
        this.statusTool = statusTool;
    }

    public List<String> getBearerTokens() {
        return bearerTokens;
    }

    /**
     * Accepted bearer tokens, every one allowed to call every tool. Each token is a client whose id is derived
     * from the token ({@code client-<first 12 hex digits of its SHA-256>}), so it stays the same when other tokens
     * are added, removed or reordered; a process instance is visible only to the client that started it. Removing
     * a token revokes it; its instances then belong to nobody who can still log in. A token must be unique
     * across this list and {@link #setClients clients}. Use {@code clients} for a readable id or to restrict tools.
     */
    public void setBearerTokens(List<String> bearerTokens) {
        this.bearerTokens = bearerTokens == null ? new ArrayList<>() : new ArrayList<>(bearerTokens);
    }

    public Map<String, Client> getClients() {
        return clients;
    }

    /**
     * Named clients: the name is the client id (recorded in {@value McpProcessServer#VAR_CLIENT}), the token
     * authenticates it, and {@code tools} may restrict what it can call. Renaming a client or changing its
     * token moves its process instances out of its reach.
     */
    public void setClients(Map<String, Client> clients) {
        this.clients = clients == null ? new LinkedHashMap<>() : new LinkedHashMap<>(clients);
    }

    public List<String> getAllowedOrigins() {
        return allowedOrigins;
    }

    /**
     * Origins a request may come from (its {@code Origin} header), the protection against DNS rebinding the MCP
     * specification requires; {@code :*} as port matches any port. A request without an {@code Origin} header
     * (every non-browser client) is accepted. Empty: only an origin that is the server's own host is accepted.
     */
    public void setAllowedOrigins(List<String> allowedOrigins) {
        this.allowedOrigins = allowedOrigins == null ? new ArrayList<>() : new ArrayList<>(allowedOrigins);
    }

    public List<String> getAllowedHosts() {
        return allowedHosts;
    }

    /** {@code Host} header values the server answers to ({@code :*} matches any port). Empty: no check of the host. */
    public void setAllowedHosts(List<String> allowedHosts) {
        this.allowedHosts = allowedHosts == null ? new ArrayList<>() : new ArrayList<>(allowedHosts);
    }

    public boolean isAllowAnonymous() {
        return allowAnonymous;
    }

    /** Serves callers without credentials. Required to be true when no bearer token is configured. Default false. */
    public void setAllowAnonymous(boolean allowAnonymous) {
        this.allowAnonymous = allowAnonymous;
    }

    public Duration getBlockingTimeout() {
        return blockingTimeout;
    }

    /**
     * How long a tool call waits after starting its process for the instance to end; after that the
     * running status is returned. Zero returns at once. The call holds a servlet thread meanwhile, so the
     * maximum is one minute. Default 5 seconds.
     */
    public void setBlockingTimeout(Duration blockingTimeout) {
        this.blockingTimeout = blockingTimeout;
    }

    public Duration getPollInterval() {
        return pollInterval;
    }

    /** Pause between two checks while a tool call waits. Default 100 milliseconds. */
    public void setPollInterval(Duration pollInterval) {
        this.pollInterval = pollInterval;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    /**
     * The longest text of a tool argument that is stored as a string variable of the started process, 1 to 4000;
     * a longer argument is stored as a JSON object value that reads back as the same {@code String} (needs Spin
     * JSON in the engine). Default 2000, the width of the engine's text column ACT_RU_VARIABLE.TEXT_ on Oracle; the
     * other supported databases hold 4000. A value outside 1 to 4000 stops the server from starting.
     */
    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    /**
     * A deep copy of every setting. {@link McpProcessServer} validates and keeps a copy, so a later change of the
     * bound bean (a property refresh, a setter call) can never bypass {@link #validate()}. A {@code null} tool,
     * input or client stays {@code null}, so that {@link #validate()} reports it.
     */
    McpServerConfig copy() {
        McpServerConfig copy = new McpServerConfig();
        copy.name = name;
        copy.version = version;
        copy.instructions = instructions;
        copy.tools = new LinkedHashMap<>();
        tools.forEach((toolName, tool) -> copy.tools.put(toolName, tool == null ? null : tool.copy()));
        copy.statusTool = statusTool;
        copy.bearerTokens = new ArrayList<>(bearerTokens);
        copy.clients = new LinkedHashMap<>();
        clients.forEach((clientName, client) -> copy.clients.put(clientName, client == null ? null : client.copy()));
        copy.allowedOrigins = new ArrayList<>(allowedOrigins);
        copy.allowedHosts = new ArrayList<>(allowedHosts);
        copy.allowAnonymous = allowAnonymous;
        copy.blockingTimeout = blockingTimeout;
        copy.pollInterval = pollInterval;
        copy.stringVariableLimit = stringVariableLimit;
        return copy;
    }

    /** @throws McpException if the configuration is incomplete or inconsistent */
    public void validate() {
        String where = "MCP server: ";
        try {
            LongText.checkLimit(stringVariableLimit);
        } catch (McpException e) {
            throw new McpException(where + "server." + e.getMessage(), e);
        }
        if (isBlank(name)) {
            throw new McpException(where + "name is required");
        }
        if (isBlank(version)) {
            throw new McpException(where + "version must not be blank");
        }
        if (tools.isEmpty()) {
            throw new McpException(where + "configure at least one tool");
        }
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (String token : bearerTokens) {
            if (isBlank(token)) {
                throw new McpException(where + "a bearer token is blank");
            }
            if (!token.equals(token.trim())) {
                throw new McpException(where + "a bearer token has leading or trailing whitespace; the presented "
                        + "token is trimmed, so it would never match");
            }
            if (!seen.add(token)) {
                throw new McpException(where + "a bearer token is listed twice");
            }
        }
        java.util.Set<String> toolNames = new java.util.HashSet<>(tools.keySet());
        if (statusTool) {
            toolNames.add(McpProcessServer.STATUS_TOOL);
        }
        clients.forEach((clientName, client) -> {
            String clientWhere = where + "client '" + clientName + "': ";
            if (!CLIENT_NAME.matcher(clientName).matches()) {
                throw new McpException(
                        clientWhere + "the name must consist of 1 to 64 letters, digits, '_', '.' or '-'");
            }
            if (clientName.equals(McpProcessServer.ANONYMOUS) || clientName.startsWith("client-")) {
                throw new McpException(
                        clientWhere + "the name is reserved for generated client ids " + "('anonymous', 'client-...')");
            }
            if (client == null || isBlank(client.token)) {
                throw new McpException(clientWhere + "token is required");
            }
            if (!client.token.equals(client.token.trim())) {
                throw new McpException(clientWhere + "the token has leading or trailing whitespace; the presented "
                        + "token is trimmed, so it would never match");
            }
            if (!seen.add(client.token)) {
                throw new McpException(clientWhere + "the token is also used by another client");
            }
            for (String allowedTool : client.tools) {
                if (!toolNames.contains(allowedTool)) {
                    throw new McpException(clientWhere + "tools names '" + allowedTool + "', which is not a tool "
                            + "of this server " + new java.util.TreeSet<>(toolNames));
                }
            }
        });
        boolean authenticated = !bearerTokens.isEmpty() || !clients.isEmpty();
        if (!authenticated && !allowAnonymous) {
            throw new McpException(where + "configure bearer-tokens or clients, or set allow-anonymous=true to serve "
                    + "callers without credentials");
        }
        if (authenticated && allowAnonymous) {
            throw new McpException(where + "allow-anonymous=true contradicts the configured bearer-tokens/clients");
        }
        if (allowAnonymous && allowedOrigins.isEmpty() && allowedHosts.isEmpty()) {
            throw new McpException(where + "an anonymous server needs allowed-origins or allowed-hosts: with no "
                    + "token, only the Origin and Host checks protect it from DNS rebinding");
        }
        for (String entry : allowedOrigins) {
            if (isBlank(entry)) {
                throw new McpException(where + "an allowed origin is blank");
            }
        }
        for (String entry : allowedHosts) {
            if (isBlank(entry)) {
                throw new McpException(where + "an allowed host is blank");
            }
        }
        if (blockingTimeout == null || blockingTimeout.isNegative()) {
            throw new McpException(where + "blocking-timeout must not be negative");
        }
        if (blockingTimeout.compareTo(MAX_BLOCKING_TIMEOUT) > 0) {
            throw new McpException(where + "blocking-timeout must not exceed " + MAX_BLOCKING_TIMEOUT
                    + ": a waiting call holds a servlet thread");
        }
        if (pollInterval == null || pollInterval.isNegative() || pollInterval.isZero()) {
            throw new McpException(where + "poll-interval must be positive");
        }
        tools.forEach((toolName, tool) -> {
            String toolWhere = where + "tool '" + toolName + "': ";
            if (!TOOL_NAME.matcher(toolName).matches()) {
                throw new McpException(
                        toolWhere + "the name must consist of 1 to 128 letters, digits, '_', '.' or '-'");
            }
            if (statusTool && toolName.equals(McpProcessServer.STATUS_TOOL)) {
                throw new McpException(toolWhere + "the name is taken by the built-in status tool; rename the tool "
                        + "or set status-tool=false");
            }
            if (tool == null) {
                throw new McpException(toolWhere + "has no settings");
            }
            if (isBlank(tool.processDefinitionKey)) {
                throw new McpException(toolWhere + "process-definition-key is required");
            }
            if (isBlank(tool.description)) {
                throw new McpException(toolWhere + "description is required");
            }
            tool.inputs.forEach((inputName, input) -> {
                String inputWhere = toolWhere + "input '" + inputName + "': ";
                if (isBlank(inputName)) {
                    throw new McpException(toolWhere + "an input name is blank");
                }
                if (inputName.equals(McpProcessServer.VAR_CLIENT) || inputName.equals(McpProcessServer.VAR_TOOL)) {
                    throw new McpException(inputWhere + "the name is reserved for the server's own process variable");
                }
                if (input == null) {
                    throw new McpException(inputWhere + "has no settings");
                }
                if (input.type == null || !INPUT_TYPES.contains(input.type)) {
                    throw new McpException(inputWhere + "type must be one of " + new java.util.TreeSet<>(INPUT_TYPES)
                            + ", not '" + input.type + "'");
                }
                if (isBlank(input.description)) {
                    throw new McpException(inputWhere + "description is required");
                }
            });
            for (String variable : tool.outputVariables) {
                if (isBlank(variable)) {
                    throw new McpException(toolWhere + "an output variable name is blank");
                }
            }
        });
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
