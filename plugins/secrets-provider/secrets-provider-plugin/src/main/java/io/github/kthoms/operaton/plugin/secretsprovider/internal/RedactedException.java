/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider.internal;

import org.operaton.bpm.engine.ProcessEngineException;

/**
 * Stands in for an exception whose message contained a secret value (an {@code Error} included: the replacement of
 * an {@code Error} is a {@code ProcessEngineException} too, the engine's job retry treats both alike): it names the original class, carries the
 * message with the value replaced by {@code ***}, and keeps the original stack trace. See
 * {@link SecretRedactingInterceptor}.
 */
public final class RedactedException extends ProcessEngineException {

    private static final long serialVersionUID = 1L;

    private final String originalClassName;

    RedactedException(String originalClassName, String scrubbedMessage, Throwable cause) {
        super(originalClassName + " (secret value redacted): " + scrubbedMessage, cause);
        this.originalClassName = originalClassName;
    }

    /**
     * The class of the exception this one replaces.
     *
     * @return the class name
     */
    public String getOriginalClassName() {
        return originalClassName;
    }
}
