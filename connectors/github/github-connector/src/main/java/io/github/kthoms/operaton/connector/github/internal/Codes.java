/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.github.internal;

import java.util.regex.Pattern;

/**
 * Admits only short identifiers from service answers into exception messages. Free text of an
 * answer (GitHub's {@code message} and {@code errors} entries) can echo
 * names, addresses and file names of process data, and incident messages are stored in the engine
 * database and shown in Cockpit, so only codes and ids are ever quoted. Not API.
 */
public final class Codes {

    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z0-9_.-]{1,64}");
    private static final Pattern REQUEST_ID = Pattern.compile("[A-Za-z0-9_.:-]{1,64}");
    private static final Pattern PLAIN_MESSAGE = Pattern.compile("[A-Za-z0-9 .,()-]{1,100}");

    private Codes() {}

    /** {@code value} when it is a GitHub request id ({@code 7A60:1B3F4C:5F3A1B2}: identifier characters and colons), else {@code null}. */
    public static String requestId(String value) {
        return value != null && REQUEST_ID.matcher(value).matches() ? value : null;
    }

    /** {@code value} when it is a short identifier (a request id, an error code), else {@code null}. */
    public static String identifier(String value) {
        return value != null && IDENTIFIER.matcher(value).matches() ? value : null;
    }

    /**
     * {@code value} when it is a short plain sentence of letters, digits, spaces and {@code .,()-} ("Not
     * Found", "Validation Failed", "Bad credentials"), else {@code null}. A message with quotes, colons,
     * slashes or at-signs may echo a repository, branch or user name and is never quoted.
     */
    public static String plainMessage(String value) {
        return value != null && PLAIN_MESSAGE.matcher(value).matches() ? value : null;
    }
}
