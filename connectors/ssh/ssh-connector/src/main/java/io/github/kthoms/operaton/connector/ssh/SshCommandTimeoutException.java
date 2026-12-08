/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ssh;

import java.time.Duration;

/**
 * The command did not finish within its timeout. The channel and the connection were closed; the
 * remote process gets end-of-file on its input and a hang-up, and may keep running if it ignores
 * both (wrap such commands in {@code timeout} on the remote side).
 */
public class SshCommandTimeoutException extends SshConnectorException {

    private static final long serialVersionUID = 1L;

    private final transient Duration timeout;

    public SshCommandTimeoutException(String message, Duration timeout) {
        super(message);
        this.timeout = timeout;
    }

    /** The timeout that elapsed. */
    public Duration getTimeout() {
        return timeout;
    }
}
