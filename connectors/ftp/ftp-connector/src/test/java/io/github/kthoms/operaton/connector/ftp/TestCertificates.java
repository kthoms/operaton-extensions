/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Generates a self-signed test certificate with the JDK's own {@code keytool}: a key store for the server and a
 * trust store with the certificate for the client. Nothing is checked in.
 */
public final class TestCertificates {

    public static final String PASSWORD = "changeit";

    private TestCertificates() {}

    /**
     * @param keyStore the server's PKCS12 key store (private key and certificate)
     * @param trustStore a PKCS12 trust store that trusts exactly this certificate
     * @param certificatePem the certificate in PEM format, for servers that read PEM files
     * @param privateKeyPem the private key in PKCS#8 PEM format
     */
    public record Pki(Path keyStore, Path trustStore, Path certificatePem, Path privateKeyPem) {}

    /** A certificate for {@code CN=commonName} that is valid for the DNS names and IP addresses in {@code san}. */
    public static Pki create(Path directory, String name, String commonName, String san)
            throws IOException, InterruptedException {
        Path keyStore = directory.resolve(name + "-server.p12");
        Path trustStore = directory.resolve(name + "-trust.p12");
        Path certificate = directory.resolve(name + ".pem");
        keytool(
                "-genkeypair",
                "-alias",
                "ftp",
                "-keyalg",
                "RSA",
                "-keysize",
                "2048",
                "-validity",
                "30",
                "-dname",
                "CN=" + commonName,
                "-ext",
                "san=" + san,
                "-storetype",
                "PKCS12",
                "-keystore",
                keyStore.toString(),
                "-storepass",
                PASSWORD,
                "-keypass",
                PASSWORD);
        keytool(
                "-exportcert",
                "-rfc",
                "-alias",
                "ftp",
                "-keystore",
                keyStore.toString(),
                "-storepass",
                PASSWORD,
                "-file",
                certificate.toString());
        keytool(
                "-importcert",
                "-noprompt",
                "-alias",
                "ftp",
                "-file",
                certificate.toString(),
                "-storetype",
                "PKCS12",
                "-keystore",
                trustStore.toString(),
                "-storepass",
                PASSWORD);
        Path privateKey = directory.resolve(name + "-key.pem");
        try {
            java.security.KeyStore store = java.security.KeyStore.getInstance("PKCS12");
            try (var in = java.nio.file.Files.newInputStream(keyStore)) {
                store.load(in, PASSWORD.toCharArray());
            }
            byte[] encoded = store.getKey("ftp", PASSWORD.toCharArray()).getEncoded();
            String pem = "-----BEGIN PRIVATE KEY-----\n"
                    + java.util.Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                            .encodeToString(encoded)
                    + "\n-----END PRIVATE KEY-----\n";
            java.nio.file.Files.writeString(privateKey, pem);
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException("Cannot export the test key", e);
        }
        return new Pki(keyStore, trustStore, certificate, privateKey);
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
