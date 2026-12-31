/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault;

import static io.github.kthoms.operaton.connector.vault.EngineSupport.inputs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.InputStream;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.util.Map;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * TLS against a real Vault that serves https with a certificate of its own development CA: trusted
 * through {@code tls-ca-file}, refused without it.
 */
@Testcontainers
class VaultTlsIT {

    @Container
    static VaultContainer vault = VaultContainer.vaultWithTls();

    @TempDir
    static Path dir;

    static Path ca;

    @BeforeAll
    static void trustTheDevelopmentCa() throws Exception {
        ca = dir.resolve("vault-ca.pem");
        vault.copyFileFromContainer("/vault/file/vault-ca.pem", ca.toString());
        KeyStore trust = KeyStore.getInstance(KeyStore.getDefaultType());
        trust.load(null, null);
        try (InputStream in = Files.newInputStream(ca)) {
            Certificate certificate = CertificateFactory.getInstance("X.509").generateCertificate(in);
            trust.setCertificateEntry("ca", certificate);
        }
        TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        factory.init(trust);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, factory.getTrustManagers(), null);
        vault.adminClient(HttpClient.newBuilder().sslContext(context).build());
        vault.withTransitKeys();
    }

    private static VaultConnectionProperties connection() {
        VaultConnectionProperties config = vault.rootConnection();
        assertThat(config.getAddress()).startsWith("https://");
        return config;
    }

    @Test
    void theConfiguredCaIsTrusted() {
        VaultConnectionProperties config = connection();
        config.setTlsCaFile(ca.toString());
        VaultRegistry registry = new VaultRegistry(Map.of("tls", config), null);

        assertThat((String) registry.execute(
                                VaultOperation.ENCRYPT, inputs("key", "kyc", "plaintext", "over tls"), (o, n, v) -> {})
                        .get("ciphertext"))
                .startsWith("vault:v1:");
    }

    @Test
    void withoutTheCaTheHandshakeFails() {
        VaultRegistry registry = new VaultRegistry(Map.of("tls", connection()), null);

        assertThatThrownBy(() -> registry.execute(
                        VaultOperation.ENCRYPT, inputs("key", "kyc", "plaintext", "over tls"), (o, n, v) -> {}))
                .isInstanceOf(VaultConnectorException.class)
                .hasMessage("Vault transit encrypt with key 'kyc' (connection 'tls') cannot reach Vault:"
                        + " SSLHandshakeException (check the address, the network and TLS)");
    }

    @Test
    void aFileWithoutCertificatesIsRefused() throws Exception {
        Path empty = Files.writeString(dir.resolve("empty.pem"), "no certificate here\n");
        VaultConnectionProperties config = connection();
        config.setTlsCaFile(empty.toString());

        assertThatThrownBy(() -> new VaultRegistry(Map.of("tls", config), null))
                .isInstanceOf(VaultConnectorException.class)
                .hasMessageStartingWith("Vault connection 'tls': tls-ca-file " + empty);
    }
}
