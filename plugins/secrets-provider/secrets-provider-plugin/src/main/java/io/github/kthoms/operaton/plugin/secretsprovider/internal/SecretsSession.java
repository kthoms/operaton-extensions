/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider.internal;

import io.github.kthoms.operaton.plugin.secretsprovider.SecretFunctions;
import io.github.kthoms.operaton.plugin.secretsprovider.SecretsProviderException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.impl.interceptor.Session;

/**
 * The plugin's part of one engine command: resolves secrets for {@code secret(...)} while a secret input parameter is
 * evaluated, and remembers which values were resolved in this command: the leak check and the exception scrubbing
 * compare with these values only. Opened by the
 * engine on the first {@code secret(...)} of a command ({@code CommandContext.getSession}) and closed with it.
 *
 * <p>Not thread-safe; a command runs on one thread.
 */
public final class SecretsSession implements Session {

    private final SecretResolver resolver;
    private final Map<String, String> resolvedValuesToNames = new LinkedHashMap<>();
    private final Deque<Set<String>> allowedNames = new ArrayDeque<>();

    SecretsSession(SecretResolver resolver) {
        this.resolver = resolver;
    }

    /**
     * Enables {@code secret(...)} for the given literal names while one secret input parameter is evaluated.
     *
     * @param names the names the parameter's expression may resolve
     */
    void enter(Set<String> names) {
        allowedNames.push(names);
    }

    /** Ends the evaluation that {@link #enter} began. */
    void exit() {
        allowedNames.pop();
    }

    /**
     * Resolves a secret for this command. Only while a secret input parameter is evaluated, and only for the literal
     * name it was written with; every other call gets the one fixed refusal, before any lookup.
     *
     * @param rawName the name passed to {@code secret(...)}
     * @return the value
     * @throws SecretsProviderException with {@link SecretFunctions#REFUSAL} outside such an evaluation
     */
    public String resolve(String rawName) {
        Set<String> allowed = allowedNames.peek();
        if (allowed == null || rawName == null || !allowed.contains(rawName)) {
            throw new SecretsProviderException(SecretFunctions.REFUSAL);
        }
        SecretName name = SecretName.parse(rawName);
        String value = resolver.resolve(name);
        resolvedValuesToNames.put(value, name.value());
        return value;
    }

    /**
     * The values resolved in this command, with their names.
     *
     * @return value to name
     */
    Map<String, String> resolvedValuesToNames() {
        return resolvedValuesToNames;
    }

    @Override
    public void flush() {
        // nothing to write: secrets are never persisted
    }

    @Override
    public void close() {
        resolvedValuesToNames.clear();
        allowedNames.clear();
    }
}
