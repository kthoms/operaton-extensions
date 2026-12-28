/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;

/**
 * A real FTP server, vsftpd 3.0.5, in a container: the pinned image {@value #IMAGE} (Alpine, linux/amd64 and
 * linux/arm64). Passive mode needs the data ports to be reachable under the same number inside and outside the
 * container, because the server announces its own port number in the {@code PASV} reply: a fixed range is published
 * one to one, and the server advertises {@code 127.0.0.1} (the connector ignores the address of a {@code PASV} reply
 * and uses the host of the control connection, so what matters is that the ports match).
 *
 * <p>The server does not offer {@code MLSD}: its listings are {@code LIST}. With TLS it keeps vsftpd's default
 * {@code require_ssl_reuse=YES}: a data connection whose TLS session is not the control connection's is refused.
 */
final class VsftpdContainer extends GenericContainer<VsftpdContainer> {

    static final String IMAGE = "garethflowers/ftp-server:0.10.0";
    static final int PASSIVE_PORTS = 40;
    static final String USER = "demo";
    static final String PASSWORD = "demo-secret-9f3";

    private final boolean tls;

    /**
     * @param tls explicit FTPS only (logins and data connections must be protected); otherwise plain FTP
     * @param pki the key material of the server when {@code tls}
     * @param passiveFrom the first of the passive data ports (forty of them: the tests run connections in parallel), published to the same host ports
     */
    VsftpdContainer(boolean tls, TestCertificates.Pki pki, int passiveFrom) throws IOException {
        super(IMAGE);
        this.tls = tls;
        int passiveTo = passiveFrom + PASSIVE_PORTS - 1;
        withEnv("FTP_USER", USER);
        withEnv("FTP_PASS", PASSWORD);
        withCopyToContainer(Transferable.of(config(tls, passiveFrom, passiveTo)), "/etc/vsftpd-test.conf");
        if (tls) {
            // as bytes, so that the files belong to root in the container: vsftpd dies silently on key material that
            // belongs to another user (a copied host file keeps the uid of the host user)
            withCopyToContainer(Transferable.of(Files.readAllBytes(pki.certificatePem()), 0644), "/certs/cert.pem");
            withCopyToContainer(Transferable.of(Files.readAllBytes(pki.privateKeyPem()), 0600), "/certs/key.pem");
        }
        // the image's entrypoint creates the user, then runs the command: vsftpd with our configuration
        withCommand("/usr/sbin/vsftpd", "/etc/vsftpd-test.conf");
        // vsftpd forks a process per connection and must not be process 1 of the container: as PID 1 it does not
        // survive parallel connections (the image's own entrypoint keeps it a child of its shell)
        withCreateContainerCmdModifier(command -> command.getHostConfig().withInit(true));
        withExposedPorts(21);
        List<String> bindings = new ArrayList<>();
        for (int port = passiveFrom; port <= passiveTo; port++) {
            bindings.add(port + ":" + port);
        }
        setPortBindings(bindings);
        waitingFor(Wait.forListeningPort().withStartupTimeout(Duration.ofMinutes(2)));
    }

    static String config(boolean tls, int passiveFrom, int passiveTo) {
        // the image's own configuration (/etc/vsftpd.conf of the image), with the passive port range and address of
        // the test: a leaner configuration made vsftpd die under parallel connections
        StringBuilder conf = new StringBuilder()
                .append("background=NO\nlisten_ipv6=NO\nlisten=YES\nsession_support=NO\nanonymous_enable=NO\n")
                .append("ftpd_banner=FTP Server\nlocal_enable=YES\nallow_writeable_chroot=YES\n")
                .append("chroot_local_user=YES\nguest_enable=NO\nlocal_umask=022\npasswd_chroot_enable=YES\n")
                .append("use_localtime=YES\ndirlist_enable=YES\ndirmessage_enable=NO\nhide_ids=YES\n")
                .append("write_enable=YES\ndual_log_enable=YES\nlog_ftp_protocol=YES\nxferlog_enable=YES\n")
                .append("connect_from_port_20=NO\nftp_data_port=20\nmax_clients=0\nmax_per_ip=0\n")
                .append("pasv_address=127.0.0.1\npasv_addr_resolve=YES\npasv_promiscuous=YES\npasv_enable=YES\n")
                .append("pasv_min_port=" + passiveFrom + "\npasv_max_port=" + passiveTo + "\n")
                .append("port_enable=YES\nseccomp_sandbox=NO\n");
        if (tls) {
            conf.append("ssl_enable=YES\nallow_anon_ssl=NO\n")
                    .append("force_local_logins_ssl=YES\nforce_local_data_ssl=YES\n")
                    .append("ssl_sslv2=NO\nssl_sslv3=NO\nssl_tlsv1=NO\n")
                    .append("require_ssl_reuse=YES\n")
                    .append("rsa_cert_file=/certs/cert.pem\nrsa_private_key_file=/certs/key.pem\n");
        }
        return conf.toString();
    }

    /** The connector's settings for this server: plain FTP, or explicit FTPS trusting {@code trustStore}. */
    FtpServerConfig connectorConfig(Path trustStore) {
        FtpServerConfig config = new FtpServerConfig();
        config.setHost(getHost());
        config.setPort(getMappedPort(21));
        config.setUsername(USER);
        config.setPassword(PASSWORD);
        if (tls) {
            config.setSecurity(FtpServerConfig.Security.EXPLICIT_TLS);
            config.setTrustStore(trustStore.toString());
            config.setTrustStorePassword(TestCertificates.PASSWORD);
            // vsftpd 3.0.5 resumes TLS 1.2 sessions by id; with TLS 1.3 the JDK uses every ticket once
            config.setTlsProtocols("TLSv1.2");
        } else {
            config.setSecurity(FtpServerConfig.Security.NONE);
            config.setAllowPlainFtp(true);
        }
        config.setConnectTimeout(Duration.ofSeconds(20));
        config.setOperationTimeout(Duration.ofSeconds(60));
        config.setMaxDownloadBytes(64L * 1024 * 1024);
        return config;
    }

    static Path newDirectory() throws IOException {
        return Files.createTempDirectory("vsftpd-it");
    }
}
