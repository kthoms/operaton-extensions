/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments.internal;

import java.util.regex.Pattern;

/**
 * Admits only short identifiers from provider answers into exception messages (adapted from connectors/stripe).
 * Free text of an answer can echo names, account numbers and amounts of process data, and incident messages are
 * stored in the engine database and shown in Cockpit, so only codes and ids are ever quoted. Not API.
 */
public final class Codes {

    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z0-9_.\\-\\[\\]]{1,64}");

    private static final Pattern REFERENCE = Pattern.compile("[\\x20-\\x7E]{1,128}");

    private Codes() {}

    /** {@code value} when it is a printable reference of at most 128 characters (ids and merchant references), else {@code null}. */
    public static String reference(String value) {
        return value != null && REFERENCE.matcher(value).matches() ? value : null;
    }

    /** {@code value} in single quotes when it is a short identifier, else {@code (not a short identifier)}. */
    public static String quoted(String value) {
        String checked = identifier(value);
        return checked == null ? "(not a short identifier)" : "'" + checked + "'";
    }

    /** {@code value} when it is a short identifier ({@code RateLimitError}, {@code invalid_client}), else {@code null}. */
    public static String identifier(String value) {
        return value != null && IDENTIFIER.matcher(value).matches() ? value : null;
    }
}
