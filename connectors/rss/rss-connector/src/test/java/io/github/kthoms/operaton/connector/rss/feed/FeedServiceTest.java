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
import static io.github.kthoms.operaton.connector.rss.feed.Feeds.atom;
import static io.github.kthoms.operaton.connector.rss.feed.Feeds.entry;
import static io.github.kthoms.operaton.connector.rss.feed.Feeds.item;
import static io.github.kthoms.operaton.connector.rss.feed.Feeds.rss;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import io.github.kthoms.operaton.connector.rss.RssConnectorException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Download, parsing and entry selection against a real local HTTP server (WireMock) serving RSS 2.0 and Atom. */
class FeedServiceTest {

    static WireMockServer server;
    static FeedService service;

    static final String NEWEST = item("n-3", "Tue, 03 Mar 2026 09:00:00 GMT", "Third notice");
    static final String MIDDLE = item("n-2", "Mon, 02 Mar 2026 15:30:00 +0100", "Second notice");
    static final String OLDEST = item("n-1", "Sun, 01 Mar 2026 08:00:00 GMT", "First notice");

    @BeforeAll
    static void start() {
        server = new WireMockServer(WireMockConfiguration.options().dynamicPort());
        server.start();
        service = new FeedService(settings(Settings.DEFAULT_MAX_FEED_BYTES, Settings.DEFAULT_MAX_ENTRIES));
    }

    static Settings settings(long maxBytes, int maxEntries) {
        return new Settings(
                maxBytes,
                maxEntries,
                Duration.ofSeconds(5),
                Duration.ofSeconds(5),
                List.of("127.0.0.1:" + server.port()),
                true,
                2000);
    }

    @AfterAll
    static void stop() {
        server.stop();
    }

    @BeforeEach
    void reset() {
        server.resetAll();
    }

    static String url(String path) {
        return "http://127.0.0.1:" + server.port() + path;
    }

    static void serve(String path, String body) {
        server.stubFor(get(urlEqualTo(path))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/rss+xml")
                        .withBody(body)));
    }

    static List<String> ids(FetchResult result) {
        return result.entries().stream().map(FeedEntry::id).toList();
    }

    @Test
    void anRssFeedIsReadOldestEntryFirstWithEveryField() {
        serve(
                "/rss",
                rss(
                        NEWEST.replace(
                                "</item>",
                                "<author>alice@example.org (Alice)</author><category>banking</category><category> </category><category>capital</category></item>"),
                        MIDDLE,
                        OLDEST));

        FetchResult result = service.fetch(FetchRequest.of(url("/rss")));

        assertThat(result.notModified()).isFalse();
        assertThat(result.feedType()).isEqualTo("rss_2.0");
        assertThat(result.feedTitle()).isEqualTo("Regulator notices");
        assertThat(result.feedLink()).isEqualTo("https://regulator.example.org/notices");
        assertThat(ids(result)).containsExactly("n-1", "n-2", "n-3");
        FeedEntry newest = result.entries().get(2);
        assertThat(newest.toMap())
                .containsExactly(
                        java.util.Map.entry("id", "n-3"),
                        java.util.Map.entry("title", "Third notice"),
                        java.util.Map.entry("link", "https://regulator.example.org/notices/n-3"),
                        java.util.Map.entry("published", "2026-03-03T09:00:00Z"),
                        java.util.Map.entry("author", "alice@example.org (Alice)"),
                        java.util.Map.entry("summary", "Summary of Third notice"),
                        java.util.Map.entry("categories", List.of("banking", "capital")));
        assertThat(result.entries().get(1).published()).isEqualTo(Instant.parse("2026-03-02T14:30:00Z"));
        assertThat(result.markerFound()).isNull();
        assertThat(result.hasMore()).isFalse();
        assertThat(result.nextSinceId()).isEqualTo("n-3");
        assertThat(result.nextSinceDate()).isEqualTo(Instant.parse("2026-03-03T09:00:00Z"));
        server.verify(getRequestedFor(urlEqualTo("/rss"))
                .withHeader("User-Agent", equalTo("operaton-rss-connector"))
                .withHeader("If-None-Match", absent())
                .withHeader("If-Modified-Since", absent()));
    }

    @Test
    void anRssItemWithoutGuidIsIdentifiedByItsLink() {
        serve("/rss", rss("<item><title>No guid</title><link>https://regulator.example.org/x</link></item>", OLDEST));

        FetchResult result = service.fetch(FetchRequest.of(url("/rss")));

        assertThat(ids(result)).containsExactly("n-1", "https://regulator.example.org/x");
        assertThat(result.entries().get(1).toMap()).doesNotContainKeys("published", "updated", "summary", "author");
    }

    @Test
    void anAtomFeedIsReadWithPublishedAndUpdated() {
        serve(
                "/atom",
                atom(
                        entry("urn:entry:2", "2026-03-03T10:00:00Z", null, "Draft standard"),
                        entry("urn:entry:1", "2026-03-02T12:00:00+01:00", "2026-03-01T09:00:00Z", "Final standard")));

        FetchResult result = service.fetch(FetchRequest.of(url("/atom")));

        assertThat(result.feedType()).isEqualTo("atom_1.0");
        assertThat(result.feedTitle()).isEqualTo("Standards updates");
        assertThat(ids(result)).containsExactly("urn:entry:1", "urn:entry:2");
        FeedEntry first = result.entries().get(0);
        assertThat(first.published()).isEqualTo(Instant.parse("2026-03-01T09:00:00Z"));
        assertThat(first.updated()).isEqualTo(Instant.parse("2026-03-02T11:00:00Z"));
        assertThat(first.summary()).isEqualTo("About Final standard");
        assertThat(first.link()).isEqualTo("https://standards.example.org/urn-entry-1");
        // without <published> the update date orders the entry
        assertThat(result.entries().get(1).date()).isEqualTo(Instant.parse("2026-03-03T10:00:00Z"));
        assertThat(result.nextSinceDate()).isEqualTo(Instant.parse("2026-03-03T10:00:00Z"));
    }

    @Test
    void sinceIdReturnsTheEntriesAboveIt() {
        serve("/rss", rss(NEWEST, MIDDLE, OLDEST));

        FetchResult result = service.fetch(new FetchRequest(url("/rss"), "n-1", null, null, null, null));

        assertThat(ids(result)).containsExactly("n-2", "n-3");
        assertThat(result.markerFound()).isTrue();
        assertThat(result.nextSinceId()).isEqualTo("n-3");
    }

    @Test
    void sinceIdOfTheNewestEntryReturnsNothingAndKeepsTheMarker() {
        serve("/rss", rss(NEWEST, MIDDLE, OLDEST));

        FetchResult result = service.fetch(new FetchRequest(url("/rss"), "n-3", null, null, null, null));

        assertThat(result.entries()).isEmpty();
        assertThat(result.markerFound()).isTrue();
        assertThat(result.nextSinceId()).isEqualTo("n-3");
        assertThat(result.nextSinceDate()).isNull();
    }

    @Test
    void aSinceIdThatIsNoLongerInTheFeedReturnsEveryEntry() {
        serve("/rss", rss(NEWEST, MIDDLE));

        FetchResult result = service.fetch(new FetchRequest(url("/rss"), "n-0", null, null, null, null));

        assertThat(ids(result)).containsExactly("n-2", "n-3");
        assertThat(result.markerFound()).isFalse();
    }

    @Test
    void sinceIdFailsForAFeedWithAnEntryWithoutIdOrLink() {
        serve("/rss", rss(NEWEST, "<item><title>Anonymous</title></item>"));

        assertThatThrownBy(() -> service.fetch(new FetchRequest(url("/rss"), "n-3", null, null, null, null)))
                .isInstanceOf(RssConnectorException.class)
                .hasMessage(
                        "Entry 2 of the feed from 127.0.0.1 has neither an id (guid) nor a link, so 'sinceId' cannot be used with this feed: use 'sinceDate'");
    }

    @Test
    void sinceDateReturnsTheEntriesDatedStrictlyAfterItByDate() {
        // feed order is not date order here: the selection sorts by date
        serve("/rss", rss(MIDDLE, NEWEST, OLDEST));

        FetchResult result = service.fetch(
                new FetchRequest(url("/rss"), null, Instant.parse("2026-03-01T08:00:00Z"), null, null, null));

        assertThat(ids(result)).containsExactly("n-2", "n-3");
        assertThat(result.nextSinceDate()).isEqualTo(Instant.parse("2026-03-03T09:00:00Z"));
        assertThat(result.markerFound()).isNull();
    }

    @Test
    void sinceDateAtTheNewestEntryReturnsNothingAndKeepsTheMarker() {
        serve("/rss", rss(NEWEST, MIDDLE, OLDEST));
        Instant since = Instant.parse("2026-03-03T09:00:00Z");

        FetchResult result = service.fetch(new FetchRequest(url("/rss"), null, since, null, null, null));

        assertThat(result.entries()).isEmpty();
        assertThat(result.nextSinceDate()).isEqualTo(since);
        assertThat(result.nextSinceId()).isNull();
    }

    @Test
    void sinceDateFailsForAnEntryWithoutDate() {
        serve("/rss", rss(NEWEST, "<item><guid>n-x</guid><title>Undated</title></item>"));

        assertThatThrownBy(() -> service.fetch(
                        new FetchRequest(url("/rss"), null, Instant.parse("2026-01-01T00:00:00Z"), null, null, null)))
                .isInstanceOf(RssConnectorException.class)
                .hasMessage(
                        "Entry 2 of the feed from 127.0.0.1 has no date (published or updated), so 'sinceDate' cannot be used with this feed: use 'sinceId'");
    }

    @Test
    void maxResultsReturnsTheOldestNewEntriesAndTheNextReadTheRest() {
        serve("/rss", rss(NEWEST, MIDDLE, OLDEST));

        FetchResult first = service.fetch(new FetchRequest(url("/rss"), null, null, null, null, 2));
        assertThat(ids(first)).containsExactly("n-1", "n-2");
        assertThat(first.hasMore()).isTrue();
        assertThat(first.nextSinceId()).isEqualTo("n-2");

        FetchResult second = service.fetch(new FetchRequest(url("/rss"), first.nextSinceId(), null, null, null, 2));
        assertThat(ids(second)).containsExactly("n-3");
        assertThat(second.hasMore()).isFalse();
        assertThat(second.nextSinceId()).isEqualTo("n-3");
    }

    @Test
    void aPageThatLeftEntriesOutHandsOutNoValidators() {
        server.stubFor(get(urlEqualTo("/paged"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/rss+xml")
                        .withHeader("ETag", "\"v1\"")
                        .withHeader("Last-Modified", "Tue, 03 Mar 2026 09:00:00 GMT")
                        .withBody(rss(NEWEST, MIDDLE, OLDEST))));

        FetchResult page = service.fetch(new FetchRequest(url("/paged"), null, null, null, null, 2));
        assertThat(page.hasMore()).isTrue();
        assertThat(page.etag()).isNull();
        assertThat(page.lastModified()).isNull();

        FetchResult last = service.fetch(new FetchRequest(url("/paged"), page.nextSinceId(), null, null, null, 2));
        assertThat(last.hasMore()).isFalse();
        assertThat(last.etag()).isEqualTo("\"v1\"");
        assertThat(last.lastModified()).isEqualTo("Tue, 03 Mar 2026 09:00:00 GMT");
    }

    @Test
    void sinceIdTakesTheFirstOccurrenceOfADuplicatedGuidAsTheMarker() {
        serve("/dup", rss(NEWEST, MIDDLE, OLDEST, MIDDLE));

        FetchResult result = service.fetch(new FetchRequest(url("/dup"), "n-2", null, null, null, null));

        assertThat(ids(result)).containsExactly("n-3");
    }

    @Test
    void maxResultsEqualToTheNewEntriesHasNoMore() {
        serve("/rss", rss(NEWEST, MIDDLE, OLDEST));

        FetchResult result = service.fetch(new FetchRequest(url("/rss"), null, null, null, null, 3));

        assertThat(result.entries()).hasSize(3);
        assertThat(result.hasMore()).isFalse();
    }

    @Test
    void maxResultsByDateNeverSplitsEntriesOfTheSameDate() {
        String sameTime = "Mon, 02 Mar 2026 10:00:00 GMT";
        serve(
                "/rss",
                rss(
                        item("d", sameTime, "D"),
                        item("c", sameTime, "C"),
                        item("b", "Mon, 02 Mar 2026 09:00:00 GMT", "B"),
                        item("a", "Mon, 02 Mar 2026 08:00:00 GMT", "A")));
        Instant since = Instant.parse("2026-03-01T00:00:00Z");

        FetchResult first = service.fetch(new FetchRequest(url("/rss"), null, since, null, null, 3));
        // a, b, c would split c and d (same date): the cut moves before them
        assertThat(ids(first)).containsExactly("a", "b");
        assertThat(first.hasMore()).isTrue();
        assertThat(first.nextSinceDate()).isEqualTo(Instant.parse("2026-03-02T09:00:00Z"));

        FetchResult second = service.fetch(new FetchRequest(url("/rss"), null, first.nextSinceDate(), null, null, 3));
        assertThat(ids(second)).containsExactly("c", "d");
        assertThat(second.hasMore()).isFalse();

        assertThatThrownBy(() -> service.fetch(
                        new FetchRequest(url("/rss"), null, Instant.parse("2026-03-02T09:00:00Z"), null, null, 1)))
                .isInstanceOf(RssConnectorException.class)
                .hasMessageStartingWith("More than 1 new entries of the feed from 127.0.0.1 share the date");
    }

    @Test
    void maxResultsAboveMaxEntriesFailsBeforeAnyRequest() {
        FeedService small = new FeedService(settings(Settings.DEFAULT_MAX_FEED_BYTES, 5));

        assertThatThrownBy(() -> small.fetch(new FetchRequest(url("/rss"), null, null, null, null, 6)))
                .isInstanceOf(RssConnectorException.class)
                .hasMessage("Parameter 'maxResults' must be at most 5 (maxEntries), was 6");
        assertThat(server.getAllServeEvents()).isEmpty();
    }

    @Test
    void aFeedWithMoreEntriesThanMaxEntriesFails() {
        FeedService small = new FeedService(settings(Settings.DEFAULT_MAX_FEED_BYTES, 5));
        serve("/five", Feeds.rssWith(5));
        serve("/six", Feeds.rssWith(6));

        assertThat(small.fetch(FetchRequest.of(url("/five"))).entries()).hasSize(5);
        assertThatThrownBy(() -> small.fetch(FetchRequest.of(url("/six"))))
                .isInstanceOf(RssConnectorException.class)
                .hasMessage("The feed from 127.0.0.1 has 6 entries, more than the limit of 5 (maxEntries)");
    }

    @Test
    void aFeedLargerThanMaxFeedBytesFailsAndOneAtTheLimitIsRead() {
        String body = rss(NEWEST);
        int size = body.getBytes(StandardCharsets.UTF_8).length;
        serve("/rss", body);

        assertThat(new FeedService(settings(size, 10))
                        .fetch(FetchRequest.of(url("/rss")))
                        .entries())
                .hasSize(1);
        assertThatThrownBy(() -> new FeedService(settings(size - 1, 10)).fetch(FetchRequest.of(url("/rss"))))
                .isInstanceOf(RssConnectorException.class)
                .hasMessage("The feed from 127.0.0.1 is larger than the limit of %d bytes (maxFeedBytes)"
                        .formatted(size - 1));
    }

    @Test
    void theCharacterSetOfTheAnswerIsHonoured() {
        String body = rss(item("n-1", "Sun, 01 Mar 2026 08:00:00 GMT", "Prüfung der Maßnahmen"))
                .replace("encoding=\"UTF-8\"", "encoding=\"ISO-8859-1\"");
        server.stubFor(get(urlEqualTo("/latin1"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "text/xml; charset=ISO-8859-1")
                        .withBody(body.getBytes(StandardCharsets.ISO_8859_1))));

        assertThat(service.fetch(FetchRequest.of(url("/latin1")))
                        .entries()
                        .get(0)
                        .title())
                .isEqualTo("Prüfung der Maßnahmen");
    }

    @Test
    void anHtmlPageIsNoFeed() {
        server.stubFor(get(urlEqualTo("/page"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "text/html")
                        .withBody("<html><body><p>Maintenance</p></body></html>")));

        assertThatThrownBy(() -> service.fetch(FetchRequest.of(url("/page"))))
                .isInstanceOf(RssConnectorException.class)
                .hasMessage("The answer of 127.0.0.1 is not an RSS or Atom feed (IllegalArgumentException)");
    }

    @Test
    void malformedXmlFailsWithTheLineAndWithoutQuotingTheContent() {
        serve("/broken", "<?xml version=\"1.0\"?>\n<rss version=\"2.0\">\n<channel><title>secret-content</channel>");

        assertThatThrownBy(() -> service.fetch(FetchRequest.of(url("/broken"))))
                .isInstanceOf(RssConnectorException.class)
                .hasMessage("The feed from 127.0.0.1 is not well-formed XML (line 3) (JDOMParseException)")
                .satisfies(e -> assertThat(stackTrace(e)).doesNotContain("secret-content"));
    }

    @Test
    void anHttpErrorFailsWithTheStatus() {
        server.stubFor(get(urlEqualTo("/down")).willReturn(aResponse().withStatus(503)));

        assertThatThrownBy(() -> service.fetch(FetchRequest.of(url("/down"))))
                .isInstanceOf(RssConnectorException.class)
                .hasMessage("The server 127.0.0.1 answered the feed download with the HTTP status 503");
    }

    @Test
    void aServerThatStallsTheBodyFailsWithinTheRequestTimeout() {
        server.stubFor(get(urlEqualTo("/slow"))
                .willReturn(aResponse().withBody(rss(NEWEST, MIDDLE, OLDEST)).withChunkedDribbleDelay(20, 5000)));
        FeedService quick = new FeedService(new Settings(
                Settings.DEFAULT_MAX_FEED_BYTES,
                10,
                Duration.ofSeconds(1),
                Duration.ofMillis(500),
                List.of("127.0.0.1:" + server.port()),
                true,
                2000));

        long start = System.nanoTime();
        assertThatThrownBy(() -> quick.fetch(FetchRequest.of(url("/slow"))))
                .isInstanceOf(RssConnectorException.class)
                .hasMessage("The download of the feed from 127.0.0.1 took longer than PT0.5S (requestTimeout)");
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(3));
    }

    @Test
    void anEntryIdAtTheTokenLimitIsReturnedAndOneOverItFailsNamingTheEntry() {
        // string-variable-limit 40: the shorter of 2048 and 40 is the longest id that can come back as sinceId
        FeedService small = new FeedService(new Settings(
                Settings.DEFAULT_MAX_FEED_BYTES,
                100,
                Duration.ofSeconds(5),
                Duration.ofSeconds(5),
                List.of("127.0.0.1:" + server.port()),
                true,
                40));
        assertThat(small.settings().maxTokenLength()).isEqualTo(40);
        String atLimit = "i".repeat(40);
        String overLimit = "o".repeat(41);
        serve("/ok", rss(item(atLimit, "Mon, 02 Mar 2026 09:00:00 GMT", "At the limit")));
        serve("/long", rss(OLDEST, item(overLimit, "Mon, 02 Mar 2026 09:00:00 GMT", "Over the limit")));

        assertThat(small.fetch(FetchRequest.of(url("/ok"))).nextSinceId()).isEqualTo(atLimit);
        assertThatThrownBy(() -> small.fetch(FetchRequest.of(url("/long"))))
                .isInstanceOf(RssConnectorException.class)
                .hasMessage(
                        "Entry 2 of the feed from 127.0.0.1 has an id (guid, id or link) of 41 characters, more than the limit of 40 (the shorter of 2048 and string-variable-limit)")
                .satisfies(e -> assertThat(e.toString()).doesNotContain(overLimit));
        // an entry that is not returned (below the marker) does not matter
        serve(
                "/below",
                rss(
                        item("n-2", "Mon, 02 Mar 2026 10:00:00 GMT", "New"),
                        item(overLimit, "Mon, 02 Mar 2026 09:00:00 GMT", "Old")));
        assertThatThrownBy(() -> small.fetch(FetchRequest.of(url("/below")))).isInstanceOf(RssConnectorException.class);
        assertThat(small.fetch(new FetchRequest(
                                url("/below"), null, Instant.parse("2026-03-02T09:30:00Z"), null, null, null))
                        .nextSinceId())
                .isEqualTo("n-2");
    }

    @Test
    void theTokenLimitIs2048WhenTheStringVariableLimitIsLarger() {
        assertThat(new Settings(1, 1, Duration.ofSeconds(1), Duration.ofSeconds(1), List.of(), false, 4000)
                        .maxTokenLength())
                .isEqualTo(FetchRequest.MAX_TOKEN_LENGTH);
        assertThat(Settings.defaults().maxTokenLength()).isEqualTo(2000);
    }

    /** Every message of the failure and its causes, with their stack frames: what a log of it would show. */
    static String stackTrace(Throwable e) {
        StringBuilder text = new StringBuilder();
        for (Throwable t = e; t != null; t = t.getCause()) {
            text.append(t).append('\n');
            for (StackTraceElement frame : t.getStackTrace()) {
                text.append("\tat ").append(frame).append('\n');
            }
        }
        return text.toString();
    }
}
