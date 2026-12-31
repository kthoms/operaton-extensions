/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jwt;

import io.github.kthoms.operaton.connector.jwt.internal.JwtOperations;
import io.github.kthoms.operaton.connector.jwt.internal.ResolvedKey;
import java.time.Clock;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.delegate.BpmnError;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * The named keys of one process engine and the operations that use them. Validated when constructed,
 * so a bad configuration stops the engine at startup; no network call is made before the first
 * operation that needs a JWK set.
 *
 * <p>Thread-safe: the configuration is copied and never mutated; the JWK set caches are synchronised.
 */
public final class JwtKeyRegistry implements AutoCloseable {

    /** Default of the string-variable-limit: what Operaton's Oracle schema (NVARCHAR2(2000)) stores. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = 2000;
    /** Largest accepted string-variable-limit: the VARCHAR(4000) of the other databases. */
    public static final int MAX_STRING_VARIABLE_LIMIT = 4000;

    /**
     * The prefix of the results of {@code decode}: the delegate's default {@code resultPrefix} and the
     * prefix of the names a {@code jwt-decode} connector hands to its output mappings, so that an
     * unverified value never shares a name with a verified one ({@code jwtSubject} of a verify).
     */
    public static final String DECODE_RESULT_PREFIX = "jwtUnverified";

    private static final String NAME_PATTERN = "[A-Za-z0-9][A-Za-z0-9._-]{0,63}";

    private final Map<String, ResolvedKey> keys = new LinkedHashMap<>();
    private final String defaultKey;
    private final int stringVariableLimit;
    private final JwtOperations operations;
    private volatile boolean closed;

    /**
     * @param configs the keys by name; may be empty when only {@code decode} is used
     * @param defaultKey the key used when a call names none; may be {@code null} (then a call must name
     *     its key unless exactly one is configured)
     * @param stringVariableLimit the longest text the delegate stores as a string variable, 1 to 4000
     * @throws JwtConnectorException for an invalid configuration
     */
    public JwtKeyRegistry(Map<String, JwtKeyConfig> configs, String defaultKey, int stringVariableLimit) {
        this(configs, defaultKey, stringVariableLimit, Clock.systemUTC());
    }

    JwtKeyRegistry(Map<String, JwtKeyConfig> configs, String defaultKey, int stringVariableLimit, Clock clock) {
        if (stringVariableLimit < 1 || stringVariableLimit > MAX_STRING_VARIABLE_LIMIT) {
            throw new JwtConnectorException("operaton.extensions.connector.jwt.string-variable-limit must be between 1"
                    + " and " + MAX_STRING_VARIABLE_LIMIT + " (2000 on Oracle, up to 4000 on the other databases), was "
                    + stringVariableLimit);
        }
        if (configs != null) {
            configs.forEach((name, config) -> {
                if (name == null || !name.matches(NAME_PATTERN)) {
                    throw new JwtConnectorException("A JWT key name must match " + NAME_PATTERN
                            + " (operaton.extensions.connector.jwt.keys.<name>)");
                }
                if (config == null) {
                    throw new JwtConnectorException("JWT key '" + name + "' has no configuration");
                }
                // validate and keep a snapshot: a later change of the caller's bean must not bypass validation
                keys.put(name, ResolvedKey.of(name, config.copy(), clock));
            });
        }
        if (defaultKey != null && !defaultKey.isBlank() && !keys.containsKey(defaultKey.trim())) {
            throw new JwtConnectorException("The default JWT key (operaton.extensions.connector.jwt.default-key) is not"
                    + " configured; configured: " + keys.keySet());
        }
        this.defaultKey = defaultKey == null || defaultKey.isBlank() ? null : defaultKey.trim();
        this.stringVariableLimit = stringVariableLimit;
        this.operations = new JwtOperations(clock);
    }

    /**
     * The registry of the engine that executes the current command.
     *
     * @throws JwtConnectorException when called outside a command or when {@link JwtPlugin} is not
     *     registered with the engine
     */
    public static JwtKeyRegistry current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new JwtConnectorException(
                    "No JWT key registry: the jwt connector must run inside a process engine command", e);
        }
        if (configuration == null) {
            throw new JwtConnectorException(
                    "No JWT key registry: the jwt connector must run inside a process engine command");
        }
        JwtPlugin found = find(configuration.getProcessEnginePlugins());
        if (found != null) {
            return found.getRegistry();
        }
        throw new JwtConnectorException("JwtPlugin is not registered with process engine '"
                + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static JwtPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof JwtPlugin jwtPlugin) {
                return jwtPlugin;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                JwtPlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    /**
     * Runs one operation ({@code sign}, {@code verify}, {@code encrypt}, {@code decrypt}, {@code
     * decode}) with the key the parameter {@code key} names, else the default key.
     *
     * @param strict whether a parameter the operation does not know fails the call (connector) or is
     *     left alone (delegate)
     * @return the result values as documented in the README
     * @throws BpmnError {@value JwtErrors#INVALID_TOKEN} when the token is rejected
     * @throws JwtConnectorException for invalid parameters or an unreadable JWK set
     */
    public Map<String, Object> execute(String operation, Map<String, Object> parameters, boolean strict) {
        if (closed) {
            throw new JwtConnectorException("The JWT key registry is closed");
        }
        JwtOperations.parameters(operation);
        ResolvedKey key = null;
        if (JwtOperations.needsKey(operation)) {
            Object name = parameters.get("key");
            if (name instanceof Map || name instanceof Iterable || name instanceof byte[]) {
                throw new JwtConnectorException("jwt-" + operation + ": parameter 'key' must be text, was "
                        + name.getClass().getSimpleName());
            }
            key = key(operation, name == null ? null : name.toString());
        }
        return operations.execute(operation, key, parameters, strict);
    }

    private ResolvedKey key(String operation, String name) {
        String resolved = name == null || name.isBlank() ? null : name.trim();
        if (resolved == null) {
            resolved = defaultKey;
            if (resolved == null && keys.size() == 1) {
                resolved = keys.keySet().iterator().next();
            }
            if (resolved == null) {
                throw new JwtConnectorException("jwt-" + operation + ": no 'key' given and no default JWT key"
                        + " configured; configured keys: " + keys.keySet());
            }
        }
        ResolvedKey key = keys.get(resolved);
        if (key == null) {
            // the value is not quoted: a modeller might have pasted key material into it
            throw new JwtConnectorException(
                    "jwt-" + operation + ": unknown JWT key (parameter 'key'); configured: " + keys.keySet());
        }
        return key;
    }

    /** The names of the configured keys, in configuration order. */
    public Set<String> names() {
        return Collections.unmodifiableSet(keys.keySet());
    }

    /** The longest text the delegate stores as a string variable. */
    public int stringVariableLimit() {
        return stringVariableLimit;
    }

    @Override
    public void close() {
        // the JDK HttpClient of a JWK set has no close() before Java 21 (the build targets 17): it is
        // released with the registry; a closed registry refuses every further call
        closed = true;
    }
}
