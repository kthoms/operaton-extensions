/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.influxdb;

import static io.github.kthoms.operaton.connector.influxdb.InfluxdbSupport.in;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.List;
import java.util.Map;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * TLS against a real HTTPS server with a throwaway certificate made by the JDK's {@code keytool}: the
 * default trust store refuses it, {@code ca-certificate-file} makes exactly that certificate trusted.
 */
class InfluxdbTlsTest {

    private static final String PASSWORD = "throwaway-changeit";

    @TempDir
    Path dir;

    private HttpsServer server;

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    private static void keytool(String... args) throws IOException, InterruptedException {
        String[] command = new String[args.length + 1];
        command[0] = Path.of(System.getProperty("java.home"), "bin", "keytool").toString();
        System.arraycopy(args, 0, command, 1, args.length);
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(process.waitFor()).as(output).isZero();
    }

    private String startServer(String dnsName) throws Exception {
        Path store = dir.resolve("server.p12");
        keytool(
                "-genkeypair",
                "-alias",
                "server",
                "-keyalg",
                "RSA",
                "-keysize",
                "2048",
                "-dname",
                "CN=" + dnsName,
                "-ext",
                "san=dns:" + dnsName,
                "-validity",
                "2",
                "-storetype",
                "PKCS12",
                "-keystore",
                store.toString(),
                "-storepass",
                PASSWORD);
        keytool(
                "-exportcert",
                "-rfc",
                "-alias",
                "server",
                "-file",
                dir.resolve("ca.pem").toString(),
                "-keystore",
                store.toString(),
                "-storepass",
                PASSWORD);
        KeyStore keyStore = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(store)) {
            keyStore.load(in, PASSWORD.toCharArray());
        }
        KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(keyStore, PASSWORD.toCharArray());
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(keys.getKeyManagers(), null, null);
        server = HttpsServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setHttpsConfigurator(new HttpsConfigurator(context));
        server.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        server.start();
        return "https://" + dnsName + ":" + server.getAddress().getPort();
    }

    private static InfluxdbRegistry registry(String url, String caFile) {
        InfluxdbInstance instance = new InfluxdbInstance();
        instance.setUrl(url);
        instance.setToken("tls-throwaway-token-0123456789");
        instance.setOrg("plant");
        instance.setBucket("b");
        instance.setCaCertificateFile(caFile);
        return new InfluxdbRegistry(Map.of("default", instance), 2000);
    }

    private static final Map<String, Object> WRITE =
            in("points", List.of(in("measurement", "m", "fields", in("v", 1))));

    @Test
    void theConfiguredCaMakesTheServerCertificateTrusted() throws Exception {
        String url = startServer("localhost");

        Map<String, Object> result =
                registry(url, dir.resolve("ca.pem").toString()).execute(InfluxdbOperation.WRITE, WRITE);

        assertThat(result).containsEntry("pointCount", 1);
    }

    @Test
    void withoutTheCaTheDefaultTrustStoreRefusesTheCertificate() throws Exception {
        String url = startServer("localhost");

        assertThatThrownBy(() -> registry(url, null).execute(InfluxdbOperation.WRITE, WRITE))
                .isInstanceOf(InfluxdbException.class)
                .hasMessageContaining("influxdb-write");
    }

    @Test
    void aCertificateForAnotherHostIsRefusedEvenWhenTheCaIsTrusted() throws Exception {
        String url = startServer("not-localhost.example.org").replace("not-localhost.example.org", "localhost");

        assertThatThrownBy(
                        () -> registry(url, dir.resolve("ca.pem").toString()).execute(InfluxdbOperation.WRITE, WRITE))
                .isInstanceOf(InfluxdbException.class);
    }
}
