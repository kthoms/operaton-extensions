/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence.internal;

import java.util.regex.Pattern;

/**
 * Admits only short identifiers from service answers into exception messages. Free text of an
 * answer (Confluence's {@code error.message}, the token endpoint's {@code error_description}) can echo
 * names, addresses and file names of process data, and incident messages are stored in the engine
 * database and shown in Cockpit, so only codes and ids are ever quoted. Not API.
 */
public final class Codes {

    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z0-9_.-]{1,64}");

    private Codes() {}

    /** {@code value} when it is a short identifier ({@code itemNotFound}, {@code invalid_client}, a GUID), else {@code null}. */
    public static String identifier(String value) {
        return value != null && IDENTIFIER.matcher(value).matches() ? value : null;
    }
}
