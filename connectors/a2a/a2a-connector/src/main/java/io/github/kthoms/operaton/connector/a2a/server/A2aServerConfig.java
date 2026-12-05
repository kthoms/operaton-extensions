/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a.server;

import io.github.kthoms.operaton.connector.a2a.A2aConnection;
import io.github.kthoms.operaton.connector.a2a.A2aException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Configuration of the inbound side: the agent a Spring Boot (or any servlet) application exposes. Each
 * {@link Skill} makes one process definition callable as an A2A skill.
 */
public class A2aServerConfig {

    /** Default of {@link #setBlockingTimeout}. */
    public static final Duration DEFAULT_BLOCKING_TIMEOUT = Duration.ofSeconds(30);

    /** Default of {@link #setPollInterval}. */
    public static final Duration DEFAULT_POLL_INTERVAL = Duration.ofMillis(100);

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
    private boolean allowAnonymous;
    private Duration blockingTimeout = DEFAULT_BLOCKING_TIMEOUT;
    private Duration pollInterval = DEFAULT_POLL_INTERVAL;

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
     * Accepted bearer tokens. The Agent Card then advertises bearer authentication. Each token is a client:
     * a task is visible only to the token that started it, and the client is the token's position in this
     * list, so append new tokens at the end and do not reorder.
     */
    public void setBearerTokens(List<String> bearerTokens) {
        this.bearerTokens = bearerTokens == null ? new ArrayList<>() : new ArrayList<>(bearerTokens);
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

    /** @throws A2aException if the configuration is incomplete or inconsistent */
    public void validate() {
        String where = "A2A server: ";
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
        for (String token : bearerTokens) {
            if (isBlank(token)) {
                throw new A2aException(where + "a bearer token is blank");
            }
        }
        if (bearerTokens.isEmpty() && !allowAnonymous) {
            throw new A2aException(where + "configure bearer-tokens, or set allow-anonymous=true to serve "
                    + "callers without credentials");
        }
        if (!bearerTokens.isEmpty() && allowAnonymous) {
            throw new A2aException(where + "allow-anonymous=true contradicts the configured bearer-tokens");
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
