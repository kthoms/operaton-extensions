/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
// Copied from connectors/stripe (same authors, Apache-2.0; extensions may not depend on each other, SCOPE-5)
package io.github.kthoms.operaton.connector.stripebilling.internal;

import java.util.regex.Pattern;

/**
 * Admits only short identifiers from Stripe answers into exception messages. Free text of an answer
 * (Stripe's {@code error.message}) can echo names, e-mail addresses and amounts of process data, and incident
 * messages are stored in the engine database and shown in Cockpit, so only codes and ids are ever quoted. Not API.
 */
public final class Codes {

    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z0-9_.\\-\\[\\]]{1,64}");

    private Codes() {}

    /** {@code value} when it is a short identifier ({@code card_declined}, {@code req_123}), else {@code null}. */
    public static String identifier(String value) {
        return value != null && IDENTIFIER.matcher(value).matches() ? value : null;
    }
}
