/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sftp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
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
}
