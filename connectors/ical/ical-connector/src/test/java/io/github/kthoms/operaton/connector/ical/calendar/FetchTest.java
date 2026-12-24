/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.calendar;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static io.github.kthoms.operaton.connector.ical.calendar.Ics.calendar;
import static io.github.kthoms.operaton.connector.ical.calendar.Ics.event;
import static io.github.kthoms.operaton.connector.ical.calendar.Ics.lines;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Downloading calendars from a WireMock server: the allow-list, redirects, limits, deadlines and what messages reveal. */
class FetchTest {

    private static final String ICS =
            calendar(lines(event("remote", "DTSTART:20260302T090000Z", "DTEND:20260302T100000Z")));
    private static final String SECRET_PATH = "/calendar/secret-token-abc123.ics";
    private static final String SECRET_QUERY = "/calendar.ics?token=s3cr3t-t0ken";

    private static WireMockServer server;

    @BeforeAll
    static void start() {
        server = new WireMockServer(options().dynamicPort());
        server.start();
    }

    @AfterAll
    static void stop() {
        server.stop();
    }

    @BeforeEach
    void reset() {
        server.resetAll();
    }

    private static String url(String path) {
        return "http://127.0.0.1:" + server.port() + path;
    }

    private static Settings settings(long maxBytes, Duration requestTimeout, List<String> hosts, boolean http) {
        Settings d = Settings.defaults();
        return new Settings(
                maxBytes,
                d.maxEvents(),
                d.maxOccurrences(),
                d.maxWindowDays(),
                Duration.ofSeconds(5),
                requestTimeout,
                hosts,
                http,
                d.stringVariableLimit(),
                d.prodId());
    }

    private static IcalService service() {
        return new IcalService(settings(5 * 1024 * 1024, Duration.ofSeconds(10), List.of("127.0.0.1"), true));
    }

    @Test
    void downloadsACalendarAndSendsNoCredentials() {
        server.stubFor(
                get(urlEqualTo("/c.ics")).willReturn(aResponse().withStatus(200).withBody(ICS)));

        byte[] body = service().fetch(url("/c.ics"));

        assertThat(new String(body, StandardCharsets.UTF_8)).isEqualTo(ICS);
        server.verify(getRequestedFor(urlEqualTo("/c.ics"))
                .withHeader("Accept", com.github.tomakehurst.wiremock.client.WireMock.containing("text/calendar"))
                .withoutHeader("Authorization")
                .withoutHeader("Cookie"));
        assertThat(service().parse(body, ZoneOffset.UTC).events()).hasSize(1);
    }

    @Test
    void aByteOrderMarkBeforeTheCalendarIsAccepted() {
        server.stubFor(get(urlEqualTo("/bom.ics")).willReturn(aResponse().withBody("\uFEFF" + ICS)));

        assertThat(service().fetch(url("/bom.ics"))).isNotEmpty();
    }

    @Test
    void aStatusOtherThan200FailsWithTheStatusAndNoUrlPath() {
        server.stubFor(get(urlEqualTo(SECRET_PATH)).willReturn(aResponse().withStatus(404)));
        server.stubFor(get(urlEqualTo("/err")).willReturn(aResponse().withStatus(503)));

        assertThatThrownBy(() -> service().fetch(url(SECRET_PATH)))
                .isInstanceOf(IcalOperationException.class)
                .hasMessageContaining("HTTP status 404")
                .hasMessageContaining("127.0.0.1")
                .hasMessageNotContaining("secret-token")
                .hasMessageNotContaining("abc123");
        assertThatThrownBy(() -> service().fetch(url("/err"))).hasMessageContaining("HTTP status 503");
    }

    @Test
    void aBodyThatIsNoCalendarIsRefusedWithoutQuotingIt() {
        server.stubFor(
                get(urlEqualTo("/html")).willReturn(aResponse().withBody("<html>login password hunter2</html>")));

        assertThatThrownBy(() -> service().fetch(url("/html")))
                .hasMessageContaining("is not an iCalendar document")
                .hasMessageNotContaining("hunter2");
    }

    @Test
    void theBodyLimitHoldsAtTheBoundary() {
        server.stubFor(get(urlEqualTo("/c.ics")).willReturn(aResponse().withBody(ICS)));
        int size = ICS.getBytes(StandardCharsets.UTF_8).length;
        IcalService exact = new IcalService(settings(size, Duration.ofSeconds(10), List.of("127.0.0.1"), true));
        IcalService oneShort = new IcalService(settings(size - 1, Duration.ofSeconds(10), List.of("127.0.0.1"), true));

        assertThat(exact.fetch(url("/c.ics"))).hasSize(size);
        assertThatThrownBy(() -> oneShort.fetch(url("/c.ics")))
                .isInstanceOf(IcalOperationException.class)
                .hasMessageContaining("larger than the limit of " + (size - 1) + " bytes");
    }

    @Test
    void aHugeBodyIsCutOffInsteadOfBeingReadToTheEnd() {
        byte[] big = new byte[8 * 1024 * 1024];
        java.util.Arrays.fill(big, (byte) 'x');
        server.stubFor(get(urlEqualTo("/big")).willReturn(aResponse().withBody(big)));
        IcalService small = new IcalService(settings(1024, Duration.ofSeconds(10), List.of("127.0.0.1"), true));

        assertThatThrownBy(() -> small.fetch(url("/big"))).hasMessageContaining("larger than the limit of 1024 bytes");
    }

    @Test
    void aRedirectOnTheSameHostIsFollowedAndOneToAnotherHostIsRefused() {
        server.stubFor(
                get(urlEqualTo("/old")).willReturn(aResponse().withStatus(302).withHeader("Location", "/new.ics")));
        server.stubFor(get(urlEqualTo("/new.ics")).willReturn(aResponse().withBody(ICS)));
        server.stubFor(get(urlEqualTo("/away"))
                .willReturn(
                        aResponse().withStatus(302).withHeader("Location", "http://evil.example.org/x.ics?secret=1")));

        assertThat(service().fetch(url("/old"))).isNotEmpty();
        assertThatThrownBy(() -> service().fetch(url("/away")))
                .hasMessageContaining("redirected the calendar download to another host, which is refused")
                .hasMessageNotContaining("evil.example.org")
                .hasMessageNotContaining("secret=1");
    }

    @Test
    void aRedirectToAnHostOnTheListButNotTheSameIsStillRefused() {
        server.stubFor(get(urlEqualTo("/away"))
                .willReturn(aResponse()
                        .withStatus(302)
                        .withHeader("Location", "http://localhost:" + server.port() + "/x")));
        IcalService both =
                new IcalService(settings(1 << 20, Duration.ofSeconds(10), List.of("localhost", "127.0.0.1"), true));

        assertThatThrownBy(() -> both.fetch(url("/away"))).hasMessageContaining("to another host, which is refused");
    }

    @Test
    void redirectLoopsAreCutAfterThreeRedirects() {
        server.stubFor(
                get(urlEqualTo("/loop")).willReturn(aResponse().withStatus(301).withHeader("Location", "/loop")));

        assertThatThrownBy(() -> service().fetch(url("/loop"))).hasMessageContaining("redirects more than 3 times");
        assertThat(server.getAllServeEvents()).hasSize(4);
    }

    @Test
    void aRedirectWithoutLocationFails() {
        server.stubFor(get(urlEqualTo("/nowhere")).willReturn(aResponse().withStatus(302)));

        assertThatThrownBy(() -> service().fetch(url("/nowhere"))).hasMessageContaining("without a Location");
    }

    @Test
    void aSlowServerIsCutOffAtTheRequestTimeout() {
        server.stubFor(
                get(urlEqualTo("/slow")).willReturn(aResponse().withBody(ICS).withFixedDelay(5000)));
        IcalService quick = new IcalService(settings(1 << 20, Duration.ofSeconds(1), List.of("127.0.0.1"), true));

        long started = System.nanoTime();
        assertThatThrownBy(() -> quick.fetch(url("/slow")))
                .isInstanceOf(IcalOperationException.class)
                .hasMessageContaining("took longer than PT1S (requestTimeout)");
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(4));
    }

    @Test
    void aBodyThatTricklesInIsCutOffAtTheRequestTimeoutToo() {
        server.stubFor(get(urlEqualTo("/dribble"))
                .willReturn(aResponse().withBody(ICS).withChunkedDribbleDelay(ICS.length() / 4, 6000)));
        IcalService quick = new IcalService(settings(1 << 20, Duration.ofSeconds(1), List.of("127.0.0.1"), true));

        long started = System.nanoTime();
        assertThatThrownBy(() -> quick.fetch(url("/dribble"))).hasMessageContaining("requestTimeout");
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(4));
    }

    @Test
    void downloadsAreOffUntilHostsAreConfigured() {
        IcalService off = IcalService.withDefaults();

        assertThatThrownBy(() -> off.fetch(url("/c.ics"))).hasMessageContaining("Downloads are switched off");
        assertThat(server.getAllServeEvents()).isEmpty();
    }

    @Test
    void aHostThatIsNotOnTheListIsNeverCalled() {
        IcalService other =
                new IcalService(settings(1 << 20, Duration.ofSeconds(5), List.of("calendar.example.com"), true));

        assertThatThrownBy(() -> other.fetch(url(SECRET_QUERY)))
                .hasMessageContaining("The host '127.0.0.1' is not in allowedHosts")
                .hasMessageNotContaining("s3cr3t")
                .hasMessageNotContaining("token");
        assertThat(server.getAllServeEvents()).isEmpty();
    }

    @Test
    void httpIsRefusedUnlessAllowedAndUserInfoAlways() {
        IcalService strict = new IcalService(settings(1 << 20, Duration.ofSeconds(5), List.of("127.0.0.1"), false));

        assertThatThrownBy(() -> strict.fetch(url("/c.ics"))).hasMessageContaining("must use https (or webcal)");
        assertThatThrownBy(() -> service().fetch("http://bob:hunter2@127.0.0.1:" + server.port() + "/c.ics"))
                .hasMessageContaining("must not carry user info")
                .hasMessageNotContaining("hunter2");
        assertThatThrownBy(() -> service().fetch("file:///etc/passwd")).hasMessageContaining("must use https");
        assertThatThrownBy(() -> service().fetch("ftp://127.0.0.1/c.ics")).hasMessageContaining("must use https");
        assertThatThrownBy(() -> service().fetch("not a url")).hasMessageContaining("The URL is not valid");
        assertThat(server.getAllServeEvents()).isEmpty();
    }

    @Test
    void hostPatternsMatchExactNamesAndSuffixesButNotLookalikes() {
        HostPolicy policy = new HostPolicy(List.of("calendar.example.com", "*.cal.example.org"), false);

        assertThat(policy.isAllowed("calendar.example.com")).isTrue();
        assertThat(policy.isAllowed("CALENDAR.example.com")).isTrue();
        assertThat(policy.isAllowed("a.cal.example.org")).isTrue();
        assertThat(policy.isAllowed("a.b.cal.example.org")).isTrue();
        assertThat(policy.isAllowed("cal.example.org")).isFalse();
        assertThat(policy.isAllowed("evilcal.example.org")).isFalse();
        assertThat(policy.isAllowed("calendar.example.com.evil.net")).isFalse();
        assertThat(policy.isAllowed("xcalendar.example.com")).isFalse();
    }

    @Test
    void aWebcalUrlIsReadAsHttps() {
        HostPolicy policy = new HostPolicy(List.of("calendar.example.com"), false);

        assertThat(policy.require("webcal://calendar.example.com/team.ics?x=1"))
                .hasToString("https://calendar.example.com/team.ics?x=1");
    }

    @Test
    void aTimeZoneDefinitionWithATzUrlCausesNoRequest() {
        String withTzUrl = calendar(lines(
                "BEGIN:VTIMEZONE",
                "TZID:Mars/Olympus",
                "TZURL:" + url("/tz/mars.ics"),
                "BEGIN:STANDARD",
                "DTSTART:19700101T000000",
                "TZOFFSETFROM:+0300",
                "TZOFFSETTO:+0300",
                "END:STANDARD",
                "END:VTIMEZONE",
                event("tz", "DTSTART;TZID=Mars/Olympus:20260302T090000", "DTEND;TZID=Mars/Olympus:20260302T100000")));

        List<java.util.Map<String, Object>> events = service()
                .parse(withTzUrl.getBytes(StandardCharsets.UTF_8), ZoneOffset.UTC)
                .events();

        assertThat(events).hasSize(1);
        assertThat(events.get(0)).containsEntry("start", "2026-03-02T06:00:00Z");
        assertThat(server.getAllServeEvents()).isEmpty();
    }
}
