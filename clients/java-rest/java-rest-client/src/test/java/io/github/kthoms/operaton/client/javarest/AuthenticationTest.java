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
    void incompleteCredentialsAreRefusedWithoutEchoingThem() {
        assertThatThrownBy(() -> OperatonClientConfig.builder().basicAuth("u", null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> OperatonClientConfig.builder().basicAuth(null, "p"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> OperatonClientConfig.builder().basicAuth("", "p"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> OperatonClientConfig.builder().bearerToken(null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> OperatonClientConfig.builder().bearerToken(""))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> OperatonClientConfig.builder().bearerToken(" "))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aUserNameWithAColonIsRefused() {
        assertThatThrownBy(() -> OperatonClientConfig.builder().basicAuth("a:b", "c"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("colon")
                .hasMessageNotContaining("a:b");
    }

    @Test
    void aTokenWithWhitespaceOrAControlCharacterIsRefusedWithoutEchoingIt() {
        for (String token :
                new String[] {"s3cr3t-token\n", "s3cr3t\r\nX-Evil: 1", "s3cr3t token", "s3cr3t\ttoken", "s3cr3t\u0000"
                }) {
            assertThatThrownBy(() -> OperatonClientConfig.builder().bearerToken(token))
                    .isInstanceOf(IllegalArgumentException.class)
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain("s3cr3t"));
        }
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
    void noMessageAboutTheBaseUrlContainsItsCredentials() {
        for (String url : new String[] {
            "http://demo:pa55@localhost:8080/engine-rest",
            "http://demo:pa55@my_host/engine-rest",
            "http://demo:pa55@bad host/engine-rest",
            "ftp://demo:pa55@localhost/engine-rest",
            "http://pa55@localhost/engine-rest",
            "http://localhost/engine-rest?token=pa55",
            "http://localhost/engine-rest#pa55",
            "http://demo:pa55@example.com/engine-rest",
            "pa55://demo:pa55@",
            "http://[pa55"
        }) {
            assertThatThrownBy(() -> OperatonClientConfig.builder().baseUrl(url).build())
                    .as(url)
                    .isInstanceOf(IllegalStateException.class)
                    .satisfies(e -> {
                        assertThat(e.getMessage()).doesNotContain("pa55");
                        assertThat(e.getCause()).isNull();
                    });
        }
    }

    @Test
    void userInfoAQueryAndAFragmentInTheBaseUrlAreRefused() {
        assertThatThrownBy(() -> OperatonClientConfig.builder()
                        .baseUrl("http://demo:pa55@localhost:8080/engine-rest")
                        .build())
                .hasMessageContaining("basicAuth");
        assertThatThrownBy(() -> OperatonClientConfig.builder()
                        .baseUrl("http://localhost:8080/engine-rest?x=1")
                        .build())
                .hasMessageContaining("query");
        assertThatThrownBy(() -> OperatonClientConfig.builder()
                        .baseUrl("http://localhost:8080/engine-rest#frag")
                        .build())
                .hasMessageContaining("fragment");
    }

    @Test
    void plainHttpToAHostThatIsNotTheLocalMachineIsRefusedUnlessAllowed() {
        for (String url : new String[] {
            "http://engine.example.com/engine-rest",
            "http://10.0.0.5:8080/engine-rest",
            "http://192.168.64.2:8080/engine-rest"
        }) {
            assertThatThrownBy(() -> OperatonClientConfig.builder().baseUrl(url).build())
                    .as(url)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("allowInsecureHttp");
            assertThatThrownBy(() -> OperatonClientConfig.builder()
                            .baseUrl(url)
                            .bearerToken("t")
                            .build())
                    .as(url + " with a token")
                    .isInstanceOf(IllegalStateException.class);
            assertThat(OperatonClientConfig.builder()
                            .baseUrl(url)
                            .allowInsecureHttp(true)
                            .build()
                            .baseUrl())
                    .isEqualTo(url);
        }
    }

    @Test
    void aNameUnderDotLocalhostIsNotTrustedToBeThisMachineAndASchemeInCapitalsIsAccepted() {
        assertThatThrownBy(() -> OperatonClientConfig.builder()
                        .baseUrl("http://engine.localhost/engine-rest")
                        .build())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not the local machine");
        assertThat(OperatonClientConfig.builder()
                        .baseUrl("HTTP://localhost:8080/engine-rest")
                        .build()
                        .baseUrl())
                .isEqualTo("http://localhost:8080/engine-rest");
        assertThatThrownBy(() -> OperatonClientConfig.builder()
                        .baseUrl("HTTP://engine.example.com/engine-rest")
                        .build())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("plain http");
        assertThat(OperatonClientConfig.builder()
                        .baseUrl("HTTPS://engine.example.com/engine-rest")
                        .build()
                        .baseUrl())
                .isEqualTo("https://engine.example.com/engine-rest");
    }

    @Test
    void httpsToAnyHostAndPlainHttpToTheLocalMachineAreAccepted() {
        for (String url : new String[] {
            "https://engine.example.com/engine-rest",
            "http://localhost:8080/engine-rest",
            "http://LOCALHOST/engine-rest",
            "http://127.0.0.1:8080/engine-rest",
            "http://127.1.2.3/engine-rest",
            "http://[::1]:8080/engine-rest"
        }) {
            assertThat(OperatonClientConfig.builder().baseUrl(url).build().baseUrl())
                    .as(url)
                    .isEqualTo(url);
        }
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
        assertThat(apiClient.getHttpClient().followRedirects()).isEqualTo(HttpClient.Redirect.NEVER);
        assertThat(apiClient.getHttpClient().connectTimeout()).contains(OperatonRestApi.DEFAULT_CONNECT_TIMEOUT);
    }
}
