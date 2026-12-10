/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.odata;

import java.util.regex.Pattern;

/**
 * The shapes of the names the connector puts into a URL or a JSON payload without quoting: OData
 * identifiers (ASCII letters, digits and {@code _}), qualified names and property paths. Everything
 * that is not data goes through these patterns, so a name taken from a process variable cannot
 * carry URL syntax. Not API.
 */
final class Names {

    /** An OData simple identifier, ASCII only, at most 128 characters. */
    static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,127}");

    /** A namespace-qualified name such as {@code Sales.Release}, or a simple identifier. */
    static final Pattern QUALIFIED =
            Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,127}(\\.[A-Za-z_][A-Za-z0-9_]{0,127}){0,7}");

    /** A property or navigation path, {@code Address/City}. */
    static final Pattern PATH = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,127}(/[A-Za-z_][A-Za-z0-9_]{0,127}){0,7}");

    /** An element of {@code $select}: a path or {@code *}. */
    static final Pattern SELECT_ITEM = Pattern.compile("\\*|" + PATH.pattern());

    /** An element of {@code $orderby}: a path with an optional direction. */
    static final Pattern ORDER_ITEM = Pattern.compile(PATH.pattern() + "( +(asc|desc))?", Pattern.CASE_INSENSITIVE);

    /** A property name of a JSON payload: an identifier, with an optional annotation such as {@code Customer@odata.bind}. */
    static final Pattern JSON_PROPERTY = Pattern.compile(
            "[A-Za-z_][A-Za-z0-9_]{0,127}(@[A-Za-z][A-Za-z0-9_]{0,127}(\\.[A-Za-z][A-Za-z0-9_]{0,127}){0,7})?");

    /** A short machine token, as used for error codes: letters, digits and {@code _ . : / -}. */
    static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_.:/-]{1,80}");

    /** A name of a configured service. */
    static final Pattern SERVICE_NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_.-]{0,63}");

    private Names() {}

    /** The token when {@code value} is a short machine token, otherwise {@code null}: anything else is never echoed. */
    static String token(String value) {
        return value != null && TOKEN.matcher(value).matches() ? value : null;
    }
}
