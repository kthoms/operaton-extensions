/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.rss.feed;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static io.github.kthoms.operaton.connector.rss.feed.Feeds.item;
import static io.github.kthoms.operaton.connector.rss.feed.Feeds.rss;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import io.github.kthoms.operaton.connector.rss.RssConnectorException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Conditional GET with ETag and Last-Modified against a real local HTTP server (WireMock). */
class ConditionalGetTest {

    static final String LAST_MODIFIED = "Tue, 03 Mar 2026 09:00:00 GMT";
    static WireMockServer server;
    static FeedService service;

    @BeforeAll
    static void start() {
        server = new WireMockServer(WireMockConfiguration.options().dynamicPort());
        server.start();
        service = new FeedService(new Settings(
                Settings.DEFAULT_MAX_FEED_BYTES,
                100,
                Duration.ofSeconds(5),
                Duration.ofSeconds(5),
                List.of("127.0.0.1:" + server.port()),
                true,
                2000));
    }

    @AfterAll
    static void stop() {
        server.stop();
    }

    @BeforeEach
    void reset() {
        server.resetAll();
        // a feed server with validators: the current version answers 304 to a request that names it
        server.stubFor(get(urlEqualTo("/feed"))
                .atPriority(5)
                .willReturn(aResponse()
                        .withHeader("ETag", "\"v2\"")
                        .withHeader("Last-Modified", LAST_MODIFIED)
                        .withBody(rss(
                                item("n-2", "Tue, 03 Mar 2026 09:00:00 GMT", "Second"),
                                item("n-1", "Mon, 02 Mar 2026 09:00:00 GMT", "First")))));
        server.stubFor(get(urlEqualTo("/feed"))
                .atPriority(1)
                .withHeader("If-None-Match", equalTo("\"v2\""))
                .willReturn(aResponse().withStatus(304).withHeader("ETag", "\"v2\"")));
        server.stubFor(get(urlEqualTo("/feed"))
                .atPriority(2)
                .withHeader("If-Modified-Since", equalTo(LAST_MODIFIED))
                .willReturn(aResponse().withStatus(304)));
    }

    static String url() {
        return "http://127.0.0.1:" + server.port() + "/feed";
    }

    @Test
    void theFirstReadReturnsTheValidatorsOfTheAnswer() {
        FetchResult result = service.fetch(FetchRequest.of(url()));

        assertThat(result.notModified()).isFalse();
        assertThat(result.entries()).hasSize(2);
        assertThat(result.etag()).isEqualTo("\"v2\"");
        assertThat(result.lastModified()).isEqualTo(LAST_MODIFIED);
    }

    @Test
    void anUnchangedFeedIsNotModifiedWithoutEntriesAndKeepsTheMarkers() {
        FetchResult result = service.fetch(new FetchRequest(url(), "n-1", null, "\"v2\"", LAST_MODIFIED, null));

        assertThat(result.notModified()).isTrue();
        assertThat(result.entries()).isEmpty();
        assertThat(result.hasMore()).isFalse();
        assertThat(result.markerFound()).isNull();
        assertThat(result.nextSinceId()).isEqualTo("n-1");
        assertThat(result.nextSinceDate()).isNull();
        assertThat(result.etag()).isEqualTo("\"v2\"");
        // the 304 carries no Last-Modified: the one that was sent is kept
        assertThat(result.lastModified()).isEqualTo(LAST_MODIFIED);
        assertThat(result.feedTitle()).isNull();
        assertThat(result.feedType()).isNull();
        server.verify(getRequestedFor(urlEqualTo("/feed"))
                .withHeader("If-None-Match", equalTo("\"v2\""))
                .withHeader("If-Modified-Since", equalTo(LAST_MODIFIED)));
    }

    @Test
    void lastModifiedAloneMakesTheRequestConditional() {
        Instant since = Instant.parse("2026-03-02T09:00:00Z");

        FetchResult result = service.fetch(new FetchRequest(url(), null, since, null, LAST_MODIFIED, null));

        assertThat(result.notModified()).isTrue();
        assertThat(result.nextSinceDate()).isEqualTo(since);
        assertThat(result.etag()).isNull();
        server.verify(getRequestedFor(urlEqualTo("/feed"))
                .withHeader("If-None-Match", absent())
                .withHeader("If-Modified-Since", equalTo(LAST_MODIFIED)));
    }

    @Test
    void aChangedFeedIsReadWithItsNewValidators() {
        FetchResult result = service.fetch(new FetchRequest(url(), "n-1", null, "\"v1\"", null, null));

        assertThat(result.notModified()).isFalse();
        assertThat(result.entries()).extracting(FeedEntry::id).containsExactly("n-2");
        assertThat(result.etag()).isEqualTo("\"v2\"");
        assertThat(result.lastModified()).isEqualTo(LAST_MODIFIED);
    }

    @Test
    void aServerWithoutValidatorsGivesNull() {
        server.stubFor(get(urlEqualTo("/plain"))
                .willReturn(aResponse().withBody(rss(item("n-1", "Mon, 02 Mar 2026 09:00:00 GMT", "First")))));

        FetchResult result = service.fetch(FetchRequest.of("http://127.0.0.1:" + server.port() + "/plain"));

        assertThat(result.etag()).isNull();
        assertThat(result.lastModified()).isNull();
    }

    @Test
    void a304ToAnUnconditionalRequestFails() {
        server.stubFor(get(urlEqualTo("/odd")).willReturn(aResponse().withStatus(304)));

        assertThatThrownBy(() -> service.fetch(FetchRequest.of("http://127.0.0.1:" + server.port() + "/odd")))
                .isInstanceOf(RssConnectorException.class)
                .hasMessage("The server 127.0.0.1 answered 304 Not Modified to a request without etag or lastModified");
    }

    @Test
    void aValidatorWithALineBreakIsRefusedBeforeAnyRequest() {
        assertThatThrownBy(() -> new FetchRequest(url(), null, null, "\"v2\"\r\nX-Injected: 1", null, null))
                .isInstanceOf(RssConnectorException.class)
                .hasMessage("Parameter 'etag' must not contain control characters");
        assertThatThrownBy(() -> new FetchRequest(url(), null, null, null, "x".repeat(2049), null))
                .isInstanceOf(RssConnectorException.class)
                .hasMessage("Parameter 'lastModified' is longer than 2048 characters, was 2049");
        assertThat(server.getAllServeEvents()).isEmpty();
    }
}
