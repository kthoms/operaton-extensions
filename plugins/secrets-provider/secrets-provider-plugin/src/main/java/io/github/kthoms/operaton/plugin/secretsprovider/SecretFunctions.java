/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider;

import io.github.kthoms.operaton.plugin.secretsprovider.internal.CommandContexts;
import io.github.kthoms.operaton.plugin.secretsprovider.internal.SecretsSession;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;

/**
 * The expression function {@code secret(name)}, registered by {@link SecretsProviderPlugin} under the name
 * {@value #FUNCTION_NAME}. It returns the secret's value as a {@code String}, from the cache or from the first
 * configured provider that holds it, and fails with a {@link SecretNotFoundException} when none does.
 *
 * <p>It resolves in exactly one situation: while the plugin evaluates an input parameter of a BPMN activity whose
 * value is <code>${secret('&lt;literal name&gt;')}</code>, for that literal name. Every other call gets the one fixed
 * {@link #REFUSAL}, decided before any lookup, so a refusal tells nothing about whether the secret exists: other
 * expressions (listeners, conditions, task names, form properties, scripts), stored filter queries (their expressions
 * run without an execution: {@code AbstractQuery.evaluateExpressions}, the same in 2.0.0, 2.1.6 and 2.2.2),
 * decisions, condition evaluation through the API, case executions, names computed from variables, and Java code
 * that calls this method.
 */
public final class SecretFunctions {

    /** The function name in expressions. */
    public static final String FUNCTION_NAME = "secret";

    /** The message of every refused call. */
    public static final String REFUSAL = "secret(...) is only available as the whole value of an input parameter of"
            + " a BPMN activity, written as ${secret('<name>')} with a literal name; it is refused everywhere else";

    private SecretFunctions() {}

    /**
     * Resolves a secret; see the class description for where this succeeds.
     *
     * @param name the secret name, for example {@code crm/api-token}
     * @return the value
     * @throws SecretNotFoundException when no provider holds the secret
     * @throws SecretsProviderException with {@link #REFUSAL} outside a secret input parameter, or when the name is
     *     invalid or a provider fails
     */
    public static String secret(String name) {
        CommandContext commandContext = CommandContexts.current();
        if (commandContext == null || !CommandContexts.bpmnExecutionActive()) {
            throw new SecretsProviderException(REFUSAL);
        }
        return commandContext.getSession(SecretsSession.class).resolve(name);
    }
}
