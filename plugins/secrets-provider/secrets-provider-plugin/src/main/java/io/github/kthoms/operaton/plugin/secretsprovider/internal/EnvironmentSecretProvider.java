/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider.internal;

import io.github.kthoms.operaton.plugin.secretsprovider.SecretsProviderException;
import java.util.function.UnaryOperator;

/**
 * Reads a secret from the environment variable {@code <prefix><NAME>} (see {@link SecretName#environmentVariable}).
 * Only variables with the prefix are reachable, so {@code secret(...)} cannot read the engine's own environment
 * (a database password, say). Thread-safe.
 */
public final class EnvironmentSecretProvider implements SecretProvider {

    private final String prefix;
    private final UnaryOperator<String> environment;

    /**
     * Creates the provider.
     *
     * @param prefix the non-blank variable prefix
     * @param environment the environment lookup ({@code System::getenv} in production)
     */
    public EnvironmentSecretProvider(String prefix, UnaryOperator<String> environment) {
        if (prefix == null || prefix.isBlank()) {
            throw new SecretsProviderException(
                    "environmentPrefix must not be blank: without a prefix secret() could read every environment"
                            + " variable of the engine");
        }
        this.prefix = prefix;
        this.environment = environment;
    }

    @Override
    public String id() {
        return "environment";
    }

    @Override
    public Lookup lookup(SecretName name) {
        String variable = name.environmentVariable(prefix);
        String value = environment.apply(variable);
        if (value == null) {
            return Lookup.missing("environment variable " + variable + " is not set");
        }
        if (value.isEmpty()) {
            throw new SecretsProviderException(
                    "Secret '" + name + "': the environment variable " + variable + " is set but empty");
        }
        return Lookup.found(value);
    }
}
