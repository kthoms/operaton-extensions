/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.graphql;

import java.util.regex.Pattern;

/** The shapes of names the connector accepts or echoes. Not API. */
final class Names {

    /** A GraphQL name (September 2025 spec, section 2.1.9), ASCII, at most 128 characters: an operation name. */
    static final Pattern GRAPHQL_NAME = Pattern.compile("[_A-Za-z][_0-9A-Za-z]{0,127}");

    /** The name of a configured endpoint. */
    static final Pattern ENDPOINT_NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_.-]{0,63}");

    /** The name of a mapping entry: it becomes part of a delegate variable name. */
    static final Pattern MAPPING_NAME = Pattern.compile("[A-Za-z][A-Za-z0-9_]{0,63}");

    private Names() {}
}
