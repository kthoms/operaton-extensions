/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider.internal;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import io.github.kthoms.operaton.plugin.secretsprovider.SecretsProviderException;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

/** Answers a real Vault does not produce on demand: over-size, too deep, not JSON, stalled. */
class VaultAnswersTest {

    @RegisterExtension
    static WireMockExtension vault = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    private VaultSecretProvider provider(Duration timeout) {
        return new VaultSecretProvider(new VaultConfig(
                URI.create(vault.baseUrl() + "/"),
                "secret",
                VaultConfig.AuthMethod.TOKEN,
                "hvs.test-token",
                null,
                null,
                null,
                null,
                timeout));
    }

    private static String padded(int totalBytes) {
        String head = "{\"data\":{\"data\":{\"api-token\":\"v\"}},\"pad\":\"";
        String tail = "\"}";
        return head + "x".repeat(totalBytes - head.length() - tail.length()) + tail;
    }

    @Test
    void anAnswerAtTheSizeLimitIsReadAndOneByteMoreFails() {
        vault.stubFor(get(urlEqualTo("/v1/secret/data/at")).willReturn(okJson(padded(VaultHttp.MAX_RESPONSE_BYTES))));
        vault.stubFor(
                get(urlEqualTo("/v1/secret/data/over")).willReturn(okJson(padded(VaultHttp.MAX_RESPONSE_BYTES + 1))));
        VaultSecretProvider provider = provider(Duration.ofSeconds(5));

        assertThat(provider.lookup(SecretName.parse("at/api-token")).value()).isEqualTo("v");
        assertThatThrownBy(() -> provider.lookup(SecretName.parse("over/api-token")))
                .isInstanceOf(SecretsProviderException.class)
                .hasMessageContaining("is larger than the allowed 1048576 bytes");
    }

    @Test
    void nestingAtTheDepthLimitIsReadAndOneLevelMoreFails() {
        // the secret object sits at depth 3 (root, data, data); the padding reaches the given depth
        vault.stubFor(get(urlEqualTo("/v1/secret/data/at"))
                .willReturn(okJson("{\"data\":{\"data\":{\"api-token\":\"v\"}},\"deep\":" + nested(63) + "}")));
        vault.stubFor(get(urlEqualTo("/v1/secret/data/over"))
                .willReturn(okJson("{\"data\":{\"data\":{\"api-token\":\"v\"}},\"deep\":" + nested(64) + "}")));
        VaultSecretProvider provider = provider(Duration.ofSeconds(5));

        assertThat(provider.lookup(SecretName.parse("at/api-token")).value()).isEqualTo("v");
        assertThatThrownBy(() -> provider.lookup(SecretName.parse("over/api-token")))
                .hasMessageContaining("is not valid JSON or nested deeper than 64 levels");
    }

    private static String nested(int levels) {
        return "[".repeat(levels) + "]".repeat(levels);
    }

    @Test
    void aBodyThatIsNotJsonFailsWithoutQuotingIt() {
        vault.stubFor(get(urlEqualTo("/v1/secret/data/crm"))
                .willReturn(aResponse().withStatus(200).withBody("<html>leaked-secret-text</html>")));

        assertThatThrownBy(() -> provider(Duration.ofSeconds(5)).lookup(SecretName.parse("crm/api-token")))
                .hasMessageContaining("is not valid JSON")
                .hasMessageNotContaining("leaked-secret-text");
    }

    @Test
    void aStalledAnswerFailsWithinTheRequestTimeout() {
        vault.stubFor(get(urlEqualTo("/v1/secret/data/slow"))
                .willReturn(
                        okJson("{\"data\":{\"data\":{\"api-token\":\"v\"}}}").withChunkedDribbleDelay(5, 3_000)));
        long started = System.nanoTime();

        assertThatThrownBy(() -> provider(Duration.ofMillis(500)).lookup(SecretName.parse("slow/api-token")))
                .hasMessageContaining("no complete answer to reading 'secret/slow' within 500 ms");
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofMillis(2_500));
    }

    @Test
    void otherStatusesFailWithVaultsErrors() {
        vault.stubFor(get(urlEqualTo("/v1/secret/data/crm"))
                .willReturn(aResponse().withStatus(503).withBody("{\"errors\":[\"Vault is sealed\"]}")));

        assertThatThrownBy(() -> provider(Duration.ofSeconds(5)).lookup(SecretName.parse("crm/api-token")))
                .hasMessage(
                        "Secret 'crm/api-token': Vault answered HTTP 503 for reading 'secret/crm': Vault is sealed");
    }

    @Test
    void anAnswerWithoutTheKv2ShapeFails() {
        vault.stubFor(get(urlEqualTo("/v1/secret/data/crm")).willReturn(okJson("{\"data\":{\"api-token\":\"v\"}}")));

        assertThatThrownBy(() -> provider(Duration.ofSeconds(5)).lookup(SecretName.parse("crm/api-token")))
                .hasMessageContaining("has no data.data object (is the mount a KV version 2 engine?)");
    }

    @Test
    void anAddressWithAPathKeepsItsPath() {
        vault.stubFor(get(urlEqualTo("/vault/v1/secret/data/crm"))
                .willReturn(okJson("{\"data\":{\"data\":{\"api-token\":\"behind-proxy\"}}}")));
        VaultSecretProvider behindProxy = new VaultSecretProvider(new VaultConfig(
                URI.create(vault.baseUrl() + "/vault/"),
                "secret",
                VaultConfig.AuthMethod.TOKEN,
                "hvs.test-token",
                null,
                null,
                null,
                null,
                Duration.ofSeconds(5)));

        assertThat(behindProxy.lookup(SecretName.parse("crm/api-token")).value())
                .isEqualTo("behind-proxy");
    }

    @Test
    void aTokenFileIsReadAgainAfterA403(@TempDir Path dir) throws IOException {
        Path tokenFile = Files.writeString(dir.resolve("sink"), "hvs.first\n");
        vault.stubFor(get(urlEqualTo("/v1/secret/data/rotated"))
                .withHeader("X-Vault-Token", equalTo("hvs.first"))
                .willReturn(aResponse().withStatus(403).withBody("{\"errors\":[\"permission denied\"]}")));
        vault.stubFor(get(urlEqualTo("/v1/secret/data/rotated"))
                .withHeader("X-Vault-Token", equalTo("hvs.second"))
                .willReturn(okJson("{\"data\":{\"data\":{\"key\":\"after-rotation\"}}}")));
        VaultSecretProvider provider = new VaultSecretProvider(new VaultConfig(
                URI.create(vault.baseUrl() + "/"),
                "secret",
                VaultConfig.AuthMethod.TOKEN,
                null,
                tokenFile,
                null,
                null,
                null,
                Duration.ofSeconds(5)));

        vault.stubFor(get(urlEqualTo("/v1/secret/data/warmup"))
                .withHeader("X-Vault-Token", equalTo("hvs.first"))
                .willReturn(okJson("{\"data\":{\"data\":{\"key\":\"v\"}}}")));
        assertThat(provider.lookup(SecretName.parse("warmup/key")).value()).isEqualTo("v"); // reads hvs.first
        Files.writeString(tokenFile, "hvs.second\n"); // the agent rotated the token

        assertThat(provider.lookup(SecretName.parse("rotated/key")).value()).isEqualTo("after-rotation");
    }

    @Test
    void anInvalidationOfAStaleTokenKeepsTheCurrentOne(@TempDir Path dir) throws IOException {
        Path tokenFile = Files.writeString(dir.resolve("sink"), "hvs.one");
        VaultConfig config = new VaultConfig(
                URI.create(vault.baseUrl() + "/"),
                "secret",
                VaultConfig.AuthMethod.TOKEN,
                null,
                tokenFile,
                null,
                null,
                null,
                Duration.ofSeconds(5));
        VaultAuthenticator authenticator = new VaultAuthenticator(
                config, new VaultHttp(config.address(), config.requestTimeout()), System::nanoTime);

        assertThat(authenticator.token()).isEqualTo("hvs.one");
        Files.writeString(tokenFile, "hvs.two");
        authenticator.invalidate("hvs.stale-from-another-thread");
        assertThat(authenticator.token()).isEqualTo("hvs.one");
        authenticator.invalidate("hvs.one");
        assertThat(authenticator.token()).isEqualTo("hvs.two");
    }
}
