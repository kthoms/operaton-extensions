/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jwt.delegate;

import io.github.kthoms.operaton.connector.jwt.JwtKeyRegistry;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * The common part of the JWT delegates: reads the parameters of its operation from the service task's
 * input parameters and local variables (other local variables are left alone; credential-like names
 * fail the task), runs the operation and writes the results as process variables named {@code
 * <resultPrefix><Name>} (default prefix {@code jwt}, {@code jwtUnverified} for {@code decode}): {@code jwtToken}, {@code jwtClaimsJson}, {@code
 * jwtSubject} and so on, as documented in the README.
 *
 * <p>The {@code claims} map of a result is not stored (an untyped map would be stored Java-serialized,
 * a binary value REST clients and Cockpit cannot read): use {@code <prefix>ClaimsJson}. Every value
 * passes through {@link LongText}: a text longer than the {@code string-variable-limit} (default 2000)
 * is stored as a JSON object value, which needs Spin JSON in the engine and reads back as the same
 * {@code String}.
 *
 * <p>Stateless and therefore safe as a singleton bean or when instantiated per class name.
 */
public abstract class AbstractJwtDelegate implements JavaDelegate {

    /** The delegate-only parameter naming the prefix of the result variables. */
    public static final String RESULT_PREFIX = "resultPrefix";

    private final String operation;
    private final JwtKeyRegistry registry;
    private final String defaultPrefix;

    /**
     * @param operation the operation id ({@code sign}, {@code verify}, ...)
     * @param registry the keys; {@code null} finds them through the engine that runs the task
     */
    protected AbstractJwtDelegate(String operation, JwtKeyRegistry registry) {
        this(operation, registry, "jwt");
    }

    /**
     * @param defaultPrefix the prefix of the result variables when the task gives no {@code resultPrefix}
     */
    protected AbstractJwtDelegate(String operation, JwtKeyRegistry registry, String defaultPrefix) {
        this.operation = operation;
        this.registry = registry;
        this.defaultPrefix = defaultPrefix;
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> parameters = new HashMap<>(execution.getVariablesLocal());
        Object configured = parameters.remove(RESULT_PREFIX);
        String prefix = configured == null || configured.toString().isBlank()
                ? defaultPrefix
                : configured.toString().trim();
        JwtKeyRegistry keys = registry != null ? registry : JwtKeyRegistry.current();
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        Map<String, Object> result = keys.execute(operation, parameters, false);
        for (Map.Entry<String, Object> entry : result.entrySet()) {
            if (entry.getValue() instanceof Map || entry.getValue() instanceof Iterable) {
                continue;
            }
            execution.setVariable(
                    prefix
                            + entry.getKey().substring(0, 1).toUpperCase(Locale.ROOT)
                            + entry.getKey().substring(1),
                    LongText.value(entry.getValue(), keys.stringVariableLimit(), configuration));
        }
    }
}
