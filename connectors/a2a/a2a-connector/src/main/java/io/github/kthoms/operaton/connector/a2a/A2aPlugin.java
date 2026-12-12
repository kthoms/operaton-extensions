/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a;

import io.github.kthoms.operaton.connector.a2a.internal.LongText;
import java.time.Clock;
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
 * Process engine plugin that holds the named agent connections of the A2A connector. The connector
 * ({@code a2a}) and the delegates find it through the engine they run in, so several engines in one JVM
 * can use different connections. The connector additionally needs the Connect plugin
 * ({@code operaton-engine-plugin-connect}).
 *
 * <p>Configure it with its setters ({@code operaton.cfg.xml}, {@code bpm-platform.xml}) or through the
 * Spring Boot starter. The configuration is validated when the engine starts; an invalid value stops the
 * engine from starting.
 */
public class A2aPlugin extends AbstractProcessEnginePlugin {

    /** Default of {@link #setDefaultWaitTimeout}. */
    public static final Duration DEFAULT_WAIT_TIMEOUT = Duration.ofMinutes(2);

    /** Default of {@link #setDefaultPollInterval}. */
    public static final Duration DEFAULT_POLL_INTERVAL = Duration.ofSeconds(1);

    /** Default of {@link #setCardCacheTtl}. */
    public static final Duration DEFAULT_CARD_CACHE_TTL = Duration.ofMinutes(5);

    /** Default of {@link #setMaxResultChars}. */
    public static final int DEFAULT_MAX_RESULT_CHARS = 1_000_000;

    /** Default of {@link #setStringVariableLimit}: 2000 characters, the width of the text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    private Map<String, A2aConnection> connections = new LinkedHashMap<>();
    private List<String> allowedUrls = new ArrayList<>();
    private Duration defaultWaitTimeout = DEFAULT_WAIT_TIMEOUT;
    private Duration defaultPollInterval = DEFAULT_POLL_INTERVAL;
    private Duration cardCacheTtl = DEFAULT_CARD_CACHE_TTL;
    private int maxResultChars = DEFAULT_MAX_RESULT_CHARS;
    private int stringVariableLimit = DEFAULT_STRING_VARIABLE_LIMIT;

    private volatile A2aService service;

    @Override
    public void preInit(ProcessEngineConfigurationImpl configuration) {
        service = new A2aService(
                connections,
                allowedUrls,
                defaultWaitTimeout,
                defaultPollInterval,
                cardCacheTtl,
                maxResultChars,
                Clock.systemUTC(),
                stringVariableLimit);
    }

    /**
     * The service built when the engine started.
     *
     * @throws A2aException if the engine has not been initialized with this plugin yet
     */
    public A2aService getService() {
        A2aService current = service;
        if (current == null) {
            throw new A2aException("The A2A plugin has not been initialized by a process engine yet");
        }
        return current;
    }

    /**
     * Finds the plugin among an engine's plugins (also inside a {@link CompositeProcessEnginePlugin}, as
     * Spring Boot registers them) and returns its service.
     *
     * @throws A2aException if the engine has no {@link A2aPlugin}
     */
    public static A2aService serviceOf(ProcessEngineConfigurationImpl configuration) {
        if (configuration == null) {
            throw new A2aException("No process engine configuration is active; the A2A connector runs only "
                    + "inside a process engine with the A2aPlugin");
        }
        A2aPlugin plugin = find(configuration.getProcessEnginePlugins());
        if (plugin == null) {
            throw new A2aException("The process engine '" + configuration.getProcessEngineName()
                    + "' has no A2aPlugin; register io.github.kthoms.operaton.connector.a2a.A2aPlugin "
                    + "(or add the Spring Boot starter)");
        }
        return plugin.getService();
    }

    private static A2aPlugin find(List<ProcessEnginePlugin> plugins) {
        if (plugins == null) {
            return null;
        }
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof A2aPlugin a2aPlugin) {
                return a2aPlugin;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                A2aPlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    public Map<String, A2aConnection> getConnections() {
        return connections;
    }

    /** The named connections a task selects with its {@code connection} input. */
    public void setConnections(Map<String, A2aConnection> connections) {
        this.connections = connections == null ? new LinkedHashMap<>() : new LinkedHashMap<>(connections);
    }

    /** Adds or replaces one named connection. */
    public A2aPlugin addConnection(String name, A2aConnection connection) {
        connections.put(name, connection);
        return this;
    }

    public List<String> getAllowedUrls() {
        return allowedUrls;
    }

    /**
     * URL prefixes (an origin such as {@code https://agents.example.com}, optionally with a path) that the
     * {@code url} input of a task may call. Default empty: a task may then call only the named connections,
     * so a process variable cannot send the engine to an arbitrary host. Also the only way to let a
     * connection with {@code trust-agent-card-endpoint} reach an endpoint on another origin.
     */
    public void setAllowedUrls(List<String> allowedUrls) {
        this.allowedUrls = allowedUrls == null ? new ArrayList<>() : new ArrayList<>(allowedUrls);
    }

    public Duration getDefaultWaitTimeout() {
        return defaultWaitTimeout;
    }

    /** How long a send waits for the task to settle when the task sets no {@code waitTimeout}. Default 2 minutes. */
    public void setDefaultWaitTimeout(Duration defaultWaitTimeout) {
        this.defaultWaitTimeout = defaultWaitTimeout;
    }

    public Duration getDefaultPollInterval() {
        return defaultPollInterval;
    }

    /** Pause between two {@code GetTask} calls when the task sets no {@code pollInterval}. Default 1 second. */
    public void setDefaultPollInterval(Duration defaultPollInterval) {
        this.defaultPollInterval = defaultPollInterval;
    }

    public Duration getCardCacheTtl() {
        return cardCacheTtl;
    }

    /** How long an Agent Card is reused; zero reads it on every call. Default 5 minutes. */
    public void setCardCacheTtl(Duration cardCacheTtl) {
        this.cardCacheTtl = cardCacheTtl;
    }

    public int getMaxResultChars() {
        return maxResultChars;
    }

    /** Largest text one output (text, artifacts, task) may have; a longer one fails the call. Default 1,000,000. */
    public void setMaxResultChars(int maxResultChars) {
        this.maxResultChars = maxResultChars;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    /**
     * The longest text the delegate and the error variables store as a string variable, 1 to 4000; longer text is
     * stored as a JSON object value (needs Spin JSON). Default 2000, the width of the engine's text column
     * ACT_RU_VARIABLE.TEXT_ on Oracle; the other supported databases hold 4000. A value outside 1 to 4000 stops the
     * engine at startup.
     */
    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }
}
