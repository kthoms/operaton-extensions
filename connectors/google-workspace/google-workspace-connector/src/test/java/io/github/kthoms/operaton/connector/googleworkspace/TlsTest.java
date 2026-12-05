/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A custom trust store or CA certificate is honoured, and without one a private CA is rejected. */
class TlsTest {

    static Path dir;
    static Path store;
    static Path pem;
    static WireMockServer https;

    @BeforeAll
    static void startHttpsServer(@TempDir Path tmp) throws Exception {
        dir = tmp;
        store = tmp.resolve("server.p12");
        pem = tmp.resolve("ca.pem");
        keytool(
                "-genkeypair",
                "-alias",
                "t",
                "-keyalg",
                "RSA",
                "-keysize",
                "2048",
                "-dname",
                "CN=localhost",
                "-ext",
                "san=dns:localhost,ip:127.0.0.1",
                "-validity",
                "2",
                "-keystore",
                store.toString(),
                "-storepass",
                "changeit",
                "-storetype",
                "PKCS12");
        keytool(
                "-exportcert",
                "-rfc",
                "-alias",
                "t",
                "-keystore",
                store.toString(),
                "-storepass",
                "changeit",
                "-file",
                pem.toString());
        https = new WireMockServer(wireMockConfig()
                .dynamicPort()
                .dynamicHttpsPort()
                .keystorePath(store.toString())
                .keystorePassword("changeit")
                .keystoreType("PKCS12")
                .keyManagerPassword("changeit"));
        https.start();
    }

    @AfterAll
    static void stopHttpsServer() {
        https.stop();
    }

    private static void keytool(String... args) throws Exception {
        String[] command = new String[args.length + 1];
        command[0] = Path.of(System.getProperty("java.home"), "bin", "keytool").toString();
        System.arraycopy(args, 0, command, 1, args.length);
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes());
        assertThat(process.waitFor()).as(output).isZero();
    }

    private GoogleWorkspaceClient client(Consumer config) {
        String base = "https://localhost:" + https.httpsPort();
        GoogleAccountConfig account = Fixture.account(base);
        config.accept(account);
        https.stubFor(post("/token")
                .willReturn(aResponse()
                        .withBody("{\"access_token\":\"" + Fixture.ACCESS_TOKEN + "\",\"expires_in\":3599}")));
        https.stubFor(get(urlPathEqualTo("/v4/spreadsheets/S/values/A1"))
                .willReturn(aResponse().withBody("{\"range\":\"A1\",\"values\":[[\"ok\"]]}")));
        return Fixture.client(account, new Fixture.RecordingSleeper(), Clock.systemUTC());
    }

    private interface Consumer {
        void accept(GoogleAccountConfig config);
    }

    private static Map<String, Object> read() {
        return Fixture.params("operation", "sheets.read", "spreadsheetId", "S", "range", "A1");
    }

    @Test
    void trustStoreMakesAPrivateCaTrusted() {
        Map<String, Object> result = client(c -> {
                    c.setTrustStore(store.toString());
                    c.setTrustStorePassword("changeit");
                })
                .execute(read(), true);

        assertThat(result).containsEntry("rowCount", 1);
    }

    @Test
    void caCertificateMakesAPrivateCaTrusted() {
        assertThat(client(c -> c.setCaCertificate(pem.toString())).execute(read(), true))
                .containsEntry("rowCount", 1);
    }

    @Test
    void withoutItThePrivateCertificateIsRejected() {
        assertThatThrownBy(() -> client(c -> {}).execute(read(), true))
                .isInstanceOf(GoogleWorkspaceException.class)
                .hasMessageContaining("SSLHandshakeException");
    }

    @Test
    void unreadableStoresFailAtStartup() throws Exception {
        Path garbage = Files.writeString(dir.resolve("garbage.p12"), "not a store");
        GoogleAccountConfig account = Fixture.account("https://localhost:1");
        account.setTrustStore(garbage.toString());
        account.setTrustStorePassword("pw-LEAKME");

        assertThatThrownBy(() -> new GoogleWorkspaceRegistry(Map.of("a", account), null))
                .hasMessageContaining("Google account 'a': cannot set up TLS")
                .hasMessageNotContaining("LEAKME");
        account.setTrustStore(null);
        account.setCaCertificate(garbage.toString());
        assertThatThrownBy(() -> new GoogleWorkspaceRegistry(Map.of("a", account), null))
                .hasMessageContaining("cannot set up TLS");
    }
}
