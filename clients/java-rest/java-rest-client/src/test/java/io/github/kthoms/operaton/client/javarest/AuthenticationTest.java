/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.client.javarest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.client.javarest.api.VersionApi;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AuthenticationTest {

    private StubServer stub;

    @BeforeEach
    void start() {
        stub = new StubServer().answering(StubServer.Response.json(200, "{\"version\":\"2.2.3\"}"));
    }

    @AfterEach
    void stop() {
        stub.close();
    }

    @Test
    void noAuthenticationSendsNoAuthorizationHeader() throws Exception {
        new VersionApi(OperatonClientConfig.builder()
                        .baseUrl(stub.baseUrl())
                        .build()
                        .apiClient())
                .getRestAPIVersion();

        assertThat(stub.last().header("Authorization")).isNull();
    }

    @Test
    void basicAuthenticationSendsTheUtf8EncodedCredentialsWithEveryRequest() throws Exception {
        VersionApi api = new VersionApi(OperatonClientConfig.builder()
                .baseUrl(stub.baseUrl())
                .basicAuth("jörg", "pässwörd:with:colons")
                .build()
                .apiClient());
        api.getRestAPIVersion();
        api.getRestAPIVersion();

        String expected = "Basic "
                + Base64.getEncoder().encodeToString("jörg:pässwörd:with:colons".getBytes(StandardCharsets.UTF_8));
        assertThat(stub.requests)
                .hasSize(2)
                .allSatisfy(r -> assertThat(r.header("Authorization")).isEqualTo(expected));
    }

    @Test
    void bearerAuthenticationSendsTheToken() throws Exception {
        new VersionApi(OperatonClientConfig.builder()
                        .baseUrl(stub.baseUrl())
                        .bearerToken("abc.def.ghi")
                        .build()
                        .apiClient())
                .getRestAPIVersion();

        assertThat(stub.last().header("Authorization")).isEqualTo("Bearer abc.def.ghi");
    }

    @Test
    void bothWaysAtOnceAreRefused() {
        assertThatThrownBy(() -> OperatonClientConfig.builder()
                        .baseUrl(stub.baseUrl())
                        .basicAuth("u", "p")
                        .bearerToken("t")
                        .build())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("either");
    }

    @Test
    void incompleteCredentialsAreRefused() {
        assertThatThrownBy(() -> OperatonClientConfig.builder()
                        .baseUrl(stub.baseUrl())
                        .basicAuth("u", null)
                        .build())
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> OperatonClientConfig.builder()
                        .baseUrl(stub.baseUrl())
                        .basicAuth("", "p")
                        .build())
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> OperatonClientConfig.builder()
                        .baseUrl(stub.baseUrl())
                        .bearerToken(" ")
                        .build())
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void credentialsAreNeverPartOfToString() {
        String basic = OperatonClientConfig.builder()
                .baseUrl(stub.baseUrl())
                .basicAuth("demo", "s3cr3t-pw")
                .build()
                .toString();
        String bearer = OperatonClientConfig.builder()
                .baseUrl(stub.baseUrl())
                .bearerToken("s3cr3t-token")
                .build()
                .toString();

        assertThat(basic).contains("basic(demo)").doesNotContain("s3cr3t-pw");
        assertThat(bearer).contains("bearer").doesNotContain("s3cr3t-token");
    }

    @Test
    void theBaseUrlIsChecked() {
        assertThatThrownBy(() -> OperatonClientConfig.builder().build()).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> OperatonClientConfig.builder()
                        .baseUrl("localhost:8080/engine-rest")
                        .build())
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> OperatonClientConfig.builder()
                        .baseUrl("ftp://localhost/engine-rest")
                        .build())
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> OperatonClientConfig.builder()
                        .baseUrl("http://bad host/")
                        .build())
                .isInstanceOf(IllegalStateException.class);
        assertThat(OperatonClientConfig.builder()
                        .baseUrl("http://localhost:8080/engine-rest//")
                        .build()
                        .baseUrl())
                .isEqualTo("http://localhost:8080/engine-rest");
    }

    @Test
    void timeoutsMustBePositiveAndDefaultToTheDocumentedOnes() {
        OperatonClientConfig config =
                OperatonClientConfig.builder().baseUrl(stub.baseUrl()).build();
        assertThat(config.connectTimeout()).isEqualTo(OperatonRestApi.DEFAULT_CONNECT_TIMEOUT);
        assertThat(config.readTimeout()).isEqualTo(OperatonRestApi.DEFAULT_READ_TIMEOUT);
        assertThatThrownBy(() -> OperatonClientConfig.builder()
                        .baseUrl(stub.baseUrl())
                        .readTimeout(Duration.ZERO)
                        .build())
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> OperatonClientConfig.builder()
                        .baseUrl(stub.baseUrl())
                        .connectTimeout(Duration.ofSeconds(-1))
                        .build())
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aCallersHttpClientBuilderIsUsed() throws Exception {
        HttpClient.Builder builder = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1);
        ApiClient apiClient = OperatonClientConfig.builder()
                .baseUrl(stub.baseUrl())
                .httpClientBuilder(builder)
                .build()
                .apiClient();

        assertThat(apiClient.getHttpClient().version()).isEqualTo(HttpClient.Version.HTTP_1_1);
        assertThat(apiClient.getHttpClient().connectTimeout()).contains(OperatonRestApi.DEFAULT_CONNECT_TIMEOUT);
    }
}
