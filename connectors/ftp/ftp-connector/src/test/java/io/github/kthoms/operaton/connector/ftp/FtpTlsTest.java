/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.ftp.FtpServerConfig.Security;
import io.github.kthoms.operaton.connector.ftp.FtpSession.ListOptions;
import io.github.kthoms.operaton.connector.ftp.TestCertificates.Pki;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;

/**
 * FTPS against an embedded Apache MINA FtpServer with certificates generated for the test: explicit and implicit TLS,
 * certificate and host name verification, and the proof that a rejected server never sees a user name.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FtpTlsTest {

    @TempDir
    static Path dir;

    Pki good;
    Pki foreign;
    Pki otherHost;

    @BeforeAll
    void certificates() throws Exception {
        good = TestCertificates.create(dir, "good", "localhost", "dns:localhost,ip:127.0.0.1");
        foreign = TestCertificates.create(dir, "foreign", "localhost", "dns:localhost,ip:127.0.0.1");
        otherHost = TestCertificates.create(dir, "other", "other.example", "dns:other.example");
    }

    private static FtpServerConfig trusting(FtpTestServer server, Pki pki) {
        FtpServerConfig config = server.config();
        config.setTrustStore(pki.trustStore().toString());
        config.setTrustStorePassword(TestCertificates.PASSWORD);
        return config;
    }

    private static void roundTrip(FtpServerConfig config) {
        try (FtpServer server = new FtpServer("tls", config);
                FtpSession s = server.open()) {
            s.put("/data/hello.txt", "encrypted".getBytes(StandardCharsets.UTF_8), false, true, true);
            assertThat(new String(s.get("/data/hello.txt", 100, false).content(), StandardCharsets.UTF_8))
                    .isEqualTo("encrypted");
            assertThat(s.list("/data", ListOptions.filesIn(10)).entries()).hasSize(1);
        }
    }

    private static void assertNoCredentialWasSent(FtpTestServer server) {
        assertThat(server.commands()).as("the server saw no login").doesNotContain("USER", "PASS");
    }

    @Test
    void explicitTlsUpgradesBeforeTheUserNameAndEncryptsTheData(@TempDir Path root) throws Exception {
        try (FtpTestServer ftp = FtpTestServer.tls(root, FtpTestServer.Mode.EXPLICIT, good.keyStore())) {
            roundTrip(trusting(ftp, good));
            List<String> commands = ftp.commands();
            assertThat(commands).contains("AUTH", "PBSZ", "PROT", "USER", "PASS");
            assertThat(commands.indexOf("AUTH")).isLessThan(commands.indexOf("USER"));
            assertThat(commands.indexOf("PROT")).isLessThan(commands.indexOf("STOR"));
            assertThat(root.resolve("data/hello.txt")).hasContent("encrypted");
        }
    }

    @Test
    void implicitTlsWorksWithoutAuthTls(@TempDir Path root) throws Exception {
        try (FtpTestServer ftp = FtpTestServer.tls(root, FtpTestServer.Mode.IMPLICIT, good.keyStore())) {
            roundTrip(trusting(ftp, good));
            assertThat(ftp.commands()).doesNotContain("AUTH").contains("PROT", "USER");
        }
    }

    @Test
    void aCertificateThatTheTrustStoreDoesNotContainIsRefusedBeforeAnyCredential(@TempDir Path root) throws Exception {
        try (FtpTestServer ftp = FtpTestServer.tls(root, FtpTestServer.Mode.EXPLICIT, good.keyStore())) {
            FtpServerConfig config = trusting(ftp, foreign);
            try (FtpServer server = new FtpServer("tls", config)) {
                assertThatThrownBy(server::open)
                        .isInstanceOf(FtpTlsException.class)
                        .hasMessageContaining("TLS handshake with FTP server 'tls'")
                        .hasMessageContaining("not trusted by the configured trust-store")
                        .hasMessageContaining("before the user name was sent")
                        .hasMessageNotContaining(FtpTestServer.PASSWORD);
            }
            assertNoCredentialWasSent(ftp);
        }
    }

    @Test
    void withoutATrustStoreTheJvmTrustStoreDecidesAndASelfSignedCertificateFails(@TempDir Path root) throws Exception {
        try (FtpTestServer ftp = FtpTestServer.tls(root, FtpTestServer.Mode.IMPLICIT, good.keyStore())) {
            try (FtpServer server = new FtpServer("tls", ftp.config())) {
                assertThatThrownBy(server::open)
                        .isInstanceOf(FtpTlsException.class)
                        .hasMessageContaining("not trusted by the JVM trust store");
            }
            assertNoCredentialWasSent(ftp);
        }
    }

    @Test
    void aCertificateForAnotherHostIsRefusedUnlessHostNameVerificationIsOff(@TempDir Path root) throws Exception {
        try (FtpTestServer ftp = FtpTestServer.tls(root, FtpTestServer.Mode.EXPLICIT, otherHost.keyStore())) {
            FtpServerConfig config = trusting(ftp, otherHost);
            try (FtpServer server = new FtpServer("tls", config)) {
                assertThatThrownBy(server::open)
                        .isInstanceOf(FtpTlsException.class)
                        .hasMessageContaining("is not valid for the host '127.0.0.1'");
            }
            assertNoCredentialWasSent(ftp);

            config.setVerifyHostname(false);
            roundTrip(config);
            assertThat(ftp.commands()).contains("USER");
        }
    }

    @Test
    void aServerWithoutTlsIsNeverUsedInClearText(@TempDir Path root) throws Exception {
        try (FtpTestServer ftp = FtpTestServer.plain(root)) {
            FtpServerConfig explicit = ftp.config();
            explicit.setAllowPlainFtp(false);
            explicit.setSecurity(Security.EXPLICIT_TLS);
            try (FtpServer server = new FtpServer("plain", explicit)) {
                assertThatThrownBy(server::open)
                        .isInstanceOf(FtpTlsException.class)
                        .hasMessageContaining("AUTH TLS");
            }
            FtpServerConfig implicit = ftp.config();
            implicit.setAllowPlainFtp(false);
            implicit.setSecurity(Security.IMPLICIT_TLS);
            try (FtpServer server = new FtpServer("plain", implicit)) {
                assertThatThrownBy(server::open)
                        .isInstanceOf(FtpTlsException.class)
                        .hasMessageContaining("implicit TLS");
            }
            assertNoCredentialWasSent(ftp);
        }
    }

    @Test
    void aWrongTrustStorePasswordStopsTheStartupWithoutEchoingIt() {
        FtpServerConfig config = new FtpServerConfig();
        config.setHost("127.0.0.1");
        config.setUsername("u");
        config.setPassword("pw");
        config.setTrustStore(good.trustStore().toString());
        config.setTrustStorePassword("not-the-password-xyz");
        assertThatThrownBy(() -> new FtpServer("tls", config))
                .isInstanceOf(FtpConnectorException.class)
                .hasMessageContaining("cannot load the trust-store")
                .hasMessageNotContaining("not-the-password-xyz");
    }

    @Test
    void aTrustStoreThatIsNotAKeyStoreStopsTheStartup() throws Exception {
        Path garbage = Files.writeString(dir.resolve("garbage.p12"), "this is not a key store");
        FtpServerConfig config = new FtpServerConfig();
        config.setHost("127.0.0.1");
        config.setUsername("u");
        config.setPassword("pw");
        config.setTrustStore(garbage.toString());
        assertThatThrownBy(() -> new FtpServer("tls", config))
                .isInstanceOf(FtpConnectorException.class)
                .hasMessageContaining("cannot load the trust-store");
    }
}
