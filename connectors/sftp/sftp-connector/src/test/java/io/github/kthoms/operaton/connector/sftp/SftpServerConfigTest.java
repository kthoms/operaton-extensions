/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sftp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

class SftpServerConfigTest {

    private static SftpServerConfig valid() {
        SftpServerConfig c = new SftpServerConfig();
        c.setHost("sftp.example.org");
        c.setUsername("orders");
        c.setPassword("s3cret-pw");
        c.setHostKeyFingerprint("SHA256:nFc1IDLkUNJYCtbPpd3+B5bJY7u/7b1IeVn6MSpf6aU");
        return c;
    }

    private static void rejects(Consumer<SftpServerConfig> change, String message) {
        SftpServerConfig c = valid();
        change.accept(c);
        assertThatThrownBy(() -> c.validate("partner"))
                .isInstanceOf(SftpConnectorException.class)
                .hasMessageContaining("SFTP server 'partner'")
                .hasMessageContaining(message);
    }

    @Test
    void acceptsAValidConfiguration() {
        valid().validate("partner");
    }

    @Test
    void rejectsInvalidSettings() {
        rejects(c -> c.setHost(" "), "host is required");
        rejects(c -> c.setUsername(null), "username is required");
        rejects(c -> c.setPort(70000), "port must be between");
        rejects(c -> c.setPassword(null), "set password or private-key");
        rejects(c -> c.setPrivateKeyPassphrase("x"), "requires private-key");
        rejects(c -> c.setKnownHosts("/nonexistent/known_hosts"), "mutually exclusive");
        rejects(c -> c.setHostKeyFingerprint("SHA256:short"), "host-key-fingerprint must look like");
        rejects(c -> c.setMaxDownloadBytes(0), "max-download-bytes");
        rejects(c -> c.setMaxDownloadBytes(Long.MAX_VALUE), "max-download-bytes");
        rejects(c -> c.setMaxDownloadBytes(SftpServerConfig.MAX_DOWNLOAD_BYTES_CEILING + 1), "max-download-bytes");
        rejects(c -> c.setMaxListEntries(0), "max-list-entries");
        rejects(c -> c.setConnectTimeout(Duration.ZERO), "connect-timeout");
        rejects(c -> c.setOperationTimeout(Duration.ofSeconds(-1)), "operation-timeout");
    }

    @Test
    void hostKeyVerificationNeedsATrustAnchorUnlessSwitchedOff() {
        SftpServerConfig c = valid();
        c.setHostKeyFingerprint(null);
        assertThatThrownBy(() -> c.validate("partner"))
                .hasMessageContaining("host key verification is on")
                .hasMessageContaining("known-hosts");
        c.setStrictHostKeyChecking(false);
        c.validate("partner");
    }

    @Test
    void refusesAMissingKnownHostsFile() {
        SftpServerConfig c = valid();
        c.setHostKeyFingerprint(null);
        c.setKnownHosts("/nonexistent/known_hosts");
        assertThatThrownBy(() -> c.validate("partner")).hasMessageContaining("does not exist or is not readable");
    }

    @Test
    void secretsNeverAppearInToString() {
        SftpServerConfig c = valid();
        c.setPrivateKey("-----BEGIN OPENSSH PRIVATE KEY-----\nSECRETKEYMATERIAL");
        c.setPrivateKeyPassphrase("hunter2");
        assertThat(c.toString())
                .doesNotContain("s3cret-pw", "hunter2", "SECRETKEYMATERIAL")
                .contains("sftp.example.org");
    }

    @Test
    void registryRequiresAtLeastOneServerAndAKnownDefault() {
        assertThatThrownBy(() -> new SftpServerRegistry(Map.of(), null))
                .hasMessageContaining("No SFTP server configured");
        assertThatThrownBy(() -> new SftpServerRegistry(Map.of("a", valid()), "b"))
                .hasMessageContaining("default SFTP server 'b' is not configured");
        try (SftpServerRegistry registry = new SftpServerRegistry(Map.of("a", valid()), null)) {
            assertThat(registry.server(null).name()).isEqualTo("a");
            assertThatThrownBy(() -> registry.server("zzz")).hasMessageContaining("Unknown SFTP server 'zzz'");
        }
    }

    @Test
    void registryOutsideACommandFailsLoudly() {
        assertThatThrownBy(SftpServerRegistry::current).isInstanceOf(SftpConnectorException.class);
    }
}
