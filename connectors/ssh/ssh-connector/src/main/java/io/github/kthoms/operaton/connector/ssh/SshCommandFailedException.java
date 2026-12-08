/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ssh;

/**
 * The command finished with an exit code that is not one of the call's {@code successExitCodes}
 * (and {@code onExitFailure} is {@code fail}), or was terminated by a signal without an exit code.
 * The message carries the exit code (or the signal) and the end of stderr.
 */
public class SshCommandFailedException extends SshConnectorException {

    private static final long serialVersionUID = 1L;

    private final Integer exitCode;

    public SshCommandFailedException(String message, Integer exitCode) {
        super(message);
        this.exitCode = exitCode;
    }

    /** The exit code, or {@code null} when the command was terminated by a signal. */
    public Integer getExitCode() {
        return exitCode;
    }
}
