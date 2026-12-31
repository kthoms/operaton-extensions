/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.rss.feed;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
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
import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * XXE-safe parsing, the nesting limit and the SSRF guard (allow-list, redirects checked again, internal addresses)
 * against a real local HTTP server (WireMock); a second server on a port that is not allowed plays the internal host.
 */
class FeedSecurityTest {

    static WireMockServer server;
    static WireMockServer internal;
    static FeedService service;

    @BeforeAll
    static void start() {
        server = new WireMockServer(WireMockConfiguration.options().dynamicPort());
        server.start();
        internal = new WireMockServer(WireMockConfiguration.options().dynamicPort());
        internal.start();
        service = new FeedService(settings(List.of("127.0.0.1:" + server.port()), true));
    }

    static Settings settings(List<String> hosts, boolean http) {
        return new Settings(
                Settings.DEFAULT_MAX_FEED_BYTES, 100, Duration.ofSeconds(5), Duration.ofSeconds(5), hosts, http, 2000);
    }

    @AfterAll
    static void stop() {
        server.stop();
        internal.stop();
    }

    @BeforeEach
    void reset() {
        server.resetAll();
        internal.resetAll();
    }

    static String url(String path) {
        return "http://127.0.0.1:" + server.port() + path;
    }

    static String internalUrl(String path) {
        return "http://127.0.0.1:" + internal.port() + path;
    }

    static void serve(String path, String body) {
        server.stubFor(get(urlEqualTo(path)).willReturn(aResponse().withBody(body)));
    }

    @Test
    void aFeedWithAnExternalEntityIsRefusedWithoutReadingTheFileOrCallingTheUrl(@TempDir Path dir) throws IOException {
        Path secret = Files.writeString(dir.resolve("secret.txt"), "top-secret-value");
        internal.stubFor(get(urlEqualTo("/entity")).willReturn(aResponse().withBody("internal-value")));
        String xxe = """
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE rss [
                  <!ENTITY file SYSTEM "%s">
                  <!ENTITY remote SYSTEM "%s">
                ]>
                <rss version="2.0"><channel><title>x</title>
                  <item><guid>a</guid><title>&file;</title><description>&remote;</description></item>
                </channel></rss>
                """.formatted(secret.toUri(), internalUrl("/entity"));
        serve("/xxe", xxe);

        assertThatThrownBy(() -> service.fetch(FetchRequest.of(url("/xxe"))))
                .isInstanceOf(RssConnectorException.class)
                .hasMessage(
                        "The feed from 127.0.0.1 declares a DOCTYPE, which is refused: no DTDs and no entities are read (XXE protection)")
                .satisfies(e -> assertThat(FeedServiceTest.stackTrace(e))
                        .doesNotContain("top-secret-value")
                        .doesNotContain("internal-value"));
        internal.verify(0, getRequestedFor(urlEqualTo("/entity")));
    }

    @Test
    void anExternalDtdIsRefusedWithoutBeingLoaded() {
        internal.stubFor(get(urlEqualTo("/evil.dtd")).willReturn(aResponse().withBody("<!ENTITY x 'y'>")));
        serve(
                "/dtd",
                "<?xml version=\"1.0\"?>\n<!DOCTYPE rss SYSTEM \"" + internalUrl("/evil.dtd")
                        + "\">\n<rss version=\"2.0\"><channel><title>x</title></channel></rss>");

        assertThatThrownBy(() -> service.fetch(FetchRequest.of(url("/dtd"))))
                .isInstanceOf(RssConnectorException.class)
                .hasMessageContaining("declares a DOCTYPE");
        internal.verify(0, getRequestedFor(urlEqualTo("/evil.dtd")));
    }

    @Test
    void anEntityExpansionBombIsRefused() {
        serve("/bomb", """
                <?xml version="1.0"?>
                <!DOCTYPE rss [
                  <!ENTITY a "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa">
                  <!ENTITY b "&a;&a;&a;&a;&a;&a;&a;&a;&a;&a;&a;&a;&a;&a;&a;&a;">
                  <!ENTITY c "&b;&b;&b;&b;&b;&b;&b;&b;&b;&b;&b;&b;&b;&b;&b;&b;">
                ]>
                <rss version="2.0"><channel><title>&c;</title></channel></rss>
                """);

        assertThatThrownBy(() -> service.fetch(FetchRequest.of(url("/bomb"))))
                .isInstanceOf(RssConnectorException.class)
                .hasMessageContaining("declares a DOCTYPE");
    }

    @Test
    void htmlEntitiesOfRealWorldFeedsAreRead() {
        // ROME's XML healer turns the HTML entities many feeds use into characters, without a DTD
        serve("/html", rss(item("n-1", "Mon, 02 Mar 2026 09:00:00 GMT", "Caf&eacute;&nbsp;rules")));

        assertThat(service.fetch(FetchRequest.of(url("/html"))).entries().get(0).title())
                .isEqualTo("Café\u00a0rules");
    }

    @Test
    void elementsNestedDeeperThanTheLimitAreRefusedAndTheLimitItselfIsRead() {
        // rss, channel, item, description: 4 levels; the rest is nesting inside the description
        String atLimit = nested(FeedParser.MAX_DEPTH - 4);
        String overLimit = nested(FeedParser.MAX_DEPTH - 3);
        serve("/ok", rss("<item><guid>a</guid><description>" + atLimit + "</description></item>"));
        serve("/deep", rss("<item><guid>a</guid><description>" + overLimit + "</description></item>"));
        serve("/very-deep", rss("<item><guid>a</guid><description>" + nested(100_000) + "</description></item>"));

        assertThat(service.fetch(FetchRequest.of(url("/ok"))).entries()).hasSize(1);
        assertThatThrownBy(() -> service.fetch(FetchRequest.of(url("/deep"))))
                .isInstanceOf(RssConnectorException.class)
                .hasMessage("The feed from 127.0.0.1 nests elements deeper than 64 levels, which is refused");
        assertThatThrownBy(() -> service.fetch(FetchRequest.of(url("/very-deep"))))
                .isInstanceOf(RssConnectorException.class)
                .hasMessageContaining("nests elements deeper than 64 levels");
    }

    private static String nested(int depth) {
        return "<x>".repeat(depth) + "</x>".repeat(depth);
    }

    @Test
    void aHostThatIsNotAllowedIsNeverCalled() {
        internal.stubFor(get(urlEqualTo("/feed")).willReturn(aResponse().withBody(rss())));

        assertThatThrownBy(() -> service.fetch(FetchRequest.of("http://localhost:" + internal.port() + "/feed?k=v")))
                .isInstanceOf(RssConnectorException.class)
                .hasMessage("The host 'localhost' is not in allowedHosts")
                .satisfies(e -> assertThat(e.toString()).doesNotContain("k=v"));
        assertThatThrownBy(() -> service.fetch(FetchRequest.of(internalUrl("/feed"))))
                .isInstanceOf(RssConnectorException.class)
                .hasMessage(
                        "The port %d of the host '127.0.0.1' is not in allowedHosts (without a port only 80 is allowed; list 'host:port' for another)"
                                .formatted(internal.port()));
        internal.verify(0, getRequestedFor(urlEqualTo("/feed")));
    }

    @Test
    void downloadsAreOffWithoutAllowedHostsAndHttpNeedsTheOptIn() {
        assertThatThrownBy(() -> new FeedService(settings(List.of(), true)).fetch(FetchRequest.of(url("/feed"))))
                .isInstanceOf(RssConnectorException.class)
                .hasMessage(
                        "Downloads are switched off: configure allowedHosts (allowed-hosts) with the hosts the connector may call");
        assertThatThrownBy(() -> new FeedService(settings(List.of("127.0.0.1:" + server.port()), false))
                        .fetch(FetchRequest.of(url("/feed"))))
                .isInstanceOf(RssConnectorException.class)
                .hasMessage("The URL must use https");
        assertThatThrownBy(() -> service.fetch(FetchRequest.of("ftp://127.0.0.1/feed")))
                .isInstanceOf(RssConnectorException.class)
                .hasMessage("The URL must use https or http");
        assertThatThrownBy(() -> service.fetch(FetchRequest.of("http://user:pw@127.0.0.1:" + server.port() + "/feed")))
                .isInstanceOf(RssConnectorException.class)
                .hasMessage("The URL must not carry user info (user:password@)");
        assertThat(server.getAllServeEvents()).isEmpty();
    }

    @Test
    void aRedirectWithinTheAllowedHostsIsFollowedWithTheValidators() {
        server.stubFor(
                get(urlEqualTo("/old")).willReturn(aResponse().withStatus(301).withHeader("Location", "/new")));
        serve("/new", rss(item("n-1", "Mon, 02 Mar 2026 09:00:00 GMT", "Moved")));

        FetchResult result = service.fetch(new FetchRequest(url("/old"), null, null, "\"v1\"", null, null));

        assertThat(result.entries()).extracting(FeedEntry::title).containsExactly("Moved");
        server.verify(getRequestedFor(urlEqualTo("/new")).withHeader("If-None-Match", equalTo("\"v1\"")));
    }

    @Test
    void validatorsAreNotSentToARedirectTargetOfAnotherOriginAndItsNotModifiedAnswerIsRefused() {
        FeedService both =
                new FeedService(settings(List.of("127.0.0.1:" + server.port(), "127.0.0.1:" + internal.port()), true));
        server.stubFor(get(urlEqualTo("/jump"))
                .willReturn(aResponse().withStatus(302).withHeader("Location", internalUrl("/other"))));
        internal.stubFor(get(urlEqualTo("/other"))
                .willReturn(aResponse().withBody(rss(item("n-1", "Mon, 02 Mar 2026 09:00:00 GMT", "Other")))));

        FetchResult result =
                both.fetch(new FetchRequest(url("/jump"), null, null, "\"v1\"", "Mon, 02 Mar 2026 09:00:00 GMT", null));

        assertThat(result.entries()).extracting(FeedEntry::title).containsExactly("Other");
        server.verify(getRequestedFor(urlEqualTo("/jump")).withHeader("If-None-Match", equalTo("\"v1\"")));
        internal.verify(getRequestedFor(urlEqualTo("/other"))
                .withoutHeader("If-None-Match")
                .withoutHeader("If-Modified-Since"));

        // the other origin never received a validator, so its 304 is not an answer to one
        internal.stubFor(get(urlEqualTo("/other")).willReturn(aResponse().withStatus(304)));
        assertThatThrownBy(() -> both.fetch(new FetchRequest(url("/jump"), null, null, "\"v1\"", null, null)))
                .isInstanceOf(RssConnectorException.class)
                .hasMessage("The server 127.0.0.1 answered 304 Not Modified to a request without etag or lastModified");
    }

    @Test
    void theOriginOfAnAddressWithoutAPortIsThePortOfItsScheme() {
        assertThat(FeedFetcher.sameOrigin(URI.create("https://h/a"), URI.create("https://H:443/b")))
                .isTrue();
        assertThat(FeedFetcher.sameOrigin(URI.create("http://h/a"), URI.create("http://h:80/b")))
                .isTrue();
        assertThat(FeedFetcher.sameOrigin(URI.create("https://h/a"), URI.create("https://h:8443/b")))
                .isFalse();
        assertThat(FeedFetcher.sameOrigin(URI.create("https://h/a"), URI.create("http://h/b")))
                .isFalse();
        assertThat(FeedFetcher.sameOrigin(URI.create("https://h/a"), URI.create("https://g/b")))
                .isFalse();
    }

    @Test
    void localhostCanBeNamedInAllowedHostsAndIsThenCalledDespiteResolvingToLoopback() {
        serve("/lh", rss(item("n-1", "Mon, 02 Mar 2026 09:00:00 GMT", "Local")));

        FetchResult result = new FeedService(settings(List.of("localhost:" + server.port()), true))
                .fetch(FetchRequest.of("http://localhost:" + server.port() + "/lh"));

        assertThat(result.entries()).extracting(FeedEntry::title).containsExactly("Local");
    }

    @Test
    void aRedirectToAHostThatIsNotAllowedIsRefusedBeforeItIsCalled() {
        internal.stubFor(get(urlEqualTo("/admin")).willReturn(aResponse().withBody(rss())));
        server.stubFor(get(urlEqualTo("/jump"))
                .willReturn(aResponse().withStatus(302).withHeader("Location", internalUrl("/admin"))));

        assertThatThrownBy(() -> service.fetch(FetchRequest.of(url("/jump"))))
                .isInstanceOf(RssConnectorException.class)
                .hasMessageStartingWith(
                        "The server 127.0.0.1 redirected the feed download to a target that is refused: The port %d"
                                .formatted(internal.port()));
        internal.verify(0, getRequestedFor(urlEqualTo("/admin")));
    }

    @Test
    void moreThanThreeRedirectsFail() {
        for (int i = 0; i < 4; i++) {
            server.stubFor(get(urlEqualTo("/r" + i))
                    .willReturn(aResponse().withStatus(307).withHeader("Location", "/r" + (i + 1))));
        }
        serve("/r4", rss());

        assertThatThrownBy(() -> service.fetch(FetchRequest.of(url("/r0"))))
                .isInstanceOf(RssConnectorException.class)
                .hasMessage("The feed from 127.0.0.1 redirects more than 3 times");
        server.verify(0, getRequestedFor(urlEqualTo("/r4")));
    }

    @Test
    void aRedirectFromHttpsToHttpOrWithoutLocationIsRefused() {
        FeedFetcher fetcher = new FeedFetcher(settings(List.of("feeds.example.org"), true));
        URI current = URI.create("https://feeds.example.org/feed");

        assertThatThrownBy(() -> fetcher.redirect(current, "http://feeds.example.org/feed", "feeds.example.org"))
                .isInstanceOf(RssConnectorException.class)
                .hasMessage(
                        "The server feeds.example.org redirected the feed download from https to another scheme, which is refused");
        assertThatThrownBy(() -> fetcher.redirect(current, null, "feeds.example.org"))
                .isInstanceOf(RssConnectorException.class)
                .hasMessage("The server feeds.example.org redirected the feed download without a Location");
        assertThat(fetcher.redirect(current, "/other?x=1", "feeds.example.org"))
                .isEqualTo(URI.create("https://feeds.example.org/other?x=1"));
    }

    @Test
    void anAllowedNameThatResolvesToAnInternalAddressIsRefusedAtConnectTimeWithOneLookup() {
        // DNS rebinding: the allowed name points at the engine's own network; the only lookup is the one the
        // connection uses, so the check and the connection see the same answer
        AtomicInteger lookups = new AtomicInteger();
        HostPolicy policy = new HostPolicy(List.of("feeds.example.org:" + server.port()), true, host -> {
            lookups.incrementAndGet();
            return new InetAddress[] {InetAddress.getByAddress(host, new byte[] {127, 0, 0, 1})};
        });
        serve("/feed", rss());
        FeedService rebinding = new FeedService(
                settings(List.of("feeds.example.org:" + server.port()), true),
                new FeedFetcher(settings(List.of("feeds.example.org:" + server.port()), true), policy));

        assertThatThrownBy(
                        () -> rebinding.fetch(FetchRequest.of("http://feeds.example.org:" + server.port() + "/feed")))
                .isInstanceOf(RssConnectorException.class)
                .hasMessage(
                        "The host 'feeds.example.org' resolves to an internal address (loopback, link-local, private, reserved or metadata range): list it by its IPv4 address or as 'localhost' in allowedHosts if the connector is meant to call it");
        assertThat(lookups).hasValue(1);
        assertThat(server.getAllServeEvents()).isEmpty();
        rebinding.close();
    }

    @Test
    void theAddressesOfTheCheckAreTheOnesReturnedAndAHostNamedByAddressIsExempt() throws Exception {
        InetAddress metadata = InetAddress.getByAddress(
                "feeds.example.org", new byte[] {(byte) 169, (byte) 254, (byte) 169, (byte) 254});
        InetAddress publicAddress =
                InetAddress.getByAddress("feeds.example.org", new byte[] {93, (byte) 184, (byte) 215, 14});
        HostPolicy mixed = new HostPolicy(
                List.of("feeds.example.org", "127.0.0.1:8080"),
                false,
                host -> host.equals("127.0.0.1")
                        ? new InetAddress[] {InetAddress.getByAddress(new byte[] {127, 0, 0, 1})}
                        : new InetAddress[] {publicAddress, metadata});
        // one internal address among public ones refuses the host
        assertThatThrownBy(() -> mixed.resolveChecked("feeds.example.org"))
                .isInstanceOf(RssConnectorException.class)
                .hasMessageStartingWith("The host 'feeds.example.org' resolves to an internal address");
        assertThat(mixed.resolveChecked("127.0.0.1"))
                .extracting(InetAddress::getHostAddress)
                .containsExactly("127.0.0.1");

        HostPolicy clean =
                new HostPolicy(List.of("feeds.example.org"), false, host -> new InetAddress[] {publicAddress});
        assertThat(clean.resolveChecked("feeds.example.org")).containsExactly(publicAddress);
        assertThatThrownBy(() -> clean.resolveChecked("other.example.org"))
                .isInstanceOf(RssConnectorException.class)
                .hasMessage("The host 'other.example.org' is not in allowedHosts");

        HostPolicy unknown = new HostPolicy(List.of("feeds.example.org"), false, host -> {
            throw new UnknownHostException(host);
        });
        assertThatThrownBy(() -> unknown.resolveChecked("feeds.example.org"))
                .isInstanceOf(RssConnectorException.class)
                .hasMessage("The host 'feeds.example.org' cannot be resolved");
        HostPolicy empty = new HostPolicy(List.of("feeds.example.org"), false, host -> new InetAddress[0]);
        assertThatThrownBy(() -> empty.resolveChecked("feeds.example.org"))
                .isInstanceOf(RssConnectorException.class)
                .hasMessage("The host 'feeds.example.org' cannot be resolved");
    }

    @Test
    void aServerCertificateThatIsNotTrustedIsRefused() {
        WireMockServer tls =
                new WireMockServer(WireMockConfiguration.options().dynamicPort().dynamicHttpsPort());
        tls.start();
        try {
            tls.stubFor(get(urlEqualTo("/feed")).willReturn(aResponse().withBody(rss())));
            // WireMock's self-signed certificate is in no trust store: the JVM's default trust and host name
            // verification stay on
            FeedService strict = new FeedService(settings(List.of("127.0.0.1:" + tls.httpsPort()), false));

            assertThatThrownBy(() -> strict.fetch(FetchRequest.of("https://127.0.0.1:" + tls.httpsPort() + "/feed")))
                    .isInstanceOf(RssConnectorException.class)
                    .hasMessageStartingWith("The download of the feed from 127.0.0.1 failed (SSL");
            assertThat(tls.getAllServeEvents()).isEmpty();
            strict.close();
        } finally {
            tls.stop();
        }
    }

    @Test
    void allowedHostPatternsAreValidated() {
        assertThatThrownBy(() -> settings(List.of("*.com"), false))
                .isInstanceOf(RssConnectorException.class)
                .hasMessageContaining("is too broad");
        assertThatThrownBy(() -> settings(List.of("https://feeds.example.org"), false))
                .isInstanceOf(RssConnectorException.class)
                .hasMessageContaining("is neither a host name nor '*.suffix'");
        assertThatThrownBy(() -> settings(List.of("feeds.example.org:70000"), false))
                .isInstanceOf(RssConnectorException.class)
                .hasMessageContaining("has a port outside 1 to 65535");
        HostPolicy policy =
                new HostPolicy(settings(List.of("*.example.org"), false).allowedHosts(), false);
        assertThat(policy.isAllowed("feeds.example.org", 443, "https")).isTrue();
        assertThat(policy.isAllowed("example.org", 443, "https")).isFalse();
        assertThat(policy.isAllowed("feeds.example.org", 8443, "https")).isFalse();
    }
}
