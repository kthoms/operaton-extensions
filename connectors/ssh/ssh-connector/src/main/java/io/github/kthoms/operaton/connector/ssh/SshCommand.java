/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ssh;

import java.time.Duration;
import java.util.Objects;

/**
 * One command to run with {@link SshServer#execute(SshCommand)}.
 *
 * @param commandLine the complete command line, as the remote user's shell receives it
 * @param stdin bytes written to the command's standard input before end-of-file is sent; empty
 *     for none (the command sees end-of-file at once)
 * @param timeout how long the command may run; {@code null} for the server's {@code
 *     command-timeout}, a longer value is refused
 * @param maxOutputBytes cap of stdout and of stderr, each; {@code null} for the server's {@code
 *     max-output-bytes}, a larger value is refused
 */
public record SshCommand(String commandLine, byte[] stdin, Duration timeout, Integer maxOutputBytes) {

    public SshCommand {
        Objects.requireNonNull(commandLine, "commandLine");
        if (commandLine.isBlank()) {
            throw new SshConnectorException("The command line is empty");
        }
        if (commandLine.indexOf('\0') >= 0) {
            throw new SshConnectorException("The command line contains a NUL character");
        }
        stdin = stdin == null ? new byte[0] : stdin.clone();
    }

    /** A command without input that uses the server's timeout and output cap. */
    public static SshCommand of(String commandLine) {
        return new SshCommand(commandLine, null, null, null);
    }

    @Override
    public byte[] stdin() {
        return stdin.clone();
    }

    /** Never prints the command line or the input: either may carry values that must not be logged. */
    @Override
    public String toString() {
        return "SshCommand[length=" + commandLine.length() + ", stdinBytes=" + stdin.length + ", timeout=" + timeout
                + ", maxOutputBytes=" + maxOutputBytes + "]";
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof SshCommand that
                && commandLine.equals(that.commandLine)
                && java.util.Arrays.equals(stdin, that.stdin)
                && Objects.equals(timeout, that.timeout)
                && Objects.equals(maxOutputBytes, that.maxOutputBytes);
    }

    @Override
    public int hashCode() {
        return Objects.hash(commandLine, java.util.Arrays.hashCode(stdin), timeout, maxOutputBytes);
    }
}
