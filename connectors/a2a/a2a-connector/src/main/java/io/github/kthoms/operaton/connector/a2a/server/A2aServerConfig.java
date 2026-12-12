/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a.server;

import io.github.kthoms.operaton.connector.a2a.A2aConnection;
import io.github.kthoms.operaton.connector.a2a.A2aException;
import io.github.kthoms.operaton.connector.a2a.internal.LongText;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Configuration of the inbound side: the agent a Spring Boot (or any servlet) application exposes. Each
 * {@link Skill} makes one process definition callable as an A2A skill.
 */
public class A2aServerConfig {

    /** Default of {@link #setBlockingTimeout}. */
    public static final Duration DEFAULT_BLOCKING_TIMEOUT = Duration.ofSeconds(30);

    /** Default of {@link #setPollInterval}. */
    public static final Duration DEFAULT_POLL_INTERVAL = Duration.ofMillis(100);

    /** Characters of a client name: letters, digits, {@code _}, {@code .}, {@code -}. */
    static final Pattern CLIENT_NAME = Pattern.compile("[A-Za-z0-9_.-]{1,64}");

    /** A named client: the bearer token that authenticates it. */
    public static class Client {

        private String token;

        public String getToken() {
            return token;
        }

        /** The bearer token of this client. Required, unique across all tokens. Never logged. */
        public void setToken(String token) {
            this.token = token;
        }

        Client copy() {
            Client copy = new Client();
            copy.token = token;
            return copy;
        }
    }

    /** One skill of the agent: a process definition and how its instance maps to an A2A task. */
    public static class Skill {

        private String processDefinitionKey;
        private String name;
        private String description;
        private List<String> tags = new ArrayList<>();
        private List<String> examples = new ArrayList<>();
        private List<String> outputVariables = new ArrayList<>();
        private String inputMessageName;

        public String getProcessDefinitionKey() {
            return processDefinitionKey;
        }

        /** Key of the process definition (latest version) the skill starts. Required. */
        public void setProcessDefinitionKey(String processDefinitionKey) {
            this.processDefinitionKey = processDefinitionKey;
        }

        public String getName() {
            return name;
        }

        /** Display name in the Agent Card. Default: the skill id. */
        public void setName(String name) {
            this.name = name;
        }

        public String getDescription() {
            return description;
        }

        /** What the skill does, for the calling agent. Required. */
        public void setDescription(String description) {
            this.description = description;
        }

        public List<String> getTags() {
            return tags;
        }

        public void setTags(List<String> tags) {
            this.tags = tags == null ? new ArrayList<>() : new ArrayList<>(tags);
        }

        public List<String> getExamples() {
            return examples;
        }

        /** Example requests, for the calling agent. */
        public void setExamples(List<String> examples) {
            this.examples = examples == null ? new ArrayList<>() : new ArrayList<>(examples);
        }

        public List<String> getOutputVariables() {
            return outputVariables;
        }

        /**
         * Process variables returned as artifacts when the instance completes (a string becomes a text
         * part, anything else a data part). Each must be set when the instance ends; otherwise the task is
         * reported as failed.
         */
        public void setOutputVariables(List<String> outputVariables) {
            this.outputVariables = outputVariables == null ? new ArrayList<>() : new ArrayList<>(outputVariables);
        }

        public String getInputMessageName() {
            return inputMessageName;
        }

        /**
         * Name of a BPMN message the process waits for. While an instance waits for it, its task is
         * {@code input-required} (the question is the variable {@code a2aPrompt}); a follow-up message
         * with the task id is correlated to it. Without it the skill takes no follow-up messages.
         */
        public void setInputMessageName(String inputMessageName) {
            this.inputMessageName = inputMessageName;
        }

        Skill copy() {
            Skill copy = new Skill();
            copy.processDefinitionKey = processDefinitionKey;
            copy.name = name;
            copy.description = description;
            copy.tags = new ArrayList<>(tags);
            copy.examples = new ArrayList<>(examples);
            copy.outputVariables = new ArrayList<>(outputVariables);
            copy.inputMessageName = inputMessageName;
            return copy;
        }
    }

    private String name;
    private String description;
    private String version = "1.0.0";
    private String publicUrl;
    private String providerOrganization;
    private String providerUrl;
    private String documentationUrl;
    private Map<String, Skill> skills = new LinkedHashMap<>();
    private List<String> bearerTokens = new ArrayList<>();
    private Map<String, Client> clients = new LinkedHashMap<>();
    private boolean allowAnonymous;
    private Duration blockingTimeout = DEFAULT_BLOCKING_TIMEOUT;
    private Duration pollInterval = DEFAULT_POLL_INTERVAL;
    private int stringVariableLimit = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    public String getName() {
        return name;
    }

    /** Agent name in the Agent Card. Required. */
    public void setName(String name) {
        this.name = name;
    }

    public String getDescription() {
        return description;
    }

    /** Agent description in the Agent Card. Required. */
    public void setDescription(String description) {
        this.description = description;
    }

    public String getVersion() {
        return version;
    }

    /** The agent's own version in the Agent Card. Default 1.0.0. */
    public void setVersion(String version) {
        this.version = version;
    }

    public String getPublicUrl() {
        return publicUrl;
    }

    /** The absolute URL of the JSON-RPC endpoint as clients reach it; derived from the request when unset. */
    public void setPublicUrl(String publicUrl) {
        this.publicUrl = publicUrl;
    }

    public String getProviderOrganization() {
        return providerOrganization;
    }

    public void setProviderOrganization(String providerOrganization) {
        this.providerOrganization = providerOrganization;
    }

    public String getProviderUrl() {
        return providerUrl;
    }

    public void setProviderUrl(String providerUrl) {
        this.providerUrl = providerUrl;
    }

    public String getDocumentationUrl() {
        return documentationUrl;
    }

    public void setDocumentationUrl(String documentationUrl) {
        this.documentationUrl = documentationUrl;
    }

    public Map<String, Skill> getSkills() {
        return skills;
    }

    /** The skills by id. At least one is required. */
    public void setSkills(Map<String, Skill> skills) {
        this.skills = skills == null ? new LinkedHashMap<>() : new LinkedHashMap<>(skills);
    }

    public List<String> getBearerTokens() {
        return bearerTokens;
    }

    /**
     * Accepted bearer tokens. The Agent Card then advertises bearer authentication. Each token is a client
     * whose id is derived from the token ({@code client-<first 12 hex digits of its SHA-256>}), so it stays the
     * same when other tokens are added, removed or reordered; a task is visible only to the client that started
     * it. Removing a token revokes it; its tasks then belong to nobody who can still log in. A token must be
     * unique across this list and {@link #setClients clients}. Use {@code clients} for a readable id.
     */
    public void setBearerTokens(List<String> bearerTokens) {
        this.bearerTokens = bearerTokens == null ? new ArrayList<>() : new ArrayList<>(bearerTokens);
    }

    public Map<String, Client> getClients() {
        return clients;
    }

    /**
     * Named clients: the name is the client id (recorded in {@value A2aServer#VAR_CLIENT}) and the token
     * authenticates it. Renaming a client or changing its token moves its tasks out of its reach.
     */
    public void setClients(Map<String, Client> clients) {
        this.clients = clients == null ? new LinkedHashMap<>() : new LinkedHashMap<>(clients);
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
     * How long a SendMessage without {@code returnImmediately} waits for the task to end or to need
     * input; after that the current (working) task is returned. Default 30 seconds.
     */
    public void setBlockingTimeout(Duration blockingTimeout) {
        this.blockingTimeout = blockingTimeout;
    }

    public Duration getPollInterval() {
        return pollInterval;
    }

    public void setPollInterval(Duration pollInterval) {
        this.pollInterval = pollInterval;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    /**
     * The longest text of a message that is stored as a string variable of the started process, 1 to 4000; a longer
     * text is stored as a JSON object value that reads back as the same {@code String} (needs Spin JSON in the
     * engine). Default 2000, the width of the engine's text column ACT_RU_VARIABLE.TEXT_ on Oracle; the other
     * supported databases hold 4000. A value outside 1 to 4000 stops the server from starting.
     */
    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    /**
     * A deep copy of every setting. {@link A2aServer} validates and keeps a copy, so a later change of the bound bean
     * (a property refresh, a setter call) can never bypass {@link #validate()}. A {@code null} skill or client stays
     * {@code null}, so that {@link #validate()} reports it.
     */
    A2aServerConfig copy() {
        A2aServerConfig copy = new A2aServerConfig();
        copy.name = name;
        copy.description = description;
        copy.version = version;
        copy.publicUrl = publicUrl;
        copy.providerOrganization = providerOrganization;
        copy.providerUrl = providerUrl;
        copy.documentationUrl = documentationUrl;
        copy.skills = new LinkedHashMap<>();
        skills.forEach((id, skill) -> copy.skills.put(id, skill == null ? null : skill.copy()));
        copy.bearerTokens = new ArrayList<>(bearerTokens);
        copy.clients = new LinkedHashMap<>();
        clients.forEach((id, client) -> copy.clients.put(id, client == null ? null : client.copy()));
        copy.allowAnonymous = allowAnonymous;
        copy.blockingTimeout = blockingTimeout;
        copy.pollInterval = pollInterval;
        copy.stringVariableLimit = stringVariableLimit;
        return copy;
    }

    private static void requireNoSurroundingWhitespace(String token, String what) {
        if (!token.equals(token.strip())) {
            throw new A2aException(what + " has leading or trailing whitespace; the presented token is trimmed, "
                    + "so it could never match");
        }
    }

    /** @throws A2aException if the configuration is incomplete or inconsistent */
    public void validate() {
        String where = "A2A server: ";
        try {
            LongText.checkLimit(stringVariableLimit);
        } catch (A2aException e) {
            throw new A2aException(where + "server." + e.getMessage(), e);
        }
        if (isBlank(name)) {
            throw new A2aException(where + "name is required");
        }
        if (isBlank(description)) {
            throw new A2aException(where + "description is required");
        }
        if (isBlank(version)) {
            throw new A2aException(where + "version must not be blank");
        }
        if (skills.isEmpty()) {
            throw new A2aException(where + "configure at least one skill");
        }
        if (!isBlank(publicUrl)) {
            A2aConnection.parseHttpUrl(publicUrl, where + "public-url");
        }
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (String token : bearerTokens) {
            if (isBlank(token)) {
                throw new A2aException(where + "a bearer token is blank");
            }
            requireNoSurroundingWhitespace(token, where + "a bearer token");
            if (!seen.add(token)) {
                throw new A2aException(where + "a bearer token is listed twice");
            }
        }
        for (Map.Entry<String, Client> entry : clients.entrySet()) {
            String clientWhere = where + "client '" + entry.getKey() + "': ";
            if (!CLIENT_NAME.matcher(entry.getKey()).matches()) {
                throw new A2aException(
                        clientWhere + "the name must consist of 1 to 64 letters, digits, '_', '.' or '-'");
            }
            if (entry.getKey().equals("anonymous") || entry.getKey().startsWith("client-")) {
                throw new A2aException(
                        clientWhere + "the name is reserved for generated client ids ('anonymous', 'client-...')");
            }
            if (entry.getValue() == null || isBlank(entry.getValue().token)) {
                throw new A2aException(clientWhere + "token is required");
            }
            requireNoSurroundingWhitespace(entry.getValue().token, clientWhere + "the token");
            if (!seen.add(entry.getValue().token)) {
                throw new A2aException(clientWhere + "the token is also used by another client");
            }
        }
        boolean authenticated = !bearerTokens.isEmpty() || !clients.isEmpty();
        if (!authenticated && !allowAnonymous) {
            throw new A2aException(where + "configure bearer-tokens or clients, or set allow-anonymous=true to serve "
                    + "callers without credentials");
        }
        if (authenticated && allowAnonymous) {
            throw new A2aException(where + "allow-anonymous=true contradicts the configured bearer-tokens/clients");
        }
        if (blockingTimeout == null || blockingTimeout.isNegative()) {
            throw new A2aException(where + "blocking-timeout must not be negative");
        }
        if (pollInterval == null || pollInterval.isNegative() || pollInterval.isZero()) {
            throw new A2aException(where + "poll-interval must be positive");
        }
        skills.forEach((id, skill) -> {
            String skillWhere = where + "skill '" + id + "': ";
            if (skill == null) {
                throw new A2aException(skillWhere + "has no settings");
            }
            if (isBlank(skill.processDefinitionKey)) {
                throw new A2aException(skillWhere + "process-definition-key is required");
            }
            if (isBlank(skill.description)) {
                throw new A2aException(skillWhere + "description is required");
            }
            for (String variable : skill.outputVariables) {
                if (isBlank(variable)) {
                    throw new A2aException(skillWhere + "an output variable name is blank");
                }
            }
        });
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
