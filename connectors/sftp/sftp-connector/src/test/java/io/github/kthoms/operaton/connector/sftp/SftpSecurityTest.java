/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sftp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Host key verification and authentication against a real OpenSSH server. */
class SftpSecurityTest {

    @BeforeAll
    static void start() {
        SftpContainerSupport.ensureStarted();
    }

    private static void connects(SftpServerConfig config) {
        try (SftpServer server = new SftpServer("t", config);
                SftpSession session = server.open()) {
            assertThat(session.exists("/data")).isTrue();
        }
    }

    @Test
    void passwordWithAPinnedFingerprintConnects() {
        connects(SftpContainerSupport.demo());
    }

    @Test
    void anUnencryptedOpenSshKeyWithKnownHostsConnects() {
        connects(SftpContainerSupport.keyuser(SftpContainerSupport.plainPrivateKey(), null));
    }

    @Test
    void aPassphraseProtectedKeyConnects() {
        connects(SftpContainerSupport.keyuser(
                SftpContainerSupport.encryptedPrivateKey(), SftpContainerSupport.KEY_PASSPHRASE));
    }

    @Test
    void aPrivateKeyFileIsRead() throws Exception {
        Path file = Files.createTempFile("id_ed25519", "");
        file.toFile().deleteOnExit();
        Files.writeString(file, SftpContainerSupport.plainPrivateKey());
        connects(SftpContainerSupport.keyuser(file.toString(), null));
    }

    @Test
    void aWrongPassphraseStopsAtStartupWithoutEchoingIt() {
        assertThatThrownBy(() -> new SftpServer(
                        "t",
                        SftpContainerSupport.keyuser(
                                SftpContainerSupport.encryptedPrivateKey(), "wrong-passphrase-123")))
                .isInstanceOf(SftpConnectorException.class)
                .hasMessageContaining("cannot load the private key")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("wrong-passphrase-123"));
    }

    @Test
    void aWrongPasswordFailsWithoutEchoingIt() {
        SftpServerConfig config = SftpContainerSupport.demo();
        config.setPassword("not-the-password-xyz");
        assertThatThrownBy(() -> connects(config))
                .isInstanceOf(SftpConnectorException.class)
                .hasMessageContaining("Authentication to SFTP server")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("not-the-password-xyz"));
    }

    @Test
    void aFingerprintMismatchIsRefusedBeforeAnyCredentialIsSent() {
        SftpServerConfig config = SftpContainerSupport.demo();
        config.setHostKeyFingerprint(SftpContainerSupport.foreignFingerprint());
        assertThatThrownBy(() -> connects(config))
                .isInstanceOf(SftpHostKeyException.class)
                .hasMessageContaining("does not match host-key-fingerprint")
                .hasMessageContaining(SftpContainerSupport.fingerprint())
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain(SftpContainerSupport.PASSWORD + "\""));
    }

    @Test
    void theLegacyMd5FingerprintWorks() {
        SftpServerConfig config = SftpContainerSupport.demo();
        config.setHostKeyFingerprint(SftpContainerSupport.fingerprintMd5());
        connects(config);
    }

    @Test
    void aChangedKnownHostsEntryIsRefusedEvenWhenStrictCheckingIsOff() throws Exception {
        Path changed = SftpContainerSupport.knownHostsWith(SftpContainerSupport.foreignPublicKeyLine());
        SftpServerConfig config = SftpContainerSupport.demo();
        config.setHostKeyFingerprint(null);
        config.setKnownHosts(changed.toString());
        assertThatThrownBy(() -> connects(config)).isInstanceOf(SftpHostKeyException.class);
        config.setStrictHostKeyChecking(false);
        assertThatThrownBy(() -> connects(config)).isInstanceOf(SftpHostKeyException.class);
    }

    @Test
    void anUnknownHostIsRefusedWhenStrictAndAcceptedWhenNot() throws Exception {
        Path empty = Files.createTempFile("known_hosts", "");
        empty.toFile().deleteOnExit();
        SftpServerConfig config = SftpContainerSupport.demo();
        config.setHostKeyFingerprint(null);
        config.setKnownHosts(empty.toString());
        assertThatThrownBy(() -> connects(config)).isInstanceOf(SftpHostKeyException.class);
        config.setStrictHostKeyChecking(false);
        connects(config);
    }

    @Test
    void withoutAnyVerificationAServerStartsOnlyWhenStrictCheckingIsExplicitlyOff() {
        SftpServerConfig config = SftpContainerSupport.demo();
        config.setHostKeyFingerprint(null);
        assertThatThrownBy(() -> new SftpServer("t", config)).hasMessageContaining("host key verification is on");
        config.setStrictHostKeyChecking(false);
        connects(config);
    }

    @Test
    void anUnreachableServerFailsWithItsAddress() {
        SftpServerConfig config = SftpContainerSupport.demo();
        config.setPort(1);
        assertThatThrownBy(() -> connects(config))
                .isInstanceOf(SftpConnectorException.class)
                .hasMessageContaining("Cannot connect to SFTP server 't'")
                .hasMessageContaining(":1");
    }

    @Test
    void theSettingsAreCopiedAtRegistrationSoALaterChangeHasNoEffect() {
        SftpServerConfig config = SftpContainerSupport.demo();
        try (SftpServer server = new SftpServer("t", config)) {
            // a change after validation must neither bypass it nor redirect the connection
            config.setPort(1);
            config.setHost("unreachable.invalid");
            config.setHostKeyFingerprint(null);
            config.setStrictHostKeyChecking(false);
            try (SftpSession session = server.open()) {
                assertThat(session.exists("/data")).isTrue();
            }
            assertThat(server.config().getPort()).isEqualTo(SftpContainerSupport.port());
            assertThat(server.config().getHostKeyFingerprint()).isEqualTo(SftpContainerSupport.fingerprint());
        }
    }

    @Test
    void thePublicSettingsViewHoldsNoSecretsAndCannotChangeTheServer() {
        SftpServerConfig config = SftpContainerSupport.keyuser(
                SftpContainerSupport.encryptedPrivateKey(), SftpContainerSupport.KEY_PASSPHRASE);
        config.setPassword("a-password-xyz");
        try (SftpServer server = new SftpServer("t", config)) {
            SftpServerConfig view = server.config();
            assertThat(view.getPassword()).isNull();
            assertThat(view.getPrivateKey()).isNull();
            assertThat(view.getPrivateKeyPassphrase()).isNull();
            assertThat(view.getUsername()).isEqualTo("keyuser");
            view.setPort(1);
            assertThat(server.config().getPort()).isEqualTo(SftpContainerSupport.port());
            try (SftpSession session = server.open()) {
                assertThat(session.exists("/data")).isTrue();
            }
        }
    }

    @Test
    void aPrivateKeyThatIsNeitherPemNorAFileIsRefusedWithoutEchoingIt() {
        // a PuTTY key, a headerless base64 key body and a value that is no valid path
        for (String key : new String[] {
            "PuTTY-User-Key-File-3: ssh-ed25519\nPrivate-Lines: 1\nAAAAIKeyMaterialSecret0123456789\n",
            "AAAAC3NzaC1lZDI1NTE5AAAAIKeyMaterialSecret0123456789",
            "KeyMaterialSecret0123456789\u0000"
        }) {
            SftpServerConfig config = SftpContainerSupport.keyuser(key, null);
            assertThatThrownBy(() -> new SftpServer("t", config))
                    .isInstanceOf(SftpConnectorException.class)
                    .hasMessageContaining("private-key is not a PEM key and no readable file")
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain("KeyMaterialSecret"))
                    .satisfies(e -> assertThat(String.valueOf(e.getCause())).doesNotContain("KeyMaterialSecret"));
        }
    }

    @Test
    void aMissingKeyFileNamedWithTheFilePrefixIsReportedWithItsPath() {
        SftpServerConfig config = SftpContainerSupport.keyuser("file:/nonexistent/id_ed25519", null);
        assertThatThrownBy(() -> new SftpServer("t", config))
                .isInstanceOf(SftpConnectorException.class)
                .hasMessageContaining("cannot read the private-key file '/nonexistent/id_ed25519'");
    }

    @Test
    void aSubclassOverridingAGetterIsHonoured() {
        SftpServerConfig demo = SftpContainerSupport.demo();
        // the raw password field is wrong; only the getter (a vault lookup, say) returns the right one
        SftpServerConfig config = new SftpServerConfig() {
            @Override
            public String getPassword() {
                return SftpContainerSupport.PASSWORD;
            }
        };
        config.setHost(demo.getHost());
        config.setPort(demo.getPort());
        config.setUsername(demo.getUsername());
        config.setPassword("raw-field-is-wrong-xyz");
        config.setHostKeyFingerprint(demo.getHostKeyFingerprint());
        try (SftpServer server = new SftpServer("t", config);
                SftpSession session = server.open()) {
            assertThat(session.exists("/data")).isTrue();
            assertThat(server.config().getPassword()).isNull();
        }
    }

    @Test
    void aSubclassOverridingAGetterIsHonouredByValidation() {
        SftpServerConfig config = new SftpServerConfig() {
            @Override
            public String getHost() {
                return null;
            }
        };
        config.setHost("raw-host.example");
        config.setUsername("u");
        config.setPassword("p");
        config.setStrictHostKeyChecking(false);
        assertThatThrownBy(() -> new SftpServer("t", config))
                .isInstanceOf(SftpConnectorException.class)
                .hasMessageContaining("host is required");
    }

    @Test
    void anInvalidFilePathIsWrappedAndNamesTheServer() {
        SftpServerConfig config = SftpContainerSupport.keyuser("file:/tmp/id_\u0000ed25519", null);
        assertThatThrownBy(() -> new SftpServer("t", config))
                .isInstanceOf(SftpConnectorException.class)
                .hasMessageContaining("SFTP server 't'")
                .hasMessageContaining("cannot read the private-key file");
    }

    @Test
    void aKeyWithBrokenBase64IsWrappedWithoutEchoingIt() {
        String broken = "-----BEGIN OPENSSH PRIVATE KEY-----\nKeyMaterialSecret!!!@@@###\n"
                + "-----END OPENSSH PRIVATE KEY-----\n";
        SftpServerConfig config = SftpContainerSupport.keyuser(broken, null);
        assertThatThrownBy(() -> new SftpServer("t", config))
                .isInstanceOf(SftpConnectorException.class)
                .hasMessageContaining("SFTP server 't'")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("KeyMaterialSecret"));
    }

    @Test
    void aDirectoryAsPrivateKeyIsRefusedWithOnlyTheGenericText() throws Exception {
        Path dir = Files.createTempDirectory("keydir-SecretDirName");
        dir.toFile().deleteOnExit();
        SftpServerConfig config = SftpContainerSupport.keyuser(dir.toString(), null);
        assertThatThrownBy(() -> new SftpServer("t", config))
                .isInstanceOf(SftpConnectorException.class)
                .hasMessageContaining("private-key is not a PEM key and no readable file")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("SecretDirName"))
                .satisfies(e -> assertThat(e.getCause()).isNull());
    }

    @Test
    void anUnreadableKeyFileIsRefusedWithOnlyTheGenericText() throws Exception {
        Path file = Files.createTempFile("key-SecretFileName", "");
        file.toFile().deleteOnExit();
        Files.writeString(file, SftpContainerSupport.plainPrivateKey());
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("---------"));
        // root reads any file; the assumption skips the test there
        Assumptions.assumeFalse(Files.isReadable(file), "running as a user that can read a mode 000 file");
        SftpServerConfig config = SftpContainerSupport.keyuser(file.toString(), null);
        assertThatThrownBy(() -> new SftpServer("t", config))
                .isInstanceOf(SftpConnectorException.class)
                .hasMessageContaining("private-key is not a PEM key and no readable file")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("SecretFileName"))
                .satisfies(e -> assertThat(e.getCause()).isNull());
    }
}
