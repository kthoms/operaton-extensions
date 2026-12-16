/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gitlab.internal;

import java.util.regex.Pattern;

/**
 * Admits only short identifiers from service answers into exception messages. Free text of an
 * answer (GitLab's {@code message} and {@code errors} entries) can echo
 * names, addresses and file names of process data, and incident messages are stored in the engine
 * database and shown in Cockpit, so only codes and ids are ever quoted. Not API.
 */
public final class Codes {

    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z0-9_.-]{1,64}");
    private static final Pattern REQUEST_ID = Pattern.compile("[A-Za-z0-9_.:-]{1,64}");
    private static final Pattern PLAIN_MESSAGE = Pattern.compile("[A-Za-z0-9 .,()-]{1,100}");

    private static final Pattern JOB_UNSAFE = Pattern.compile("[^A-Za-z0-9 _.:/()\\[\\]-]");

    private Codes() {}

    /** {@code value} when it is a GitLab request id (a UUID or similar: identifier characters and colons), else {@code null}. */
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

    /**
     * A job name for a message: letters, digits and {@code space _ . : / - ( ) [ ]} kept, every other character
     * replaced by {@code ?}, at most 100 characters. Job names come from the project's CI configuration, which is
     * not process data, but a name is still never trusted to be free of markup or line breaks.
     */
    public static String jobName(String value) {
        String cut = value.length() > 100 ? value.substring(0, 100) : value;
        return JOB_UNSAFE.matcher(cut).replaceAll("?");
    }
}
