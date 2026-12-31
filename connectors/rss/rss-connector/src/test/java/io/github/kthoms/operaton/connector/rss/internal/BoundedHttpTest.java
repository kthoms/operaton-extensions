/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.rss.internal;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import io.github.kthoms.operaton.connector.rss.RssConnectorException;
import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The client resolves host names only through the given resolver and connects to exactly what it returns: a name
 * that no DNS knows reaches the local server because the resolver says so, once per connection.
 */
class BoundedHttpTest {

    static WireMockServer server;

    @BeforeAll
    static void start() {
        server = new WireMockServer(WireMockConfiguration.options().dynamicPort());
        server.start();
        server.stubFor(get(urlEqualTo("/feed"))
                .willReturn(aResponse().withHeader("ETag", "\"v1\"").withBody("<rss/>")));
    }

    @AfterAll
    static void stop() {
        server.stop();
    }

    @Test
    void theConnectionGoesToTheAddressTheResolverReturned() {
        List<String> lookups = new ArrayList<>();
        try (BoundedHttp http = new BoundedHttp(Duration.ofSeconds(2), host -> {
            lookups.add(host);
            return new InetAddress[] {InetAddress.getLoopbackAddress()};
        })) {
            BoundedHttp.Response response = http.exchange(
                    URI.create("http://feeds.invalid:" + server.port() + "/feed"),
                    Map.of("Accept", "application/rss+xml"),
                    "feeds.invalid",
                    1024,
                    Duration.ofSeconds(5),
                    Duration.ofSeconds(5));

            assertThat(response.status()).isEqualTo(200);
            assertThat(new String(response.body(), StandardCharsets.UTF_8)).isEqualTo("<rss/>");
            assertThat(response.etag()).isEqualTo("\"v1\"");
            assertThat(lookups).containsExactly("feeds.invalid");
            server.verify(
                    getRequestedFor(urlEqualTo("/feed")).withHeader("Host", equalTo("feeds.invalid:" + server.port())));
        }
    }

    @Test
    void aResolverThatRefusesStopsTheExchangeWithItsOwnMessage() {
        try (BoundedHttp http = new BoundedHttp(Duration.ofSeconds(2), host -> {
            throw new RssConnectorException("The host 'feeds.invalid' resolves to an internal address");
        })) {
            assertThatThrownBy(() -> http.exchange(
                            URI.create("http://feeds.invalid:" + server.port() + "/other"),
                            Map.of(),
                            "feeds.invalid",
                            1024,
                            Duration.ofSeconds(5),
                            Duration.ofSeconds(5)))
                    .isInstanceOf(RssConnectorException.class)
                    .hasMessage("The host 'feeds.invalid' resolves to an internal address");
            server.verify(0, getRequestedFor(urlEqualTo("/other")));
        }
    }

    @Test
    void aClosedClientRefusesExchanges() {
        BoundedHttp http =
                new BoundedHttp(Duration.ofSeconds(2), host -> new InetAddress[] {InetAddress.getLoopbackAddress()});
        http.close();
        http.close();

        assertThat(http.isClosed()).isTrue();
        assertThatThrownBy(() -> http.exchange(
                        URI.create("http://feeds.invalid:" + server.port() + "/feed"),
                        Map.of(),
                        "feeds.invalid",
                        1024,
                        Duration.ofSeconds(5),
                        Duration.ofSeconds(5)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("The HTTP client of the RSS connector is closed");
    }
}
