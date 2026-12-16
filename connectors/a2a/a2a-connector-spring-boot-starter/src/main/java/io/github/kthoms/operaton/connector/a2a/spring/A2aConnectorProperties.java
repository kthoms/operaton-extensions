/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a.spring;

import io.github.kthoms.operaton.connector.a2a.A2aConnection;
import io.github.kthoms.operaton.connector.a2a.A2aPlugin;
import io.github.kthoms.operaton.connector.a2a.server.A2aServerConfig;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.a2a.*}: the agent connections (outbound) and the agent endpoint (inbound). */
@ConfigurationProperties(prefix = A2aConnectorProperties.PREFIX)
public class A2aConnectorProperties {

    public static final String PREFIX = "operaton.extensions.connector.a2a";

    /** Whether to register the A2aPlugin (the outbound connector). */
    private boolean enabled = true;

    /** How long a send waits for the task to settle when the task sets no waitTimeout. */
    private Duration defaultWaitTimeout = A2aPlugin.DEFAULT_WAIT_TIMEOUT;

    /** Pause between two GetTask calls when the task sets no pollInterval. */
    private Duration defaultPollInterval = A2aPlugin.DEFAULT_POLL_INTERVAL;

    /** How long an Agent Card is reused (zero: read it on every call). */
    private Duration cardCacheTtl = A2aPlugin.DEFAULT_CARD_CACHE_TTL;

    /** Largest text one output (text, artifacts, task) may have. */
    private int maxResultChars = A2aPlugin.DEFAULT_MAX_RESULT_CHARS;

    /**
     * The longest text the delegate and the error variables store as a string variable, 1 to 4000; a longer text
     * becomes a JSON object value (needs Spin JSON). 2000 is the width of the text column on Oracle, 4000 on the other
     * databases.
     */
    private int stringVariableLimit = A2aPlugin.DEFAULT_STRING_VARIABLE_LIMIT;

    /** URL prefixes the url input may call (empty: only named connections); also bounds trust-agent-card-endpoint. */
    private List<String> allowedUrls = new ArrayList<>();

    /** The named agent connections: connections.<name>.url, bearer-token, api-key, api-key-header, headers, ... */
    private Map<String, A2aConnection> connections = new LinkedHashMap<>();

    /** The agent this application exposes. */
    private Server server = new Server();

    /** The inbound side: {@link A2aServerConfig} plus the endpoint settings. */
    public static class Server extends A2aServerConfig {

        /** Default of {@link #setPath}. */
        public static final String DEFAULT_PATH = "/a2a";

        /** Default of {@link #setMaxRequestBytes}. */
        public static final int DEFAULT_MAX_REQUEST_BYTES = 1024 * 1024;

        /** Whether to expose the agent (Agent Card and JSON-RPC endpoint). */
        private boolean enabled;

        /** Path of the JSON-RPC endpoint; the Agent Card is served at /.well-known/agent-card.json. */
        private String path = DEFAULT_PATH;

        /** Largest accepted request body. */
        private int maxRequestBytes = DEFAULT_MAX_REQUEST_BYTES;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getPath() {
            return path;
        }

        public void setPath(String path) {
            this.path = path;
        }

        public int getMaxRequestBytes() {
            return maxRequestBytes;
        }

        public void setMaxRequestBytes(int maxRequestBytes) {
            this.maxRequestBytes = maxRequestBytes;
        }
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    public Duration getDefaultWaitTimeout() {
        return defaultWaitTimeout;
    }

    public void setDefaultWaitTimeout(Duration defaultWaitTimeout) {
        this.defaultWaitTimeout = defaultWaitTimeout;
    }

    public Duration getDefaultPollInterval() {
        return defaultPollInterval;
    }

    public void setDefaultPollInterval(Duration defaultPollInterval) {
        this.defaultPollInterval = defaultPollInterval;
    }

    public Duration getCardCacheTtl() {
        return cardCacheTtl;
    }

    public void setCardCacheTtl(Duration cardCacheTtl) {
        this.cardCacheTtl = cardCacheTtl;
    }

    public int getMaxResultChars() {
        return maxResultChars;
    }

    public void setMaxResultChars(int maxResultChars) {
        this.maxResultChars = maxResultChars;
    }

    public List<String> getAllowedUrls() {
        return allowedUrls;
    }

    public void setAllowedUrls(List<String> allowedUrls) {
        this.allowedUrls = allowedUrls;
    }

    public Map<String, A2aConnection> getConnections() {
        return connections;
    }

    public void setConnections(Map<String, A2aConnection> connections) {
        this.connections = connections;
    }

    public Server getServer() {
        return server;
    }

    public void setServer(Server server) {
        this.server = server;
    }
}
