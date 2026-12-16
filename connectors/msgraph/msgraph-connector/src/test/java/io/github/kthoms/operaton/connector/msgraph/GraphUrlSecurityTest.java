/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.msgraph.internal.GraphAction;
import io.github.kthoms.operaton.connector.msgraph.internal.Uris;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Plain http only for loopback; download redirects are https only and resolved against the request URL. */
class GraphUrlSecurityTest {

    @BeforeEach
    void setUp() {
        GraphStub.reset();
    }

    @Test
    void httpIsRefusedForAuthorityAndBaseUrlExceptOnLoopback() {
        for (String url : new String[] {
            "http://login.example.com", "http://graph.example.com/v1.0", "http://10.0.0.5", "http://localhost.evil.com"
        }) {
            GraphAccountConfig authority = GraphStub.app();
            authority.setAuthority(url);
            assertThatThrownBy(() -> new GraphAccountRegistry(Map.of("a", authority), null))
                    .as("authority %s", url)
                    .hasMessageContaining("authority must be an https URL");
            GraphAccountConfig base = GraphStub.app();
            base.setBaseUrl(url);
            assertThatThrownBy(() -> new GraphAccountRegistry(Map.of("a", base), null))
                    .as("base-url %s", url)
                    .hasMessageContaining("base-url must be an https URL");
        }
        for (String url : new String[] {
            "https://login.example.com",
            "http://localhost:8089",
            "http://127.0.0.1:9",
            "http://[::1]:9",
            "HTTP://LOCALHOST"
        }) {
            GraphAccountConfig config = GraphStub.app();
            config.setAuthority(url);
            config.setBaseUrl(url + "/v1.0");
            new GraphAccountRegistry(Map.of("a", config), null);
        }
    }

    @Test
    void uriSecurityTable() {
        assertThat(Uris.isSecure(java.net.URI.create("https://x.example.com/a")))
                .isTrue();
        assertThat(Uris.isSecure(java.net.URI.create("http://localhost/a"))).isTrue();
        assertThat(Uris.isSecure(java.net.URI.create("http://x.example.com/a"))).isFalse();
        assertThat(Uris.isSecure(java.net.URI.create("ftp://localhost/a"))).isFalse();
        assertThat(Uris.isSecure(java.net.URI.create("/relative"))).isFalse();
    }

    private GraphAccountRegistry registry() {
        return new GraphAccountRegistry(Map.of("app", GraphStub.app()), "app");
    }

    private Map<String, Object> download(String location) {
        GraphStub.SERVER.stubFor(get(urlPathEqualTo("/v1.0/drives/b!defaultDrive/items/i1"))
                .willReturn(aResponse().withBody("{\"id\":\"i1\",\"name\":\"a\",\"size\":2,\"file\":{}}")));
        GraphStub.SERVER.stubFor(get(urlPathEqualTo("/v1.0/drives/b!defaultDrive/items/i1/content"))
                .willReturn(aResponse().withStatus(302).withHeader("Location", location)));
        GraphStub.SERVER.stubFor(
                get(urlEqualTo("/files/x")).willReturn(aResponse().withBody("ok")));
        Map<String, Object> params = new HashMap<>();
        params.put("itemId", "i1");
        return GraphAction.DRIVE_DOWNLOAD.execute(registry(), params);
    }

    @Test
    void aRelativeRedirectIsResolvedAgainstTheRequestUrlAndCarriesNoToken() {
        GraphDownload download = (GraphDownload) download("/files/x").get("download");
        assertThat(download.getText()).isEqualTo("ok");
        GraphStub.SERVER.verify(getRequestedFor(urlEqualTo("/files/x")).withHeader("Authorization", absent()));
    }

    @Test
    void aRelativeRedirectOfASecondHopResolvesAgainstThePreviousHop() {
        GraphStub.SERVER.stubFor(get(urlPathEqualTo("/v1.0/drives/b!defaultDrive/items/i1"))
                .willReturn(aResponse().withBody("{\"id\":\"i1\",\"name\":\"a\",\"size\":3,\"file\":{}}")));
        GraphStub.SERVER.stubFor(get(urlPathEqualTo("/v1.0/drives/b!defaultDrive/items/i1/content"))
                .willReturn(aResponse().withStatus(302).withHeader("Location", "/files/hop1/a")));
        GraphStub.SERVER.stubFor(get(urlEqualTo("/files/hop1/a"))
                .willReturn(aResponse().withStatus(302).withHeader("Location", "b")));
        GraphStub.SERVER.stubFor(
                get(urlEqualTo("/files/hop1/b")).willReturn(aResponse().withBody("two")));
        Map<String, Object> params = new HashMap<>();
        params.put("itemId", "i1");
        GraphDownload download = (GraphDownload)
                GraphAction.DRIVE_DOWNLOAD.execute(registry(), params).get("download");
        assertThat(download.getText()).isEqualTo("two");
        GraphStub.SERVER.verify(getRequestedFor(urlEqualTo("/files/hop1/b")).withHeader("Authorization", absent()));
    }

    @Test
    void aNonHttpsRedirectToAnotherHostIsRefusedWithoutNamingTheUrl() {
        assertThatThrownBy(() -> download("http://files.example.com/secret-tempauth-token"))
                .isInstanceOf(GraphException.class)
                .hasMessageContaining("not https")
                .hasMessageNotContaining("secret-tempauth-token")
                .hasMessageNotContaining("files.example.com");
    }

    @Test
    void anInvalidRedirectLocationIsAGraphExceptionWithoutTheUrl() {
        assertThatThrownBy(() -> download("http://[bad/secret-tempauth-token"))
                .isInstanceOf(GraphException.class)
                .hasMessageContaining("invalid redirect Location")
                .hasMessageNotContaining("secret-tempauth-token");
    }

    @Test
    void aSemicolonInAPathSegmentIsEncoded() {
        assertThat(Uris.segment("x", "a;b")).isEqualTo("a%3Bb");
    }
}
