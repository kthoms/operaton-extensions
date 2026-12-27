/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Path;
import org.apache.commons.net.ftp.FTPReply;
import org.apache.commons.net.ftp.FTPSClient;
import org.apache.commons.net.util.TrustManagerUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Every file operation against a real vsftpd that accepts only explicit FTPS (logins and data connections must be
 * protected) and requires that a data connection resumes the TLS session of the control connection
 * ({@code require_ssl_reuse=YES}, vsftpd's default). The certificate is self-signed and trusted through the
 * connector's trust store; the host name is verified.
 */
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class VsftpdTlsIT extends AbstractFtpSessionTest {

    static final Path DIRECTORY;
    static final TestCertificates.Pki PKI;

    static {
        try {
            DIRECTORY = VsftpdContainer.newDirectory();
            PKI = TestCertificates.create(DIRECTORY, "vsftpd", "localhost", "dns:localhost,ip:127.0.0.1");
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException("Cannot create the test certificate", e);
        }
    }

    @Container
    static final VsftpdContainer VSFTPD = tls();

    private static VsftpdContainer tls() {
        try {
            return new VsftpdContainer(true, PKI, 21150);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot configure the FTP container", e);
        }
    }

    @Override
    FtpServerConfig config() {
        return VSFTPD.connectorConfig(PKI.trustStore());
    }

    @Test
    void plainFtpAgainstAServerThatRequiresTlsFailsLoudlyBeforeTheFileIsTouched() {
        FtpServerConfig plain = config();
        plain.setSecurity(FtpServerConfig.Security.NONE);
        plain.setAllowPlainFtp(true);
        plain.setTrustStore(null);
        try (FtpServer server = new FtpServer("plain-on-tls", plain)) {
            assertThatThrownBy(server::open)
                    .isInstanceOf(FtpConnectorException.class)
                    .hasMessageContaining("Authentication to FTP server 'plain-on-tls'")
                    .hasMessageContaining("reply 530");
        }
    }

    @Test
    void aCertificateThatTheTrustStoreDoesNotContainIsRefused() {
        FtpServerConfig untrusted = config();
        untrusted.setTrustStore(null); // the JVM's trust store does not know the self-signed certificate
        untrusted.setTrustStorePassword(null);
        try (FtpServer server = new FtpServer("untrusted", untrusted)) {
            assertThatThrownBy(server::open)
                    .isInstanceOf(FtpTlsException.class)
                    .hasMessageContaining("before the user name was sent");
        }
    }

    @Test
    void theServerRequiresTheSessionOfTheControlConnectionOnDataConnections() throws Exception {
        // the premise of TlsSessionReuse: a client that does not resume the session cannot use this server (Commons
        // Net's own FTPS client, trusting the same certificate)
        FTPSClient raw = new FTPSClient("TLS", false);
        raw.setTrustManager(TrustManagerUtils.getValidateServerCertificateTrustManager());
        raw.setEnabledProtocols(new String[] {"TLSv1.2"});
        raw.setConnectTimeout(20_000);
        raw.setDefaultTimeout(20_000);
        raw.setDataTimeout(java.time.Duration.ofSeconds(20));
        try {
            raw.connect(VSFTPD.getHost(), VSFTPD.getMappedPort(21));
            assertThat(FTPReply.isPositiveCompletion(raw.getReplyCode())).isTrue();
            raw.execPBSZ(0);
            raw.execPROT("P");
            assertThat(raw.login(VsftpdContainer.USER, VsftpdContainer.PASSWORD))
                    .isTrue();
            raw.enterLocalPassiveMode();
            // vsftpd refuses the data connection of a client that does not reuse the session: no listing, or an error
            boolean listed;
            try {
                listed = raw.listNames("/") != null && raw.getReplyCode() == FTPReply.CLOSING_DATA_CONNECTION;
            } catch (IOException e) {
                listed = false;
            }
            assertThat(listed)
                    .as("a data connection without TLS session reuse is refused")
                    .isFalse();
        } finally {
            if (raw.isConnected()) {
                raw.disconnect();
            }
        }
    }

    @Test
    void theConnectorResumesTheControlSessionOnEveryDataConnection() {
        try (FtpServer server = new FtpServer("tls", config());
                FtpSession s = server.open()) {
            String dir = dir();
            // each of these opens a data connection; the server refuses one that does not resume the session
            s.put(dir + "/a.txt", bytes("one"), true, true, true);
            assertThat(new String(s.get(dir + "/a.txt", 100, false).content())).isEqualTo("one");
            assertThat(names(s, dir)).containsExactly("a.txt");
            s.put(dir + "/b.txt", bytes("two"), false, true, true);
            assertThat(names(s, dir)).containsExactly("a.txt", "b.txt");
        }
    }
}
