/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The token endpoint and Graph over HTTPS with a private CA: only a configured trust store makes it work. */
class GraphTlsTest {

    private WireMockServer https;
    private Path trustStore;

    @BeforeEach
    void startHttpsServer(@TempDir Path dir) throws Exception {
        Path keystore = dir.resolve("server.p12");
        keytool(
                "-genkeypair",
                "-alias",
                "server",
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
                keystore.toString(),
                "-storepass",
                "changeit");
        Path certificate = dir.resolve("server.cer");
        keytool(
                "-exportcert",
                "-alias",
                "server",
                "-keystore",
                keystore.toString(),
                "-storepass",
                "changeit",
                "-file",
                certificate.toString());
        trustStore = dir.resolve("trust.p12");
        keytool(
                "-importcert",
                "-noprompt",
                "-alias",
                "private-ca",
                "-file",
                certificate.toString(),
                "-storetype",
                "PKCS12",
                "-keystore",
                trustStore.toString(),
                "-storepass",
                "changeit");
        https = new WireMockServer(wireMockConfig()
                .dynamicPort()
                .dynamicHttpsPort()
                .keystorePath(keystore.toString())
                .keystorePassword("changeit")
                .keystoreType("PKCS12")
                .keyManagerPassword("changeit"));
        https.start();
        https.stubFor(post(urlEqualTo(GraphStub.TOKEN_PATH))
                .willReturn(aResponse()
                        .withBody("{\"token_type\":\"Bearer\",\"expires_in\":3599,\"access_token\":\"tls-token\"}")));
        https.stubFor(get(urlEqualTo("/v1.0/ping")).willReturn(aResponse().withBody("{\"secure\":true}")));
    }

    @AfterEach
    void stop() {
        https.stop();
    }

    private GraphAccountConfig config() {
        GraphAccountConfig config = GraphStub.app();
        config.setAuthority("https://localhost:" + https.httpsPort());
        config.setBaseUrl("https://localhost:" + https.httpsPort() + "/v1.0");
        return config;
    }

    @Test
    void aConfiguredTrustStoreMakesTheTokenEndpointAndGraphReachableOverHttps() {
        GraphAccountConfig config = config();
        config.setTrustStore(trustStore.toString());
        config.setTrustStorePassword("changeit");
        GraphClient client =
                new GraphAccountRegistry(Map.of("app", config), null, d -> {}, Clock.systemUTC()).account("app");

        assertThat(client.get("/ping", Map.of()).json()).containsEntry("secure", true);
    }

    @Test
    void withoutTheTrustStoreTheHandshakeFailsLoudly() {
        GraphClient client =
                new GraphAccountRegistry(Map.of("app", config()), null, d -> {}, Clock.systemUTC()).account("app");
        assertThatThrownBy(() -> client.get("/ping", Map.of())).isInstanceOf(GraphException.class);
    }

    @Test
    void anUnreadableTrustStoreStopsTheStartup(@TempDir Path dir) throws Exception {
        GraphAccountConfig missing = config();
        missing.setTrustStore(dir.resolve("none.p12").toString());
        assertThatThrownBy(() -> new GraphAccountRegistry(Map.of("app", missing), null))
                .hasMessageContaining("trust-store")
                .hasMessageContaining("not a readable file");
        Path broken = dir.resolve("broken.p12");
        java.nio.file.Files.writeString(broken, "garbage");
        GraphAccountConfig garbage = config();
        garbage.setTrustStore(broken.toString());
        assertThatThrownBy(() -> new GraphAccountRegistry(Map.of("app", garbage), null))
                .hasMessageContaining("Cannot load the trust-store");
    }

    private static void keytool(String... args) throws Exception {
        List<String> command = new java.util.ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "keytool").toString());
        command.addAll(List.of(args));
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes());
        if (!process.waitFor(60, TimeUnit.SECONDS) || process.exitValue() != 0) {
            throw new IllegalStateException("keytool failed: " + output);
        }
    }
}
