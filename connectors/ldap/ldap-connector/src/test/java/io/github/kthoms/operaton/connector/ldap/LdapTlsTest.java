/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ldap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.unboundid.util.ssl.KeyStoreKeyManager;
import com.unboundid.util.ssl.SSLUtil;
import com.unboundid.util.ssl.TrustAllTrustManager;
import com.unboundid.util.ssl.cert.ManageCertificates;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** LDAPS and StartTLS against an in-memory directory with a self-signed certificate for {@code localhost}. */
class LdapTlsTest {

    private static final String PASSWORD = "changeit";

    static InMemoryDirectory directory;
    static InMemoryDirectory otherHostDirectory;
    static Path trustStore;

    @BeforeAll
    static void startTlsDirectories(@TempDir Path dir) throws Exception {
        trustStore = dir.resolve("trust.p12");
        directory = new InMemoryDirectory(certificate(dir, "server", "localhost"));
        // a directory whose certificate is trusted but names another host than the one we connect to
        otherHostDirectory = new InMemoryDirectory(certificate(dir, "other", "ldap.other.test"));
    }

    /** Generates a self-signed certificate for {@code host}, trusts it in the shared trust store, returns its SSL setup. */
    private static SSLUtil certificate(Path dir, String alias, String host) throws Exception {
        Path store = dir.resolve(alias + ".p12");
        Path pem = dir.resolve(alias + ".pem");
        manage(
                "generate-self-signed-certificate",
                "--keystore",
                store.toString(),
                "--keystore-password",
                PASSWORD,
                "--keystore-type",
                "PKCS12",
                "--alias",
                alias,
                "--subject-dn",
                "CN=" + host,
                "--subject-alternative-name-dns",
                host,
                "--days-valid",
                "2",
                "--key-algorithm",
                "RSA",
                "--key-size-bits",
                "2048",
                "--signature-algorithm",
                "SHA256withRSA");
        manage(
                "export-certificate",
                "--keystore",
                store.toString(),
                "--keystore-password",
                PASSWORD,
                "--alias",
                alias,
                "--output-file",
                pem.toString(),
                "--output-format",
                "PEM");
        manage(
                "import-certificate",
                "--keystore",
                trustStore.toString(),
                "--keystore-password",
                PASSWORD,
                "--keystore-type",
                "PKCS12",
                "--alias",
                alias,
                "--certificate-file",
                pem.toString(),
                "--no-prompt");
        return new SSLUtil(
                new KeyStoreKeyManager(store.toString(), PASSWORD.toCharArray(), "PKCS12", alias),
                new TrustAllTrustManager());
    }

    private static void manage(String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        PrintStream stream = new PrintStream(out);
        var result = ManageCertificates.main(null, stream, stream, args);
        assertThat(result).as(out.toString()).isEqualTo(com.unboundid.ldap.sdk.ResultCode.SUCCESS);
    }

    @AfterAll
    static void stopDirectories() {
        directory.close();
        otherHostDirectory.close();
    }

    private LdapConnectionProperties tls(String url) {
        LdapConnectionProperties p = directory.properties();
        p.setUrl(url);
        p.setTrustStore(trustStore.toString());
        p.setTrustStorePassword(PASSWORD);
        return p;
    }

    private static Object searchAlice(LdapConnectionProperties p) {
        try (LdapConnectionRegistry registry = new LdapConnectionRegistry(Map.of("default", p))) {
            return new LdapOperations(registry)
                    .execute(LdapOperations.Operation.SEARCH, Map.of("filter", "(uid=alice)"))
                    .get("entryCount");
        }
    }

    @Test
    void ldapsWorksWithTheTrustStore() {
        assertThat(searchAlice(tls("ldaps://localhost:" + directory.tlsPort()))).isEqualTo(1);
    }

    @Test
    void startTlsWorksWithTheTrustStore() {
        LdapConnectionProperties p = tls("ldap://localhost:" + directory.port());
        p.setStartTls(true);

        assertThat(searchAlice(p)).isEqualTo(1);
    }

    @Test
    void anUntrustedCertificateStopsTheStart() {
        LdapConnectionProperties p = directory.properties();
        p.setUrl("ldaps://localhost:" + directory.tlsPort());

        assertThatThrownBy(() -> searchAlice(p))
                .isInstanceOf(LdapConnectorException.class)
                .hasMessageContaining("cannot connect");
    }

    @Test
    void aCertificateForAnotherHostIsRejectedUnlessHostNameVerificationIsOff() {
        LdapConnectionProperties strict = tls("ldaps://localhost:" + otherHostDirectory.tlsPort());
        assertThatThrownBy(() -> searchAlice(strict))
                .isInstanceOf(LdapConnectorException.class)
                .hasMessageContaining("cannot connect");

        LdapConnectionProperties lenient = tls("ldaps://localhost:" + otherHostDirectory.tlsPort());
        lenient.setVerifyHostname(false);
        assertThat(searchAlice(lenient)).isEqualTo(1);
    }

    @Test
    void startTlsWithAnUntrustedCertificateStopsTheStart() {
        LdapConnectionProperties p = directory.properties();
        p.setStartTls(true);

        assertThatThrownBy(() -> searchAlice(p))
                .isInstanceOf(LdapConnectorException.class)
                .hasMessageContaining("cannot connect");
    }

    @Test
    void startTlsWithACertificateForAnotherHostIsRejectedUnlessHostNameVerificationIsOff() {
        LdapConnectionProperties strict = tls("ldap://localhost:" + otherHostDirectory.port());
        strict.setStartTls(true);
        assertThatThrownBy(() -> searchAlice(strict))
                .isInstanceOf(LdapConnectorException.class)
                .hasMessageContaining("cannot connect");

        LdapConnectionProperties lenient = tls("ldap://localhost:" + otherHostDirectory.port());
        lenient.setStartTls(true);
        lenient.setVerifyHostname(false);
        assertThat(searchAlice(lenient)).isEqualTo(1);
    }
}
