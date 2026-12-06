/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.opensearch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsParameters;
import com.sun.net.httpserver.HttpsServer;
import io.github.kthoms.operaton.connector.opensearch.internal.RestClient;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.List;
import java.util.Set;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** TLS against a local HTTPS server with a self-signed certificate made by the JDK's keytool. */
class RestClientTlsTest {

    private static final char[] PASSWORD = "changeit".toCharArray();

    @TempDir
    static Path dir;

    static Path serverStore;
    static Path otherStore;

    private HttpsServer server;

    @BeforeAll
    static void certificates() throws Exception {
        serverStore = keystore("server");
        otherStore = keystore("other");
    }

    /** A PKCS12 store with one self-signed key pair valid for localhost and 127.0.0.1. */
    private static Path keystore(String alias) throws Exception {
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
                        "SAN=dns:localhost,ip:127.0.0.1",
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
        KeyStore keys = load(serverStore);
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
                // HttpsParameters.setNeedClientAuth alone is not honoured by every JDK version; the SSLParameters are
                // the complete, version-independent way to require a client certificate
                javax.net.ssl.SSLParameters parameters = getSSLContext().getDefaultSSLParameters();
                parameters.setNeedClientAuth(requireClientCertificate);
                params.setSSLParameters(parameters);
            }
        });
        server.createContext("/", exchange -> {
            byte[] bytes = "{\"ok\": true}".getBytes(StandardCharsets.UTF_8);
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

    private static OpenSearchConnectionProperties props(String uri) {
        OpenSearchConnectionProperties p = new OpenSearchConnectionProperties();
        p.setUris(List.of(uri));
        return p;
    }

    private static boolean ok(OpenSearchConnectionProperties p) {
        return new RestClient("tls", p, new ObjectMapper())
                .execute("GET", "/x", null, null, Set.of())
                .body()
                .path("ok")
                .asBoolean();
    }

    @Test
    void aServerWhoseCertificateTheTrustStoreHoldsIsTrusted() throws Exception {
        OpenSearchConnectionProperties p = props(start(false));
        p.setTrustStore(serverStore.toString());
        p.setTrustStorePassword(new String(PASSWORD));

        assertThat(ok(p)).isTrue();
    }

    @Test
    void anUntrustedCertificateFailsLoudly() throws Exception {
        String uri = start(false);

        // the JVM's default trust does not know the self-signed certificate
        assertThatThrownBy(() -> ok(props(uri)))
                .isInstanceOf(OpenSearchConnectorException.class)
                .hasMessageContaining("failed")
                .hasMessageContaining("SSLHandshakeException");
        // a store with another certificate does not help either
        OpenSearchConnectionProperties other = props(uri);
        other.setTrustStore(otherStore.toString());
        other.setTrustStorePassword(new String(PASSWORD));
        assertThatThrownBy(() -> ok(other)).hasMessageContaining("SSLHandshakeException");
    }

    @Test
    void insecureSkipVerifyAcceptsAnyCertificate() throws Exception {
        OpenSearchConnectionProperties p = props(start(false));
        p.setInsecureSkipVerify(true);

        assertThat(ok(p)).isTrue();
    }

    @Test
    void aClientCertificateIsPresentedForMutualTls() throws Exception {
        String uri = start(true);
        OpenSearchConnectionProperties without = props(uri);
        without.setTrustStore(serverStore.toString());
        without.setTrustStorePassword(new String(PASSWORD));
        assertThatThrownBy(() -> ok(without)).isInstanceOf(OpenSearchConnectorException.class);

        OpenSearchConnectionProperties with = props(uri);
        with.setTrustStore(serverStore.toString());
        with.setTrustStorePassword(new String(PASSWORD));
        with.setKeyStore(otherStore.toString());
        with.setKeyStorePassword(new String(PASSWORD));

        assertThat(ok(with)).isTrue();
    }

    @Test
    void aMissingOrWrongStoreFailsAtConstructionWithAClearMessage() {
        OpenSearchConnectionProperties missing = props("https://localhost:9200");
        missing.setTrustStore(dir.resolve("nope.p12").toString());
        assertThatThrownBy(() -> new RestClient("tls", missing, new ObjectMapper()))
                .isInstanceOf(OpenSearchConnectorException.class)
                .hasMessageContaining("Cannot set up TLS");

        OpenSearchConnectionProperties wrongPassword = props("https://localhost:9200");
        wrongPassword.setTrustStore(serverStore.toString());
        wrongPassword.setTrustStorePassword("not the password");
        assertThatThrownBy(() -> new RestClient("tls", wrongPassword, new ObjectMapper()))
                .hasMessageContaining("Cannot set up TLS");

        OpenSearchConnectionProperties wrongType = props("https://localhost:9200");
        wrongType.setTrustStore(serverStore.toString());
        wrongType.setTrustStorePassword(new String(PASSWORD));
        wrongType.setTrustStoreType("NOSUCHTYPE");
        assertThatThrownBy(() -> new RestClient("tls", wrongType, new ObjectMapper()))
                .hasMessageContaining("Cannot set up TLS");
    }
}
