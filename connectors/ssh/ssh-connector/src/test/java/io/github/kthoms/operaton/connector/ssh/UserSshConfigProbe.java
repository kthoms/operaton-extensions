/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ssh;

import java.time.Duration;

/**
 * Runs {@code whoami} through {@link SshServer} in a JVM of its own, so {@code user.home} can point
 * at a prepared home folder before the SSH library reads it (it caches the folder once per JVM).
 * Prints one line {@code RESULT OK <stdout>} or {@code RESULT FAIL <exception class>}.
 *
 * <p>Arguments: host, port, user, password, host key fingerprint.
 */
public final class UserSshConfigProbe {

    private UserSshConfigProbe() {}

    public static void main(String[] args) {
        SshServerConfig config = new SshServerConfig();
        config.setHost(args[0]);
        config.setPort(Integer.parseInt(args[1]));
        config.setUsername(args[2]);
        config.setPassword(args[3]);
        config.setHostKeyFingerprint(args[4]);
        config.setConnectTimeout(Duration.ofSeconds(30));
        config.setAuthTimeout(Duration.ofSeconds(30));
        try (SshServer server = new SshServer("probe", config)) {
            SshCommandResult result = server.execute(SshCommand.of("whoami"));
            System.out.println("RESULT OK " + result.stdout().strip());
        } catch (RuntimeException e) {
            System.out.println("RESULT FAIL " + e.getClass().getSimpleName());
            e.printStackTrace(System.out);
        }
    }
}
