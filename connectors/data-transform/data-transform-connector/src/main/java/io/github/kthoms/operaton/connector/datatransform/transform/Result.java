/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.datatransform.transform;

/**
 * The outcome of one transformation.
 *
 * @param value the result: a string, a number, a boolean, a list or a map; {@code null} when there is none, or when
 *     the result is the JSON value {@code null}
 * @param found {@code false} when the expression selected nothing (JSONata {@code undefined}, a JSON Pointer that
 *     points nowhere, an XPath node set without nodes); a JSON {@code null} and an empty XSLT output are results
 * @param size the size of the result in bytes: UTF-8 bytes of its JSON text, or of its text for a string
 */
public record Result(Object value, boolean found, long size) {

    static Result notFound() {
        return new Result(null, false, 0);
    }
}
