/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.mcp.spring;

import io.github.kthoms.operaton.connector.mcp.McpConnection;
import io.github.kthoms.operaton.connector.mcp.McpPlugin;
import io.github.kthoms.operaton.connector.mcp.server.McpServerConfig;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.mcp.*}: the server connections (outbound) and the MCP endpoint (inbound). */
@ConfigurationProperties(prefix = McpConnectorProperties.PREFIX)
public class McpConnectorProperties {

    public static final String PREFIX = "operaton.extensions.connector.mcp";

    /** Whether to register the McpPlugin (the outbound connector). */
    private boolean enabled = true;

    /** Request timeout of a call that names a url instead of a connection. */
    private Duration defaultRequestTimeout = McpPlugin.DEFAULT_REQUEST_TIMEOUT;

    /**
     * The longest text the delegate and the tool error variables store as a string variable, 1 to 4000; longer text
     * becomes a JSON object value (needs Spin JSON). 2000 is the width of the text column on Oracle, 4000 on the
     * other databases. The inbound server has its own setting, {@code server.string-variable-limit}.
     */
    private int stringVariableLimit = McpPlugin.DEFAULT_STRING_VARIABLE_LIMIT;

    /** Largest text one output may have. */
    private int maxResultChars = McpPlugin.DEFAULT_MAX_RESULT_CHARS;

    /** URL prefixes the url input may call (empty: only named connections). */
    private List<String> allowedUrls = new ArrayList<>();

    /** The named server connections: connections.<name>.url, transport, bearer-token, api-key, api-key-header, headers, ... */
    private Map<String, McpConnection> connections = new LinkedHashMap<>();

    /** The MCP server this application exposes. */
    private Server server = new Server();

    /** The inbound side: {@link McpServerConfig} plus the endpoint settings. */
    public static class Server extends McpServerConfig {

        /** Default of {@link #setPath}. */
        public static final String DEFAULT_PATH = "/mcp";

        /** Default of {@link #setMaxRequestBytes}. */
        public static final int DEFAULT_MAX_REQUEST_BYTES = 1024 * 1024;

        /** Whether to expose the MCP server. */
        private boolean enabled;

        /** Path of the Streamable HTTP endpoint. */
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

    public Duration getDefaultRequestTimeout() {
        return defaultRequestTimeout;
    }

    public void setDefaultRequestTimeout(Duration defaultRequestTimeout) {
        this.defaultRequestTimeout = defaultRequestTimeout;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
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

    public Map<String, McpConnection> getConnections() {
        return connections;
    }

    public void setConnections(Map<String, McpConnection> connections) {
        this.connections = connections;
    }

    public Server getServer() {
        return server;
    }

    public void setServer(Server server) {
        this.server = server;
    }
}
