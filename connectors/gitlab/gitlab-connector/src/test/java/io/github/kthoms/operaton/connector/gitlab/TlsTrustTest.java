/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gitlab;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The trust store setting against a real TLS server (WireMock over https with a throw-away self-signed certificate
 * made by the JDK's {@code keytool}): without the setting the JVM's trust store rejects it, with the setting the
 * call succeeds, and a bad setting stops the registry at startup naming the property but never the password.
 */
class TlsTrustTest {

    static final String PASSWORD = "throwaway-store-password";
    static final String PATH = "/api/v4/projects/acme%2Fplatform/issues/7";

    @TempDir
    static Path dir;

    static Path keyStore;
    static Path trustStore;
    static WireMockServer server;

    @BeforeAll
    static void startTlsServer() throws Exception {
        keyStore = dir.resolve("server.p12");
        trustStore = dir.resolve("trust.p12");
        Path cert = dir.resolve("server.crt");
        keytool(
                "-genkeypair",
                "-alias",
                "server",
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
                keyStore.toString(),
                "-storetype",
                "PKCS12",
                "-storepass",
                PASSWORD);
        keytool(
                "-exportcert",
                "-alias",
                "server",
                "-file",
                cert.toString(),
                "-keystore",
                keyStore.toString(),
                "-storepass",
                PASSWORD);
        keytool(
                "-importcert",
                "-noprompt",
                "-alias",
                "server",
                "-file",
                cert.toString(),
                "-keystore",
                trustStore.toString(),
                "-storetype",
                "PKCS12",
                "-storepass",
                PASSWORD);
        server = new WireMockServer(wireMockConfig()
                .httpDisabled(true)
                .dynamicHttpsPort()
                .keystorePath(keyStore.toString())
                .keystorePassword(PASSWORD)
                .keyManagerPassword(PASSWORD)
                .keystoreType("PKCS12"));
        server.start();
        server.stubFor(
                get(urlEqualTo(PATH)).willReturn(aResponse().withStatus(200).withBody("{\"iid\":7}")));
    }

    @AfterAll
    static void stop() {
        server.stop();
    }

    private static void keytool(String... args) throws IOException, InterruptedException {
        List<String> command = new java.util.ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "keytool").toString());
        command.addAll(List.of(args));
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes());
        assertThat(process.waitFor()).as("keytool %s: %s", args[0], output).isZero();
    }

    private static GitlabAccountConfig account() {
        GitlabAccountConfig config = GitlabStub.token();
        config.setBaseUrl("https://localhost:" + server.httpsPort());
        config.setMaxRetries(0);
        return config;
    }

    private static GitlabClient client(GitlabAccountConfig config) {
        return new GitlabAccountRegistry(Map.of("tls", config), null).account("tls");
    }

    @Test
    void aCertificateTheJvmDoesNotTrustIsRejectedByDefault() {
        GitlabClient client = client(account());
        assertThatThrownBy(() -> client.get("/projects/acme%2Fplatform/issues/7", Map.of()))
                .isInstanceOf(GitlabException.class)
                .hasMessageContaining("Cannot call GitLab account 'tls'")
                .hasMessageContaining("SSLHandshakeException")
                .hasMessageNotContaining(GitlabStub.TOKEN);
    }

    @Test
    void aConfiguredTrustStoreMakesTheCertificateTrusted() {
        GitlabAccountConfig config = account();
        config.setTrustStore(trustStore.toString());
        config.setTrustStorePassword(PASSWORD);

        GitlabClient client = client(config);

        assertThat(client.get("/projects/acme%2Fplatform/issues/7", Map.of()).object("issue"))
                .containsEntry("iid", 7L);
    }

    @Test
    void theTrustStoreIsExclusiveSoAnotherCertificateIsStillRejected() throws Exception {
        Path other = dir.resolve("other.p12");
        Path otherCert = dir.resolve("other.crt");
        keytool(
                "-genkeypair",
                "-alias",
                "other",
                "-keyalg",
                "RSA",
                "-dname",
                "CN=other",
                "-validity",
                "2",
                "-keystore",
                other.toString(),
                "-storetype",
                "PKCS12",
                "-storepass",
                PASSWORD);
        keytool(
                "-exportcert",
                "-alias",
                "other",
                "-file",
                otherCert.toString(),
                "-keystore",
                other.toString(),
                "-storepass",
                PASSWORD);
        Path otherTrust = dir.resolve("other-trust.p12");
        keytool(
                "-importcert",
                "-noprompt",
                "-alias",
                "other",
                "-file",
                otherCert.toString(),
                "-keystore",
                otherTrust.toString(),
                "-storetype",
                "PKCS12",
                "-storepass",
                PASSWORD);
        GitlabAccountConfig config = account();
        config.setTrustStore(otherTrust.toString());
        config.setTrustStorePassword(PASSWORD);
        GitlabClient client = client(config);

        assertThatThrownBy(() -> client.get("/projects/acme%2Fplatform/issues/7", Map.of()))
                .hasMessageContaining("SSLHandshakeException");
    }

    private static void startupFails(java.util.function.Consumer<GitlabAccountConfig> change, String expected) {
        GitlabAccountConfig config = account();
        change.accept(config);
        assertThatThrownBy(() -> new GitlabAccountRegistry(Map.of("tls", config), null))
                .isInstanceOf(GitlabException.class)
                .hasMessageContaining("GitLab account 'tls'")
                .hasMessageContaining(expected)
                .hasMessageNotContaining(PASSWORD);
    }

    @Test
    void aBadTrustStoreSettingStopsTheStartNamingThePropertyButNotThePassword() throws IOException {
        startupFails(c -> c.setTrustStore(dir.resolve("missing.p12").toString()), "is not a readable file");
        startupFails(c -> c.setTrustStore(dir.toString()), "is not a readable file");
        startupFails(
                c -> {
                    c.setTrustStore(trustStore.toString());
                    c.setTrustStorePassword(PASSWORD);
                    c.setTrustStoreType("NOSUCH");
                },
                "cannot be used as a NOSUCH store");
        startupFails(c -> c.setTrustStorePassword(PASSWORD), "trust-store-password is set but trust-store is not");
        Path notAStore = Files.writeString(dir.resolve("garbage.p12"), "not a keystore");
        startupFails(
                c -> {
                    c.setTrustStore(notAStore.toString());
                    c.setTrustStorePassword(PASSWORD);
                },
                "cannot be read as a PKCS12 store");
    }

    @Test
    void theTrustStorePasswordNeverAppearsInToString() {
        GitlabAccountConfig config = account();
        config.setTrustStorePassword(PASSWORD);
        assertThat(config.toString()).doesNotContain(PASSWORD);
    }
}
