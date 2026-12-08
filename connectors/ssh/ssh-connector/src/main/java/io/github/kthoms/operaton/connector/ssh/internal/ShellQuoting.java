/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ssh.internal;

import io.github.kthoms.operaton.connector.ssh.SshConnectorException;
import java.util.List;

/**
 * Quotes arguments for a POSIX shell ({@code sh}, {@code bash}, {@code dash}, {@code zsh}, {@code
 * ksh}): every argument becomes one word, whatever it contains. Not for {@code cmd.exe} or
 * PowerShell. Not API.
 */
public final class ShellQuoting {

    private ShellQuoting() {}

    /** One argument in single quotes; an embedded single quote is closed, escaped and reopened. */
    public static String quote(String argument) {
        if (argument.indexOf('\0') >= 0) {
            throw new SshConnectorException("An argument contains a NUL character, which no shell can pass on");
        }
        return "'" + argument.replace("'", "'\\''") + "'";
    }

    /** {@code command} followed by every argument, quoted and separated by a space. */
    public static String commandLine(String command, List<String> arguments) {
        StringBuilder line = new StringBuilder(command);
        for (String argument : arguments) {
            line.append(' ').append(quote(argument));
        }
        return line.toString();
    }
}
