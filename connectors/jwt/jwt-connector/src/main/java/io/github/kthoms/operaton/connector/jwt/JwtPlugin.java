/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jwt;

import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * Engine plugin that gives the connectors {@code jwt-sign}, {@code jwt-verify}, {@code jwt-encrypt},
 * {@code jwt-decrypt}, {@code jwt-decode} and the delegates of {@link
 * io.github.kthoms.operaton.connector.jwt.delegate} their named keys. The connectors are registered
 * through the Connect SPI and need no plugin; the plugin only supplies the configuration, per engine,
 * and validates it when the engine is built.
 *
 * <pre>{@code
 * JwtKeyConfig partner = new JwtKeyConfig();
 * partner.setJwksUrl("https://partner.example/.well-known/jwks.json");
 * partner.setAlgorithms(List.of("RS256"));
 * partner.setIssuer("https://partner.example");
 * partner.setAudience(List.of("https://us.example/callbacks"));
 * JwtPlugin plugin = new JwtPlugin();
 * plugin.setKeys(Map.of("partner", partner));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>Thread-safe once the engine is built.
 *
 * <p><b>Who calls {@link #close()}.</b> The plugin implements {@link AutoCloseable} but the engine never
 * closes a plugin. With the Spring Boot starter the registry is a bean and Spring closes it through the
 * bean's {@code destroyMethod}. On a plain engine the application closes the plugin itself, after {@code
 * ProcessEngine.close()} (a closed registry refuses every further call, so closing it earlier would
 * fail the jobs still running):
 *
 * <pre>{@code
 * engine.close();
 * plugin.close();
 * }</pre>
 *
 * A plugin closes only a registry it created itself; a registry passed to the constructor stays its
 * owner's to close.
 */
public class JwtPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private Map<String, JwtKeyConfig> keys = new LinkedHashMap<>();
    private String defaultKey;
    private int stringVariableLimit = JwtKeyRegistry.DEFAULT_STRING_VARIABLE_LIMIT;
    private JwtKeyRegistry registry;
    private boolean ownsRegistry;

    public JwtPlugin() {}

    /** Uses an existing registry (for example a Spring bean); the plugin does not own it. */
    public JwtPlugin(JwtKeyRegistry registry) {
        this.registry = registry;
    }

    /** The key configurations by name. */
    public void setKeys(Map<String, JwtKeyConfig> keys) {
        this.keys = new LinkedHashMap<>(keys);
    }

    /** The key used when a call names none; optional when exactly one key is configured. */
    public void setDefaultKey(String defaultKey) {
        this.defaultKey = defaultKey;
    }

    /** The longest text the delegate stores as a string variable; default 2000, 1 to 4000. */
    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    @Override
    public synchronized void preInit(ProcessEngineConfigurationImpl configuration) {
        if (registry == null) {
            registry = new JwtKeyRegistry(keys, defaultKey, stringVariableLimit);
            ownsRegistry = true;
        }
    }

    /** The registry, available after the engine configuration was initialised. */
    public synchronized JwtKeyRegistry getRegistry() {
        if (registry == null) {
            throw new IllegalStateException("The plugin was not initialised by a process engine yet");
        }
        return registry;
    }

    /** Closes the registry only when the plugin created it itself; a registry passed in stays its owner's. */
    @Override
    public synchronized void close() {
        if (registry != null && ownsRegistry) {
            registry.close();
        }
    }
}
