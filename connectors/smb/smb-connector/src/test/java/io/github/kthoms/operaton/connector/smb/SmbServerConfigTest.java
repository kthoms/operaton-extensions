/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.smb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

class SmbServerConfigTest {

    private static SmbServerConfig valid() {
        SmbServerConfig c = new SmbServerConfig();
        c.setHost("smb.example.org");
        c.setShare("exchange");
        c.setDomain("CORP");
        c.setUsername("orders");
        c.setPassword("s3cret-pw");
        return c;
    }

    private static void rejects(Consumer<SmbServerConfig> change, String message) {
        SmbServerConfig c = valid();
        change.accept(c);
        assertThatThrownBy(() -> c.validate("partner"))
                .isInstanceOf(SmbConnectorException.class)
                .hasMessageContaining("SMB server 'partner'")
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
        rejects(c -> c.setPassword(null), "password is required");
        rejects(c -> c.setShare(null), "share is required");
        rejects(c -> c.setShare("a/b"), "plain share name");
        rejects(c -> c.setShare("a\\b"), "plain share name");
        rejects(c -> c.setMinDialect("3.2"), "min-dialect must be one of");
        rejects(c -> c.setMinDialect(null), "min-dialect must not be empty");
        rejects(c -> c.setMaxDownloadBytes(0), "max-download-bytes");
        rejects(c -> c.setMaxDownloadBytes(Long.MAX_VALUE), "max-download-bytes");
        rejects(c -> c.setMaxDownloadBytes(SmbServerConfig.MAX_DOWNLOAD_BYTES_CEILING + 1), "max-download-bytes");
        rejects(c -> c.setMaxListEntries(0), "max-list-entries");
        rejects(c -> c.setConnectTimeout(Duration.ZERO), "connect-timeout");
        rejects(c -> c.setOperationTimeout(Duration.ofSeconds(-1)), "operation-timeout");
    }

    @Test
    void smb3IsTheDefaultAndSmb2NeedsAnExplicitOptIn() {
        SmbServerConfig c = valid();
        assertThat(c.getMinDialect()).isEqualTo("3.0");
        assertThat(c.isSigningRequired()).isTrue();
        assertThat(c.isEncryptData()).isFalse();
        c.setMinDialect("2.1");
        assertThatThrownBy(() -> c.validate("partner"))
                .hasMessageContaining("min-dialect 2.1 is SMB 2")
                .hasMessageContaining("allow-smb2=true");
        c.setAllowSmb2(true);
        c.validate("partner");
        c.setEncryptData(true);
        assertThatThrownBy(() -> c.validate("partner")).hasMessageContaining("encrypt-data needs SMB 3");
        c.setMinDialect("3.1.1");
        c.validate("partner");
    }

    @Test
    void theOfferedDialectsAreTheMinimumAndEveryNewerOne() {
        assertThat(SmbDialects.parse("", "3.0", false).offered())
                .extracting(Enum::name)
                .containsExactly("SMB_3_1_1", "SMB_3_0_2", "SMB_3_0");
        assertThat(SmbDialects.parse("", "3.1.1", false).offered())
                .extracting(Enum::name)
                .containsExactly("SMB_3_1_1");
        assertThat(SmbDialects.parse("", "2.0.2", true).offered()).hasSize(5);
    }

    @Test
    void secretsNeverAppearInToString() {
        SmbServerConfig c = valid();
        assertThat(c.toString()).doesNotContain("s3cret-pw").contains("smb.example.org");
    }

    @Test
    void registryRequiresAtLeastOneServerAndAKnownDefault() {
        assertThatThrownBy(() -> new SmbServerRegistry(Map.of(), null))
                .hasMessageContaining("No SMB server configured");
        assertThatThrownBy(() -> new SmbServerRegistry(Map.of("a", valid()), "b"))
                .hasMessageContaining("default SMB server 'b' is not configured");
        try (SmbServerRegistry registry = new SmbServerRegistry(Map.of("a", valid()), null)) {
            assertThat(registry.server(null).name()).isEqualTo("a");
            assertThatThrownBy(() -> registry.server("zzz")).hasMessageContaining("Unknown SMB server 'zzz'");
        }
    }

    @Test
    void registryOutsideACommandFailsLoudly() {
        assertThatThrownBy(SmbServerRegistry::current).isInstanceOf(SmbConnectorException.class);
    }
}
