/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.featureflags;

import java.util.Locale;

/**
 * What the plugin sends to the flag provider of the built-in evaluation context attributes (the targeting key, which is
 * the business key, and {@code businessKey}, {@code processDefinitionKey}, {@code processDefinitionId}, {@code
 * processInstanceId}, {@code tenantId}). The process variables named in {@code contextVariables} are the
 * application's explicit choice and are sent as they are in every mode.
 */
public enum ContextAttributes {

    /** The targeting key and all built-in attributes in clear text. The default. */
    ALL,

    /**
     * The targeting key and the built-in attributes as the lower case hex SHA-256 of their text (UTF-8), without a
     * salt: a provider can still bucket by the targeting key, but cannot read it. A hash of a guessable value (a
     * numeric order number, an e-mail address) can be recomputed by anyone who guesses it, so this is
     * pseudonymisation, not anonymisation.
     */
    HASHED,

    /** No targeting key and no built-in attribute; only the {@code contextVariables} are sent. */
    NONE;

    /**
     * Parses the name in any case.
     *
     * @param text one of {@code all}, {@code hashed}, {@code none}
     * @return the constant
     * @throws IllegalArgumentException for any other text
     */
    static ContextAttributes parse(String text) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException(
                    "feature-flags: contextAttributes must be one of all, hashed, none, got '" + text + "'");
        }
        try {
            return valueOf(text.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(
                    "feature-flags: contextAttributes must be one of all, hashed, none, got '" + text + "'", e);
        }
    }
}
