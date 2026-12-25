/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.internal;

import java.util.regex.Pattern;

/**
 * The Kinesis naming rule for a stream: 1 to 128 characters of letters, digits, underscore, hyphen and period
 * (the {@code StreamName} pattern {@code [a-zA-Z0-9_.-]+} of
 * https://docs.aws.amazon.com/kinesis/latest/APIReference/API_PutRecord.html). A stream name can come from process
 * data, so it is checked before a call is made. Not API.
 */
public final class StreamNames {

    /** The longest stream name. */
    public static final int MAX_LENGTH = 128;

    private static final Pattern NAME = Pattern.compile("[a-zA-Z0-9_.-]+");

    private StreamNames() {}

    /**
     * Checks a stream name.
     *
     * @return the name
     * @throws IllegalArgumentException when it breaks the naming rule; the message does not quote the name, which may
     *     be process data
     */
    public static String check(String stream) {
        if (stream == null || stream.isEmpty()) {
            throw new IllegalArgumentException("a stream name is required");
        }
        if (stream.length() > MAX_LENGTH) {
            throw new IllegalArgumentException("the stream name has " + stream.length() + " characters, at most "
                    + MAX_LENGTH + " are allowed (the name is not shown)");
        }
        if (!NAME.matcher(stream).matches()) {
            throw new IllegalArgumentException("the stream name breaks the Kinesis naming rule: letters, digits, '_',"
                    + " '-' and '.' (the name is not shown)");
        }
        return stream;
    }
}
