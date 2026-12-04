/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.mockitohelpers.fixtures;

/** A type whose default constructor fails. */
public class Exploding {
    public Exploding() {
        throw new IllegalStateException("constructor failed");
    }
}
