/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider.internal;

import io.github.kthoms.operaton.plugin.secretsprovider.SecretFunctions;
import io.github.kthoms.operaton.plugin.secretsprovider.SecretsProviderException;
import java.util.Set;
import org.operaton.bpm.engine.delegate.VariableScope;
import org.operaton.bpm.engine.impl.core.variable.mapping.value.ParameterValueProvider;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;

/**
 * Evaluates one exact <code>${secret('name')}</code> expression of an input parameter, and is the only code that
 * enables the function: for that one literal name, for the duration of that one evaluation. Sibling entries of a map
 * or list, other parameters and everything else run without the marker and are refused. Within the window runs only
 * the JUEL function call itself (and a custom {@code DelegateInterceptor}, if the engine has one: the engine routes
 * every expression evaluation through it). Thread-safe (immutable).
 */
final class SecretValueProvider implements ParameterValueProvider {

    private final ParameterValueProvider expression;
    private final Set<String> name;

    SecretValueProvider(ParameterValueProvider expression, String name) {
        this.expression = expression;
        this.name = Set.of(name);
    }

    @Override
    public Object getValue(VariableScope variableScope) {
        CommandContext commandContext = CommandContexts.current();
        if (commandContext == null) {
            throw new SecretsProviderException(SecretFunctions.REFUSAL);
        }
        SecretsSession session = commandContext.getSession(SecretsSession.class);
        session.enter(name);
        try {
            return expression.getValue(variableScope);
        } finally {
            session.exit();
        }
    }

    @Override
    public boolean isDynamic() {
        return true;
    }
}
