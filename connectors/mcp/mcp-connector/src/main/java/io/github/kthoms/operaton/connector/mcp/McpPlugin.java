/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.mcp;

import io.github.kthoms.operaton.connector.mcp.internal.LongText;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;

/**
 * Process engine plugin that holds the named server connections of the MCP connector. The connector
 * ({@code mcp}) and the delegate find it through the engine they run in, so several engines in one JVM can
 * use different connections. The connector additionally needs the Connect plugin
 * ({@code operaton-engine-plugin-connect}).
 *
 * <p>Configure it with its setters ({@code operaton.cfg.xml}, {@code bpm-platform.xml}) or through the
 * Spring Boot starter. The configuration is validated when the engine starts; an invalid value stops the
 * engine from starting.
 */
public class McpPlugin extends AbstractProcessEnginePlugin {

    /** Default of {@link #setDefaultRequestTimeout}. */
    public static final Duration DEFAULT_REQUEST_TIMEOUT = Duration.ofSeconds(30);

    /** Default of {@link #setStringVariableLimit}: 2000, the width of the text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    /** Default of {@link #setMaxResultChars}. */
    public static final int DEFAULT_MAX_RESULT_CHARS = 1_000_000;

    private Map<String, McpConnection> connections = new LinkedHashMap<>();
    private List<String> allowedUrls = new ArrayList<>();
    private Duration defaultRequestTimeout = DEFAULT_REQUEST_TIMEOUT;
    private int maxResultChars = DEFAULT_MAX_RESULT_CHARS;
    private int stringVariableLimit = DEFAULT_STRING_VARIABLE_LIMIT;

    private volatile McpService service;

    @Override
    public void preInit(ProcessEngineConfigurationImpl configuration) {
        service = new McpService(connections, allowedUrls, defaultRequestTimeout, maxResultChars, stringVariableLimit);
    }

    /**
     * The service built when the engine started.
     *
     * @throws McpException if the engine has not been initialized with this plugin yet
     */
    public McpService getService() {
        McpService current = service;
        if (current == null) {
            throw new McpException("The MCP plugin has not been initialized by a process engine yet");
        }
        return current;
    }

    /**
     * Finds the plugin among an engine's plugins (also inside a {@link CompositeProcessEnginePlugin}, as
     * Spring Boot registers them) and returns its service.
     *
     * @throws McpException if the engine has no {@link McpPlugin}
     */
    public static McpService serviceOf(ProcessEngineConfigurationImpl configuration) {
        if (configuration == null) {
            throw new McpException("No process engine configuration is active; the MCP connector runs only "
                    + "inside a process engine with the McpPlugin");
        }
        McpPlugin plugin = find(configuration.getProcessEnginePlugins());
        if (plugin == null) {
            throw new McpException("The process engine '" + configuration.getProcessEngineName()
                    + "' has no McpPlugin; register io.github.kthoms.operaton.connector.mcp.McpPlugin "
                    + "(or add the Spring Boot starter)");
        }
        return plugin.getService();
    }

    private static McpPlugin find(List<ProcessEnginePlugin> plugins) {
        if (plugins == null) {
            return null;
        }
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof McpPlugin mcpPlugin) {
                return mcpPlugin;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                McpPlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    public Map<String, McpConnection> getConnections() {
        return connections;
    }

    /** The named connections a task selects with its {@code connection} input. */
    public void setConnections(Map<String, McpConnection> connections) {
        this.connections = connections == null ? new LinkedHashMap<>() : new LinkedHashMap<>(connections);
    }

    /** Adds or replaces one named connection. */
    public McpPlugin addConnection(String name, McpConnection connection) {
        connections.put(name, connection);
        return this;
    }

    public List<String> getAllowedUrls() {
        return allowedUrls;
    }

    /**
     * URL prefixes (an origin such as {@code https://tools.example.com}, optionally with a path) that the
     * {@code url} input of a task may call. Default empty: a task may then call only the named connections,
     * so a process variable cannot send the engine to an arbitrary host.
     */
    public void setAllowedUrls(List<String> allowedUrls) {
        this.allowedUrls = allowedUrls == null ? new ArrayList<>() : new ArrayList<>(allowedUrls);
    }

    public Duration getDefaultRequestTimeout() {
        return defaultRequestTimeout;
    }

    /** Request timeout of a call that names a {@code url} instead of a connection. Default 30 seconds. */
    public void setDefaultRequestTimeout(Duration defaultRequestTimeout) {
        this.defaultRequestTimeout = defaultRequestTimeout;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    /**
     * The longest text the delegate and the tool error variables store as a string variable, 1 to 4000; longer
     * text is stored as a JSON object value (needs Spin JSON). Default 2000, the width of the engine's text
     * column ACT_RU_VARIABLE.TEXT_ on Oracle; the other supported databases hold 4000. A value outside 1 to 4000
     * stops the engine at startup.
     */
    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    public int getMaxResultChars() {
        return maxResultChars;
    }

    /** Largest text one output may have; a longer one fails the call. Default 1,000,000. */
    public void setMaxResultChars(int maxResultChars) {
        this.maxResultChars = maxResultChars;
    }
}
