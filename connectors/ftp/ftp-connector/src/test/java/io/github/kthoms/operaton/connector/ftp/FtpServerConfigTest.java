/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.ftp.FtpServerConfig.Security;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Every setting is validated when the server is registered; secrets are never part of what is shown. */
class FtpServerConfigTest {

    private static FtpServerConfig valid() {
        FtpServerConfig config = new FtpServerConfig();
        config.setHost("ftp.example.org");
        config.setUsername("orders");
        config.setPassword("s3cret-pw-1");
        return config;
    }

    private static void rejects(Consumer<FtpServerConfig> change, String message) {
        FtpServerConfig config = valid();
        change.accept(config);
        assertThatThrownBy(() -> new FtpServer("partner", config))
                .isInstanceOf(FtpConnectorException.class)
                .hasMessageStartingWith("FTP server 'partner': ")
                .hasMessageContaining(message)
                .hasMessageNotContaining("s3cret-pw-1");
    }

    @Test
    void theDefaultsAreTheSecureOnes() {
        FtpServerConfig config = valid();
        assertThat(config.getSecurity()).isEqualTo(Security.EXPLICIT_TLS);
        assertThat(config.isVerifyHostname()).isTrue();
        assertThat(config.isAllowPlainFtp()).isFalse();
        assertThat(config.isPassiveMode()).isTrue();
        assertThat(config.isMlsd()).isTrue();
        assertThat(config.getTrustStoreType()).isEqualTo("PKCS12");
        assertThat(config.getControlEncoding()).isEqualTo("UTF-8");
        assertThat(config.getMaxDownloadBytes()).isEqualTo(10L * 1024 * 1024);
        assertThat(config.getMaxListEntries()).isEqualTo(10_000);
        assertThat(config.getMaxDirectoryEntries()).isEqualTo(100_000);
        // a valid default configuration is accepted (no connection is made)
        new FtpServer("partner", config).close();
    }

    @Test
    void tlsProtocolsDefaultToBothCurrentVersionsAndOnlyThoseAreAccepted() {
        assertThat(valid().tlsProtocolNames()).containsExactly("TLSv1.3", "TLSv1.2");
        FtpServerConfig config = valid();
        config.setTlsProtocols(" TLSv1.2 ");
        assertThat(config.tlsProtocolNames()).containsExactly("TLSv1.2");
        rejects(c -> c.setTlsProtocols("TLSv1.1"), "tls-protocols must list TLSv1.3 and/or TLSv1.2");
        rejects(c -> c.setTlsProtocols("TLSv1.2,SSLv3"), "contains 'SSLv3'");
        rejects(c -> c.setTlsProtocols(""), "tls-protocols must not be blank");
    }

    @Test
    void theCallTimeoutIsCheckedAgainstTheOperationTimeoutAndTheCeiling() {
        assertThat(valid().getCallTimeout()).isEqualTo(Duration.ofMinutes(10));
        rejects(c -> c.setCallTimeout(null), "call-timeout must be a positive duration");
        rejects(c -> c.setCallTimeout(Duration.ZERO), "call-timeout must be a positive duration");
        rejects(
                c -> {
                    c.setOperationTimeout(Duration.ofMinutes(5));
                    c.setCallTimeout(Duration.ofMinutes(1));
                },
                "call-timeout must be at least operation-timeout and at most PT24H");
        rejects(c -> c.setCallTimeout(Duration.ofHours(25)), "call-timeout must be at least operation-timeout");
        FtpServerConfig config = valid();
        config.setCallTimeout(Duration.ofMinutes(60));
        assertThat(config.copy().getCallTimeout()).isEqualTo(Duration.ofMinutes(60));
    }

    @Test
    void thePortDefaultsToTheProtocolsPort() {
        FtpServerConfig config = valid();
        assertThat(config.effectivePort()).isEqualTo(21);
        config.setSecurity(Security.IMPLICIT_TLS);
        assertThat(config.effectivePort()).isEqualTo(990);
        config.setPort(2121);
        assertThat(config.effectivePort()).isEqualTo(2121);
    }

    @Test
    void requiredSettingsAreChecked() {
        rejects(c -> c.setHost(" "), "host is required");
        rejects(c -> c.setUsername(null), "username is required");
        rejects(c -> c.setPassword(""), "password is required");
        rejects(c -> c.setSecurity(null), "security must be");
        rejects(c -> c.setPort(-1), "port must be between 1 and 65535");
        rejects(c -> c.setPort(65536), "port must be between 1 and 65535");
    }

    @Test
    void plainFtpNeedsTheExplicitPermissionAndTlsSettingsDoNotApplyToIt() {
        rejects(c -> c.setSecurity(Security.NONE), "set allow-plain-ftp=true");
        rejects(
                c -> {
                    c.setSecurity(Security.NONE);
                    c.setAllowPlainFtp(true);
                    c.setVerifyHostname(false);
                },
                "have no effect with security NONE");
        FtpServerConfig plain = valid();
        plain.setSecurity(Security.NONE);
        plain.setAllowPlainFtp(true);
        new FtpServer("partner", plain).close();
    }

    @Test
    void aLeftoverAllowPlainFtpWithTlsIsNoticed() {
        rejects(c -> c.setAllowPlainFtp(true), "allow-plain-ftp is set but security is EXPLICIT_TLS");
    }

    @Test
    void trustStoreSettingsAreChecked(@TempDir Path dir) throws Exception {
        rejects(c -> c.setTrustStorePassword("x"), "trust-store-password requires trust-store");
        rejects(c -> c.setTrustStore(dir.resolve("missing.p12").toString()), "does not exist or is not readable");
        Path file = Files.createFile(dir.resolve("trust.p12"));
        rejects(
                c -> {
                    c.setTrustStore(file.toString());
                    c.setTrustStoreType("PEM");
                },
                "trust-store-type must be PKCS12 or JKS");
    }

    @Test
    void limitsAndEncodingsAreChecked() {
        rejects(c -> c.setControlEncoding("no-such-charset"), "control-encoding 'no-such-charset'");
        rejects(c -> c.setServerTimeZone("Mars/Olympus"), "server-time-zone 'Mars/Olympus' is not a time zone id");
        rejects(c -> c.setMaxDownloadBytes(0), "max-download-bytes must be between 1 and");
        rejects(c -> c.setMaxDownloadBytes(FtpServerConfig.MAX_DOWNLOAD_BYTES_CEILING + 1), "max-download-bytes");
        rejects(c -> c.setMaxListEntries(0), "max-list-entries must be positive");
        rejects(c -> c.setMaxDirectoryEntries(0), "max-directory-entries must be positive");
        rejects(c -> c.setConnectTimeout(Duration.ZERO), "connect-timeout must be a positive duration");
        rejects(c -> c.setOperationTimeout(Duration.ofSeconds(-1)), "operation-timeout must be a positive duration");
        rejects(c -> c.setOperationTimeout(null), "operation-timeout must be a positive duration");
    }

    @Test
    void secretsAreNeverShown() {
        FtpServerConfig config = valid();
        config.setTrustStorePassword("trust-secret-2");
        assertThat(config.toString()).doesNotContain("s3cret-pw-1").doesNotContain("trust-secret-2");
        FtpServerConfig publicView = new FtpServer("partner", withPlainAllowed(config)).config();
        assertThat(publicView.getPassword()).isNull();
        assertThat(publicView.getTrustStorePassword()).isNull();
        assertThat(publicView.getHost()).isEqualTo("ftp.example.org");
        assertThat(publicView.toString()).doesNotContain("s3cret-pw-1");
    }

    private static FtpServerConfig withPlainAllowed(FtpServerConfig config) {
        config.setTrustStorePassword(null);
        return config;
    }

    @Test
    void aChangeAfterRegistrationHasNoEffectAndASubclassGetterIsHonouredOnce() {
        int[] lookups = {0};
        FtpServerConfig config = new FtpServerConfig() {
            @Override
            public String getPassword() {
                lookups[0]++;
                return "from-the-vault";
            }
        };
        config.setHost("ftp.example.org");
        config.setUsername("orders");
        FtpServer server = new FtpServer("partner", config);
        config.setHost("changed.example.org");
        assertThat(server.settings().getHost()).isEqualTo("ftp.example.org");
        assertThat(server.settings().getPassword()).isEqualTo("from-the-vault");
        assertThat(lookups[0]).isEqualTo(1);
        // the public view does not call the secret getter
        server.config();
        assertThat(lookups[0]).isEqualTo(1);
    }
}
