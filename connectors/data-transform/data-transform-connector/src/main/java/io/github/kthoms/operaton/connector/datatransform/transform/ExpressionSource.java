/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.datatransform.transform;

import java.util.Locale;

/**
 * Where a call may take its expression or stylesheet from. Each source is enabled separately
 * ({@code expressionSources} of the plugin) because who can supply the text differs: the author of the process model
 * (inline), whoever deployed the process (deployment), or whoever can set a process variable (variable).
 */
public enum ExpressionSource {

    /** The text is a parameter of the call, written in the process model. */
    INLINE,

    /** The text is a resource of the deployment that holds the running process definition, found by name. */
    DEPLOYMENT,

    /** The text is the value of a process variable, found by name. Opt-in: process starters can supply it. */
    VARIABLE;

    /**
     * @throws IllegalArgumentException when the name is not one of the sources
     */
    public static ExpressionSource parse(String name) {
        try {
            return valueOf(name.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(
                    "Unknown expression source '%s'; known: inline, deployment, variable".formatted(name), e);
        }
    }
}
