/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sftp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import org.apache.sshd.client.config.hosts.HostConfigEntry;
import org.apache.sshd.common.util.io.PathUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The SSH configuration of the operating-system user the engine runs as ({@code ~/.ssh/config},
 * its identity files) must not change where the connector connects or which keys it offers.
 *
 * <p>MINA SSHD resolves {@code ~/.ssh/config} once per JVM, the first time an SSH client is built,
 * so this class runs in its own surefire execution (see the module's pom) and points MINA's home
 * folder at a temporary directory before any client exists.
 */
class SftpUserSshConfigTest {

    private static final Path HOME;

    static {
        try {
            HOME = Files.createTempDirectory("sftp-user-home");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        PathUtils.setUserHomeFolderResolver(() -> HOME);
    }

    @BeforeAll
    static void writeUserSshConfig() throws IOException {
        // fails loudly instead of passing vacuously when MINA read another ~/.ssh/config already
        assertThat(HostConfigEntry.getDefaultHostConfigFile())
                .as("MINA's default ssh config file; this class must run in its own JVM")
                .isEqualTo(HOME.resolve(".ssh").resolve("config"));
        SftpContainerSupport.ensureStarted();
        Path ssh = Files.createDirectories(HOME.resolve(".ssh"));
        Path identity = ssh.resolve("id_ed25519");
        Files.writeString(identity, SftpContainerSupport.plainPrivateKey(), StandardCharsets.UTF_8);
        Files.setPosixFilePermissions(identity, PosixFilePermissions.fromString("rw-------"));
        Files.writeString(
                ssh.resolve("config"),
                // the connector's host: a wrong address, port, user and identity
                "Host " + SftpContainerSupport.host() + "\n"
                        + "  HostName unreachable.invalid\n"
                        + "  Port 1\n"
                        + "  User nobody\n"
                        + "  IdentityFile " + identity + "\n"
                        // a second name of the same server: only the identity of keyuser
                        + "Host " + alias() + "\n"
                        + "  IdentityFile " + identity + "\n",
                StandardCharsets.UTF_8);
    }

    @AfterAll
    static void resetHome() {
        PathUtils.setUserHomeFolderResolver(null);
    }

    /** Another name of the container's host, so the second Host block applies to it alone. */
    private static String alias() {
        String host = SftpContainerSupport.host();
        if ("localhost".equals(host)) {
            return "127.0.0.1";
        }
        if ("127.0.0.1".equals(host)) {
            return "localhost";
        }
        throw new IllegalStateException("The test needs a second name for the Docker host '" + host + "'");
    }

    @Test
    void hostNamePortAndUserOfTheUsersSshConfigAreIgnored() {
        try (SftpServer server = new SftpServer("t", SftpContainerSupport.demo());
                SftpSession session = server.open()) {
            assertThat(session.exists("/data")).isTrue();
        }
    }

    @Test
    void anIdentityFileOfTheUsersSshConfigIsNotOffered() {
        // keyuser's key is authorized on the server, but the connector is configured with a wrong
        // password only: authentication must fail, the key from ~/.ssh/config must not be tried
        SftpServerConfig config = SftpContainerSupport.demo();
        config.setHost(alias());
        config.setUsername("keyuser");
        config.setPassword("not-keyusers-password");
        try (SftpServer server = new SftpServer("t", config)) {
            assertThatThrownBy(server::open)
                    .isInstanceOf(SftpConnectorException.class)
                    .hasMessageContaining("Authentication to SFTP server 't'")
                    .hasMessageContaining("rejected the configured credentials");
        }
    }
}
