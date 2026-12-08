/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ssh;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The key and known_hosts formats the README names, against the real OpenSSH server: RSA, ECDSA and
 * PKCS#8 client keys (generated with the server's own {@code ssh-keygen}) and hashed known_hosts
 * entries ({@code ssh-keygen -H}).
 */
class SshClientKeyFormatsTest {

    @BeforeAll
    static void container() {
        SshContainerSupport.ensureStarted();
    }

    /** Generates a key on the server, authorises it for the demo user and returns the private key file's text. */
    private static String authorisedKey(String file, String... keygenOptions) throws Exception {
        String path = "/tmp/" + file;
        List<String> command = new ArrayList<>(List.of("ssh-keygen", "-q"));
        command.addAll(List.of(keygenOptions));
        command.addAll(List.of("-N", "", "-C", file, "-f", path));
        SshContainerSupport.exec("rm", "-f", path, path + ".pub");
        SshContainerSupport.exec(command.toArray(String[]::new));
        SshContainerSupport.exec("sh", "-c", "cat " + path + ".pub >> /config/.ssh/authorized_keys");
        return SshContainerSupport.exec("cat", path);
    }

    private static String whoami(String privateKey) {
        try (SshServer server = new SshServer("test", SshContainerSupport.withKey(privateKey, null))) {
            return server.execute(SshCommand.of("whoami")).stdout();
        }
    }

    @Test
    void anRsaKeyInTheOpenSshFormatLogsIn() throws Exception {
        String key = authorisedKey("rsa_openssh", "-t", "rsa", "-b", "3072");

        assertThat(key).startsWith("-----BEGIN OPENSSH PRIVATE KEY-----");
        assertThat(whoami(key)).isEqualTo("demo\n");
    }

    @Test
    void anEcdsaKeyLogsIn() throws Exception {
        String key = authorisedKey("ecdsa_openssh", "-t", "ecdsa", "-b", "384");

        assertThat(key).startsWith("-----BEGIN OPENSSH PRIVATE KEY-----");
        assertThat(whoami(key)).isEqualTo("demo\n");
    }

    @Test
    void aPkcs8KeyLogsIn() throws Exception {
        String key = authorisedKey("rsa_pkcs8", "-t", "rsa", "-b", "2048", "-m", "PKCS8");

        assertThat(key).startsWith("-----BEGIN PRIVATE KEY-----");
        assertThat(whoami(key)).isEqualTo("demo\n");
    }

    @Test
    void aPkcs8EcdsaKeyFromAFileWithTheFilePrefixLogsIn() throws Exception {
        String key = authorisedKey("ecdsa_pkcs8", "-t", "ecdsa", "-b", "256", "-m", "PKCS8");
        Path file = Files.createTempFile("id_ecdsa", "");
        file.toFile().deleteOnExit();
        Files.writeString(file, key, StandardCharsets.UTF_8);

        assertThat(key).startsWith("-----BEGIN PRIVATE KEY-----");
        assertThat(whoami("file:" + file)).isEqualTo("demo\n");
    }

    /** A known_hosts file whose entry for the server is hashed by the server's {@code ssh-keygen -H}. */
    private static Path hashedKnownHosts(String publicKeyLine) throws Exception {
        String entry = "[" + SshContainerSupport.host() + "]:" + SshContainerSupport.port() + " " + publicKeyLine;
        SshContainerSupport.exec(
                "sh",
                "-c",
                "rm -f /tmp/known_hosts_hashed*; printf '%s\\n' \"$1\" > /tmp/known_hosts_hashed"
                        + " && ssh-keygen -H -f /tmp/known_hosts_hashed",
                "sh",
                entry);
        String hashed = SshContainerSupport.exec("cat", "/tmp/known_hosts_hashed");
        assertThat(hashed).startsWith("|1|").doesNotContain(SshContainerSupport.host() + "]");
        Path file = Files.createTempFile("known_hosts_hashed", "");
        file.toFile().deleteOnExit();
        Files.writeString(file, hashed, StandardCharsets.UTF_8);
        return file;
    }

    @Test
    void aHashedKnownHostsEntryIsAccepted() throws Exception {
        String serverKey = Files.readString(SshContainerSupport.knownHosts())
                .split(" ", 2)[1]
                .strip();
        SshServerConfig config = SshContainerSupport.demo();
        config.setHostKeyFingerprint(null);
        config.setKnownHosts(hashedKnownHosts(serverKey).toString());

        try (SshServer server = new SshServer("test", config)) {
            assertThat(server.execute(SshCommand.of("whoami")).stdout()).isEqualTo("demo\n");
        }
    }

    @Test
    void aHashedKnownHostsEntryWithAnotherKeyIsRefused() throws Exception {
        SshServerConfig config = SshContainerSupport.demo();
        config.setHostKeyFingerprint(null);
        config.setKnownHosts(
                hashedKnownHosts(SshContainerSupport.foreignPublicKeyLine()).toString());

        try (SshServer server = new SshServer("test", config)) {
            assertThatThrownBy(() -> server.execute(SshCommand.of("true"))).isInstanceOf(SshHostKeyException.class);
        }
    }
}
