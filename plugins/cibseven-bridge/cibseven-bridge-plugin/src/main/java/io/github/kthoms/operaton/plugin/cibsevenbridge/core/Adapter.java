/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.core;

/**
 * Implemented by every facade (foreign interface over an Operaton object) and every reverse adapter (Operaton
 * interface over a foreign object). {@link #unwrap()} returns the object being adapted.
 *
 * <p>Implementations define {@code equals(o)} as {@code o instanceof Adapter a && unwrap().equals(a.unwrap())},
 * {@code hashCode()} as {@code unwrap().hashCode()} and {@code toString()} as
 * {@code "<ForeignSimpleName>[" + unwrap() + "]"}.
 *
 * @param <T> the type of the adapted object
 */
public interface Adapter<T> {

    /** Returns the adapted object, never {@code null}. */
    T unwrap();
}
