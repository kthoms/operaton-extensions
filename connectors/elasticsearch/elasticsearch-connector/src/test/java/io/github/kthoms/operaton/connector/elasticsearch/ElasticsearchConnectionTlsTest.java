/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.elasticsearch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import co.elastic.clients.json.JsonData;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsParameters;
import com.sun.net.httpserver.HttpsServer;
import io.github.kthoms.operaton.connector.elasticsearch.internal.RawSearch;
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
import javax.net.ssl.TrustManagerFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** TLS against a local HTTPS server with a self-signed certificate made by the JDK's keytool. */
class ElasticsearchConnectionTlsTest {

    private static final char[] PASSWORD = "changeit".toCharArray();

    @TempDir
    static Path dir;

    static Path serverStore;
    static Path otherStore;
    static Path wrongHostStore;

    private HttpsServer server;

    @BeforeAll
    static void certificates() throws Exception {
        serverStore = keystore("server");
        otherStore = keystore("other");
        wrongHostStore = keystore("wronghost", "dns:search.example.org");
    }

    /** A PKCS12 store with one self-signed key pair valid for localhost and 127.0.0.1. */
    private static Path keystore(String alias) throws Exception {
        return keystore(alias, "dns:localhost,ip:127.0.0.1");
    }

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

    private String start(boolean requireClientCertificate) throws Exception {
        return start(requireClientCertificate, serverStore);
    }

    private String start(boolean requireClientCertificate, Path certificate) throws Exception {
        KeyStore keys = load(certificate);
        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(keys, PASSWORD);
        TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tmf.init(load(otherStore)); // the only client certificate the server accepts
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(kmf.getKeyManagers(), tmf.getTrustManagers(), null);
        server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setHttpsConfigurator(new HttpsConfigurator(context) {
            @Override
            public void configure(HttpsParameters params) {
                // the SSLParameters are the complete, version-independent way to require a client certificate
                javax.net.ssl.SSLParameters parameters = getSSLContext().getDefaultSSLParameters();
                parameters.setNeedClientAuth(requireClientCertificate);
                params.setSSLParameters(parameters);
            }
        });
        server.createContext("/", exchange -> {
            byte[] bytes = "{\"ok\": true}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.getResponseHeaders().add("X-Elastic-Product", "Elasticsearch");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        return "https://localhost:" + server.getAddress().getPort();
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

    private static ElasticsearchConnectionProperties props(String uri) {
        ElasticsearchConnectionProperties p = new ElasticsearchConnectionProperties();
        p.setUris(List.of(uri));
        return p;
    }

    private static boolean ok(ElasticsearchConnectionProperties p) {
        try (ElasticsearchClientRegistry registry = new ElasticsearchClientRegistry(Map.of("tls", p))) {
            JsonData answer = registry.connection("tls")
                    .call(
                            "GET /x",
                            client -> RawSearch.execute(
                                    client, new RawSearch.Request("/x/_search", Map.of(), JsonData.fromJson("{}"))));
            return answer.toJson().asJsonObject().getBoolean("ok");
        }
    }

    @Test
    void aServerWhoseCertificateTheTrustStoreHoldsIsTrusted() throws Exception {
        ElasticsearchConnectionProperties p = props(start(false));
        p.setTrustStore(serverStore.toString());
        p.setTrustStorePassword(new String(PASSWORD));

        assertThat(ok(p)).isTrue();
    }

    @Test
    void anUntrustedCertificateFailsLoudly() throws Exception {
        String uri = start(false);

        // the JVM's default trust does not know the self-signed certificate
        assertThatThrownBy(() -> ok(props(uri)))
                .isInstanceOf(ElasticsearchConnectorException.class)
                .hasMessageContaining("failed")
                .hasMessageContaining("SSLHandshakeException");
        // a store with another certificate does not help either
        ElasticsearchConnectionProperties other = props(uri);
        other.setTrustStore(otherStore.toString());
        other.setTrustStorePassword(new String(PASSWORD));
        assertThatThrownBy(() -> ok(other)).hasMessageContaining("SSLHandshakeException");
    }

    @Test
    void insecureSkipVerifyAcceptsAnyCertificate() throws Exception {
        ElasticsearchConnectionProperties p = props(start(false));
        p.setInsecureSkipVerify(true);

        assertThat(ok(p)).isTrue();
    }

    @Test
    void theHostNameIsVerifiedUnlessSkipVerifyIsSet() throws Exception {
        // the certificate is trusted but made for search.example.org, not for localhost
        String uri = start(false, wrongHostStore);
        ElasticsearchConnectionProperties verified = props(uri);
        verified.setTrustStore(wrongHostStore.toString());
        verified.setTrustStorePassword(new String(PASSWORD));
        assertThatThrownBy(() -> ok(verified))
                .isInstanceOf(ElasticsearchConnectorException.class)
                .hasMessageContaining("does not match the certificate");

        ElasticsearchConnectionProperties skipped = props(uri);
        skipped.setInsecureSkipVerify(true);
        assertThat(ok(skipped)).isTrue();
    }

    @Test
    void aClientCertificateIsPresentedForMutualTls() throws Exception {
        String uri = start(true);
        ElasticsearchConnectionProperties without = props(uri);
        without.setTrustStore(serverStore.toString());
        without.setTrustStorePassword(new String(PASSWORD));
        assertThatThrownBy(() -> ok(without)).isInstanceOf(ElasticsearchConnectorException.class);

        ElasticsearchConnectionProperties with = props(uri);
        with.setTrustStore(serverStore.toString());
        with.setTrustStorePassword(new String(PASSWORD));
        with.setKeyStore(otherStore.toString());
        with.setKeyStorePassword(new String(PASSWORD));

        assertThat(ok(with)).isTrue();
    }

    @Test
    void aMissingOrWrongStoreFailsAtConstructionWithAClearMessage() {
        ElasticsearchConnectionProperties missing = props("https://localhost:9200");
        missing.setTrustStore(dir.resolve("nope.p12").toString());
        assertThatThrownBy(() -> new ElasticsearchClientRegistry(Map.of("tls", missing)))
                .isInstanceOf(ElasticsearchConnectorException.class)
                .hasMessageContaining("Cannot set up TLS");

        ElasticsearchConnectionProperties wrongPassword = props("https://localhost:9200");
        wrongPassword.setTrustStore(serverStore.toString());
        wrongPassword.setTrustStorePassword("not the password");
        assertThatThrownBy(() -> new ElasticsearchClientRegistry(Map.of("tls", wrongPassword)))
                .hasMessageContaining("Cannot set up TLS");

        ElasticsearchConnectionProperties wrongType = props("https://localhost:9200");
        wrongType.setTrustStore(serverStore.toString());
        wrongType.setTrustStorePassword(new String(PASSWORD));
        wrongType.setTrustStoreType("NOSUCHTYPE");
        assertThatThrownBy(() -> new ElasticsearchClientRegistry(Map.of("tls", wrongType)))
                .hasMessageContaining("Cannot set up TLS");
    }
}
