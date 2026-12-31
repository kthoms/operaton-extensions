/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsParameters;
import com.sun.net.httpserver.HttpsServer;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.List;
import java.util.Map;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.TrustManagerFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** TLS against a local HTTPS server that answers like Solr, with self-signed certificates made by the JDK's keytool. */
class SolrConnectionTlsTest {

    private static final char[] PASSWORD = "changeit".toCharArray();

    @TempDir
    static Path dir;

    static Path serverStore;
    static Path otherStore;
    static Path wrongHostStore;

    private HttpsServer server;

    @BeforeAll
    static void certificates() throws Exception {
        serverStore = keystore("server", "dns:localhost,ip:127.0.0.1");
        otherStore = keystore("other", "dns:localhost,ip:127.0.0.1");
        wrongHostStore = keystore("wronghost", "dns:search.example.org");
    }

    /** A PKCS12 store with one self-signed key pair for the subject alternative names. */
    private static Path keystore(String alias, String san) throws Exception {
        Path store = dir.resolve(alias + ".p12");
        Process process = new ProcessBuilder(
                        Path.of(System.getProperty("java.home"), "bin", "keytool")
                                .toString(),
                        "-genkeypair",
                        "-alias",
                        alias,
                        "-keyalg",
                        "RSA",
                        "-keysize",
                        "2048",
                        "-validity",
                        "2",
                        "-dname",
                        "CN=localhost",
                        "-ext",
                        "SAN=" + san,
                        "-storetype",
                        "PKCS12",
                        "-keystore",
                        store.toString(),
                        "-storepass",
                        new String(PASSWORD))
                .redirectErrorStream(true)
                .start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(process.waitFor()).as(output).isZero();
        return store;
    }

    private String start(boolean requireClientCertificate, Path certificate) throws Exception {
        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(load(certificate), PASSWORD);
        TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tmf.init(load(otherStore)); // the only client certificate the server accepts
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(kmf.getKeyManagers(), tmf.getTrustManagers(), null);
        server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setHttpsConfigurator(new HttpsConfigurator(context) {
            @Override
            public void configure(HttpsParameters params) {
                SSLParameters parameters = getSSLContext().getDefaultSSLParameters();
                parameters.setNeedClientAuth(requireClientCertificate);
                params.setSSLParameters(parameters);
            }
        });
        byte[] answer = FakeSolr.queryAnswer(List.of(Map.of("id", "tls-1")));
        server.createContext("/", exchange -> FakeSolr.sendJavabin(exchange, answer));
        server.start();
        return "https://localhost:" + server.getAddress().getPort() + "/solr";
    }

    private static KeyStore load(Path path) throws Exception {
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(path)) {
            store.load(in, PASSWORD);
        }
        return store;
    }

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    private static SolrConnectionProperties props(String url) {
        SolrConnectionProperties p = new SolrConnectionProperties();
        p.setBaseUrl(url);
        p.setCollection("documents");
        return p;
    }

    private static SolrConnectionProperties trusting(String url, Path store) {
        SolrConnectionProperties p = props(url);
        p.setTrustStore(store.toString());
        p.setTrustStorePassword(new String(PASSWORD));
        return p;
    }

    private static Object query(SolrConnectionProperties p) {
        try (SolrClientRegistry registry = new SolrClientRegistry(Map.of("tls", p))) {
            return new SolrOperations(registry)
                    .execute(SolrOperation.QUERY, Map.of("rows", 1))
                    .get("numFound");
        }
    }

    @Test
    void aServerWhoseCertificateTheTrustStoreHoldsIsTrusted() throws Exception {
        assertThat(query(trusting(start(false, serverStore), serverStore))).isEqualTo(1L);
    }

    @Test
    void anUntrustedCertificateFailsLoudly() throws Exception {
        String url = start(false, serverStore);

        // the JVM's default trust does not know the self-signed certificate
        assertThatThrownBy(() -> query(props(url)))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageContaining(
                        "solr-query on collection 'documents' (connection 'tls') failed: TLS handshake failed");
        // a store with another certificate does not help either
        assertThatThrownBy(() -> query(trusting(url, otherStore))).hasMessageContaining("TLS handshake failed");
    }

    @Test
    void theHostNameIsVerified() throws Exception {
        // the certificate is trusted but made for search.example.org, not for localhost
        String url = start(false, wrongHostStore);
        assertThatThrownBy(() -> query(trusting(url, wrongHostStore)))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageContaining("TLS handshake failed");
    }

    @Test
    void aClientCertificateIsPresentedForMutualTls() throws Exception {
        String url = start(true, serverStore);
        assertThatThrownBy(() -> query(trusting(url, serverStore))).isInstanceOf(SolrConnectorException.class);

        SolrConnectionProperties with = trusting(url, serverStore);
        with.setKeyStore(otherStore.toString());
        with.setKeyStorePassword(new String(PASSWORD));
        assertThat(query(with)).isEqualTo(1L);
    }

    @Test
    void aMissingOrWrongStoreFailsAtConstructionWithAClearMessage() {
        SolrConnectionProperties missing = trusting("https://localhost:8983/solr", dir.resolve("nope.p12"));
        assertThatThrownBy(() -> new SolrClientRegistry(Map.of("tls", missing)))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageContaining("Connection 'tls': cannot set up TLS");

        SolrConnectionProperties wrongPassword = trusting("https://localhost:8983/solr", serverStore);
        wrongPassword.setTrustStorePassword("not the password");
        assertThatThrownBy(() -> new SolrClientRegistry(Map.of("tls", wrongPassword)))
                .hasMessageContaining("cannot set up TLS")
                .hasMessageNotContaining("not the password");

        SolrConnectionProperties wrongType = trusting("https://localhost:8983/solr", serverStore);
        wrongType.setTrustStoreType("NOSUCHTYPE");
        assertThatThrownBy(() -> new SolrClientRegistry(Map.of("tls", wrongType)))
                .hasMessageContaining("cannot set up TLS");
    }
}
