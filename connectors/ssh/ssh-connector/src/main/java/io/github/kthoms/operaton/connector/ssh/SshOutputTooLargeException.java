/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ssh;

/**
 * The command wrote more to stdout or stderr than the output cap allows. The channel was closed as
 * soon as the cap was exceeded; nothing is truncated or returned.
 */
public class SshOutputTooLargeException extends SshConnectorException {

    private static final long serialVersionUID = 1L;

    private final String stream;
    private final int limit;

    public SshOutputTooLargeException(String message, String stream, int limit) {
        super(message);
        this.stream = stream;
        this.limit = limit;
    }

    /** {@code stdout} or {@code stderr}. */
    public String getStream() {
        return stream;
    }

    /** The cap in bytes. */
    public int getLimit() {
        return limit;
    }
}
