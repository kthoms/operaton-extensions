/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp.example;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Prepares what the partner's stand-in FTPS server (a vsftpd container, see {@code compose.yaml}) needs: a throwaway
 * certificate with its private key in PEM format, a trust store for the connector, a vsftpd configuration and the
 * folders of the partner. Nothing secret is checked in: the key is generated here, with the JDK's own
 * {@code keytool}, into {@code target/demo-ftps}.
 *
 * <p>Run it once before {@code docker compose up}, from {@code connectors/ftp}: {@code java -cp
 * example/target/classes io.github.kthoms.operaton.connector.ftp.example.DemoSetup} (writes {@code
 * example/target/demo-ftps}; an argument names another directory).
 */
public final class DemoSetup {

    /** The partner's login on the stand-in server. */
    public static final String USER = "partner";

    public static final String PASSWORD = "partner-demo-pw";

    /** Password of the key store and the trust store. */
    public static final String STORE_PASSWORD = "partner-demo-pw";

    /** The folders of the partner, below its home directory. */
    public static final List<String> FOLDERS = List.of("inbox", "archive", "rejected", "reports");

    private DemoSetup() {}

    /** What {@link #prepare} wrote. */
    public record Prepared(Path certificate, Path privateKey, Path trustStore, Path config, Path files) {}

    public static void main(String[] args) throws Exception {
        // from the extension's root (connectors/ftp) the example's folder is example/, from inside it the current one
        Path directory = Path.of(
                args.length > 0
                        ? args[0]
                        : Files.isDirectory(Path.of("example")) ? "example/target/demo-ftps" : "target/demo-ftps");
        Prepared written = prepare(directory, 21300, 21309);
        System.out.println("Prepared " + written.certificate().getParent().toAbsolutePath()
                + ": now run 'docker compose -f example/compose.yaml up -d --wait' from connectors/ftp");
    }

    /**
     * Writes certificate, key, trust store, {@code vsftpd.conf} and the empty folders below {@code directory}.
     *
     * @param passiveFrom first port of the passive data connections of the server
     * @param passiveTo last port of the passive data connections of the server
     */
    public static Prepared prepare(Path directory, int passiveFrom, int passiveTo)
            throws IOException, InterruptedException, GeneralSecurityException {
        Files.createDirectories(directory);
        Path keyStore = directory.resolve("server.p12");
        Path trustStore = directory.resolve("trust.p12");
        Path certificate = directory.resolve("cert.pem");
        Path privateKey = directory.resolve("key.pem");
        for (Path stale : List.of(keyStore, trustStore, certificate, privateKey)) {
            Files.deleteIfExists(stale);
        }
        keytool(
                "-genkeypair",
                "-alias",
                "partner",
                "-keyalg",
                "RSA",
                "-keysize",
                "2048",
                "-validity",
                "30",
                "-dname",
                "CN=localhost",
                "-ext",
                "san=dns:localhost,ip:127.0.0.1",
                "-storetype",
                "PKCS12",
                "-keystore",
                keyStore.toString(),
                "-storepass",
                STORE_PASSWORD,
                "-keypass",
                STORE_PASSWORD);
        keytool(
                "-exportcert",
                "-rfc",
                "-alias",
                "partner",
                "-keystore",
                keyStore.toString(),
                "-storepass",
                STORE_PASSWORD,
                "-file",
                certificate.toString());
        keytool(
                "-importcert",
                "-noprompt",
                "-alias",
                "partner",
                "-file",
                certificate.toString(),
                "-storetype",
                "PKCS12",
                "-keystore",
                trustStore.toString(),
                "-storepass",
                STORE_PASSWORD);

        KeyStore store = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(keyStore)) {
            store.load(in, STORE_PASSWORD.toCharArray());
        }
        String pem = "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                        .encodeToString(store.getKey("partner", STORE_PASSWORD.toCharArray())
                                .getEncoded())
                + "\n-----END PRIVATE KEY-----\n";
        // created for the owner only from the start, then written: vsftpd starts as root in the container and reads
        // the mounted key whoever owns it
        Files.createFile(
                privateKey, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        Files.writeString(privateKey, pem);
        Files.setPosixFilePermissions(keyStore, PosixFilePermissions.fromString("rw-------"));

        Path config = directory.resolve("vsftpd.conf");
        Files.writeString(config, vsftpdConfig(passiveFrom, passiveTo));

        // The partner's home directory is mounted into the container, where the FTP user (a different uid than the
        // owner on the host) must write to it: the folders are open for everyone, which is why this is a demo
        // directory below target/ and never a place for real data.
        Path files = directory.resolve("files");
        Files.createDirectories(files);
        for (String folder : FOLDERS) {
            Path path = Files.createDirectories(files.resolve(folder));
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rwxrwxrwx"));
        }
        Files.setPosixFilePermissions(files, PosixFilePermissions.fromString("rwxrwxrwx"));
        return new Prepared(certificate, privateKey, trustStore, config, files);
    }

    /**
     * The configuration of the stand-in server: the one of the image (chrooted local users, passive mode) plus
     * explicit FTPS that is required for logins and data connections, TLS 1.2 and the session reuse that vsftpd
     * demands from the data connections. The server advertises {@code 127.0.0.1} for passive data connections.
     */
    static String vsftpdConfig(int passiveFrom, int passiveTo) {
        return """
                background=NO
                listen_ipv6=NO
                listen=YES
                session_support=NO
                anonymous_enable=NO
                ftpd_banner=Order partner FTPS demo server
                local_enable=YES
                allow_writeable_chroot=YES
                chroot_local_user=YES
                guest_enable=NO
                local_umask=022
                passwd_chroot_enable=YES
                use_localtime=YES
                dirlist_enable=YES
                dirmessage_enable=NO
                hide_ids=YES
                write_enable=YES
                dual_log_enable=YES
                log_ftp_protocol=YES
                xferlog_enable=YES
                connect_from_port_20=NO
                ftp_data_port=20
                max_clients=0
                max_per_ip=0
                pasv_address=127.0.0.1
                pasv_addr_resolve=YES
                pasv_promiscuous=YES
                pasv_enable=YES
                pasv_min_port=%d
                pasv_max_port=%d
                port_enable=YES
                seccomp_sandbox=NO
                ssl_enable=YES
                allow_anon_ssl=NO
                force_local_logins_ssl=YES
                force_local_data_ssl=YES
                ssl_sslv2=NO
                ssl_sslv3=NO
                ssl_tlsv1=NO
                require_ssl_reuse=YES
                rsa_cert_file=/certs/cert.pem
                rsa_private_key_file=/certs/key.pem
                """.formatted(passiveFrom, passiveTo);
    }

    private static void keytool(String... arguments) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "keytool").toString());
        command.addAll(List.of(arguments));
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (!process.waitFor(60, TimeUnit.SECONDS) || process.exitValue() != 0) {
            throw new IllegalStateException("keytool " + arguments[0] + " failed: " + output);
        }
    }
}
