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

    /** The allow-list entry of the WireMock server: host and its dynamic port. */
    private static String allowed() {
        return "127.0.0.1:" + server.port();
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
        return new IcalService(settings(5 * 1024 * 1024, Duration.ofSeconds(10), List.of(allowed()), true));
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
        IcalService exact = new IcalService(settings(size, Duration.ofSeconds(10), List.of(allowed()), true));
        IcalService oneShort = new IcalService(settings(size - 1, Duration.ofSeconds(10), List.of(allowed()), true));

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
        IcalService small = new IcalService(settings(1024, Duration.ofSeconds(10), List.of(allowed()), true));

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
                .hasMessageContaining("redirected the calendar download to another host or port, which is refused")
                .hasMessageNotContaining("evil.example.org")
                .hasMessageNotContaining("secret=1");
    }

    @Test
    void aRedirectToAnInvalidLocationChainsTheCauseButNotTheLocation() {
        server.stubFor(
                get(urlEqualTo("/bad")).willReturn(aResponse().withStatus(302).withHeader("Location", "http://[bad")));

        assertThatThrownBy(() -> service().fetch(url("/bad")))
                .isInstanceOf(IcalOperationException.class)
                .hasMessageContaining("redirected the calendar download to an invalid location")
                .hasMessageNotContaining("[bad")
                .satisfies(e -> assertThat(e.getCause()).isNotNull())
                .satisfies(e -> assertThat(org.apache.commons.lang3.exception.ExceptionUtils.getStackTrace(e))
                        .doesNotContain("[bad"));
    }

    @Test
    void aRedirectToAnHostOnTheListButNotTheSameIsStillRefused() {
        server.stubFor(get(urlEqualTo("/away"))
                .willReturn(aResponse()
                        .withStatus(302)
                        .withHeader("Location", "http://localhost:" + server.port() + "/x")));
        IcalService both = new IcalService(
                settings(1 << 20, Duration.ofSeconds(10), List.of("localhost:" + server.port(), allowed()), true));

        assertThatThrownBy(() -> both.fetch(url("/away")))
                .hasMessageContaining("to another host or port, which is refused");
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
        IcalService quick = new IcalService(settings(1 << 20, Duration.ofSeconds(1), List.of(allowed()), true));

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
        IcalService quick = new IcalService(settings(1 << 20, Duration.ofSeconds(1), List.of(allowed()), true));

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
        IcalService strict = new IcalService(settings(1 << 20, Duration.ofSeconds(5), List.of(allowed()), false));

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

    private static java.net.InetAddress[] addresses(String... literals) throws java.net.UnknownHostException {
        java.net.InetAddress[] result = new java.net.InetAddress[literals.length];
        for (int i = 0; i < literals.length; i++) {
            result[i] = java.net.InetAddress.getByName(literals[i]);
        }
        return result;
    }

    @Test
    void aNameThatResolvesToAnInternalAddressIsRefusedUnlessTheListNamesTheAddress() throws Exception {
        for (String internal : List.of(
                "127.0.0.1",
                "10.1.2.3",
                "172.16.0.9",
                "192.168.1.1",
                "169.254.169.254",
                "0.0.0.0",
                "100.100.100.200",
                "::1",
                "fe80::1",
                "fd00::1")) {
            HostPolicy policy = new HostPolicy(List.of("*.cal.example.org"), false, host -> addresses(internal));
            java.net.URI uri = policy.require("https://a.cal.example.org/t.ics?key=urlsecret");

            assertThatThrownBy(() -> policy.requireRoutable(uri))
                    .isInstanceOf(IcalOperationException.class)
                    .hasMessageContaining("resolves to an internal address")
                    .hasMessageNotContaining("urlsecret")
                    .hasMessageNotContaining(internal);
        }
        // one internal address among public ones is enough
        HostPolicy mixed = new HostPolicy(
                List.of("calendar.example.com"), false, host -> addresses("93.184.216.34", "169.254.169.254"));
        assertThatThrownBy(() -> mixed.requireRoutable(mixed.require("https://calendar.example.com/t.ics")))
                .hasMessageContaining("internal address");
        // public addresses pass
        HostPolicy fine = new HostPolicy(
                List.of("calendar.example.com"), false, host -> addresses("93.184.216.34", "2606:2800:220:1::1"));
        fine.requireRoutable(fine.require("https://calendar.example.com/t.ics"));
        // an IP literal or localhost that the list names is the configured intent
        HostPolicy explicit =
                new HostPolicy(List.of("127.0.0.1:8080", "localhost:9090"), true, host -> addresses("127.0.0.1"));
        explicit.requireRoutable(explicit.require("http://127.0.0.1:8080/t.ics"));
        explicit.requireRoutable(explicit.require("http://localhost:9090/t.ics"));
        // a wildcard never exempts
        HostPolicy wildcard = new HostPolicy(List.of("*.example.com"), true, host -> addresses("127.0.0.1"));
        assertThatThrownBy(() -> wildcard.requireRoutable(wildcard.require("http://localhost.example.com/t.ics")))
                .hasMessageContaining("internal address");
        // an unresolvable name fails the call with the host only
        HostPolicy unknown = new HostPolicy(List.of("calendar.example.com"), false, host -> {
            throw new java.net.UnknownHostException(host + " secret detail");
        });
        assertThatThrownBy(() -> unknown.requireRoutable(unknown.require("https://calendar.example.com/t.ics")))
                .hasMessageContaining("cannot be resolved")
                .satisfies(e -> assertThat(e.getCause()).isNotNull())
                .satisfies(e -> assertThat(org.apache.commons.lang3.exception.ExceptionUtils.getStackTrace(e))
                        .doesNotContain("secret detail"));
    }

    private static final String Z16 = "0".repeat(16);
    private static final String Z20 = "0".repeat(20);

    private static java.net.InetAddress v6(String hex) throws java.net.UnknownHostException {
        // raw bytes, because getByName turns a mapped address into an IPv4 one and hides the case
        byte[] bytes = new byte[16];
        for (int i = 0; i < 16; i++) {
            bytes[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        }
        return java.net.Inet6Address.getByAddress(null, bytes, -1);
    }

    @Test
    void ipv6FormsThatEmbedAnInternalIpv4AddressAreRefusedAndPublicOnesPass() throws Exception {
        String[] internal = {
            "00000000000000000000ffff7f000001", // ::ffff:127.0.0.1
            "00000000000000000000ffffa9fea9fe", // ::ffff:169.254.169.254
            "00000000000000000000ffff0a000001", // ::ffff:10.0.0.1
            "0000000000000000000000007f000001", // ::127.0.0.1 (IPv4-compatible)
            "0000000000000000000000000a000001", // ::10.0.0.1
            "0064ff9b" + Z16 + "a9fea9fe", // 64:ff9b::169.254.169.254
            "0064ff9b" + Z16 + "c0a80001", // 64:ff9b::192.168.0.1
            "2002c0a80001" + Z20, // 2002:c0a8:1:: (6to4 of 192.168.0.1)
            "2002a9fea9fe" + Z20, // 6to4 of 169.254.169.254
            "00000000000000000000000000000001", // ::1
            "00000000000000000000000000000000", // ::
            "fe800000000000000000000000000001", // fe80::1
            "febf0000000000000000000000000001", // febf::1 (fe80::/10 upper end)
            "ff020000000000000000000000000001", // ff02::1
            "fc000000000000000000000000000001", // fc00::1
            "fd000000000000000000000000000001", // fd00::1
        };
        for (String hex : internal) {
            HostPolicy policy =
                    new HostPolicy(List.of("*.cal.example.org"), false, host -> new java.net.InetAddress[] {v6(hex)});
            java.net.URI uri = policy.require("https://a.cal.example.org/t.ics");

            assertThatThrownBy(() -> policy.requireRoutable(uri))
                    .as(hex)
                    .isInstanceOf(IcalOperationException.class)
                    .hasMessageContaining("internal address");
        }
        String[] publicOnes = {
            "00000000000000000000ffff5db8d822", // ::ffff:93.184.216.34
            "0064ff9b" + Z16 + "5db8d822", // 64:ff9b::93.184.216.34
            "20025db8d822" + Z20, // 6to4 of 93.184.216.34
            "26062800022000010000000000000001", // 2606:2800:220:1::1
        };
        for (String hex : publicOnes) {
            HostPolicy policy = new HostPolicy(
                    List.of("calendar.example.com"), false, host -> new java.net.InetAddress[] {v6(hex)});
            policy.requireRoutable(policy.require("https://calendar.example.com/t.ics"));
        }
    }

    @Test
    void c1ControlCharactersAreRemovedFromTextTakenFromProcessData() {
        assertThat(HostPolicy.clean("a\u0085b\u009fc")).isEqualTo("a?b?c");
        assertThat(io.github.kthoms.operaton.connector.ical.internal.Values.printable("a\u0085b\u007fc"))
                .isEqualTo("a?b?c");
        assertThat(CalendarReader.label("u\u0085id")).isEqualTo("u?id");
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

    @Test
    void anHttpsToHttpRedirectIsRefusedEvenOnAnAllowedHost() {
        CalendarFetcher fetcher = new CalendarFetcher(settings(
                1 << 20, Duration.ofSeconds(5), List.of("calendar.example.com", "calendar.example.com:80"), true));

        assertThatThrownBy(() -> fetcher.redirect(
                        java.net.URI.create("https://calendar.example.com/old.ics"),
                        "http://calendar.example.com/new.ics?token=s3cr3t",
                        "calendar.example.com"))
                .isInstanceOf(IcalOperationException.class)
                .hasMessageContaining("from https to http, which is refused")
                .hasMessageNotContaining("s3cr3t");
        // the same path on https stays allowed
        assertThat(fetcher.redirect(
                        java.net.URI.create("https://calendar.example.com/old.ics"),
                        "/new.ics",
                        "calendar.example.com"))
                .hasToString("https://calendar.example.com/new.ics");
    }

    @Test
    void aRedirectToAnotherPortOfTheSameHostIsRefusedEvenWhenThePortIsListed() {
        CalendarFetcher fetcher = new CalendarFetcher(settings(
                1 << 20, Duration.ofSeconds(5), List.of("calendar.example.com", "calendar.example.com:8443"), false));

        assertThatThrownBy(() -> fetcher.redirect(
                        java.net.URI.create("https://calendar.example.com/old.ics"),
                        "https://calendar.example.com:8443/new.ics",
                        "calendar.example.com"))
                .hasMessageContaining("to another host or port, which is refused");
    }

    @Test
    void withoutAPortOnlyTheDefaultPortOfTheSchemeIsAllowed() {
        HostPolicy https = new HostPolicy(List.of("calendar.example.com"), false);
        HostPolicy both = new HostPolicy(List.of("calendar.example.com"), true);

        assertThat(https.require("https://calendar.example.com/a.ics")).hasHost("calendar.example.com");
        assertThat(https.require("https://calendar.example.com:443/a.ics")).hasPort(443);
        assertThat(both.require("http://calendar.example.com/a.ics")).hasPort(-1);
        assertThat(both.require("http://calendar.example.com:80/a.ics")).hasPort(80);
        for (String url : List.of(
                "https://calendar.example.com:8443/a.ics?token=s3cr3t",
                "https://calendar.example.com:80/a.ics",
                "https://calendar.example.com:22/",
                "http://calendar.example.com:443/a.ics",
                "http://calendar.example.com:8080/a.ics")) {
            assertThatThrownBy(() -> both.require(url))
                    .as(url)
                    .isInstanceOf(IcalOperationException.class)
                    .hasMessageContaining("is not in allowedHosts")
                    .hasMessageContaining("calendar.example.com")
                    .hasMessageNotContaining("s3cr3t");
        }
        // the default port of http is 80, so http on the https default port is refused
        assertThatThrownBy(() -> https.require("http://calendar.example.com/a.ics"))
                .hasMessageContaining("must use https");
    }

    @Test
    void aListedPortIsTheOnlyPortOfThatEntry() {
        HostPolicy policy = new HostPolicy(List.of("calendar.example.com:8443", "*.cal.example.org:9443"), true);

        assertThat(policy.require("https://calendar.example.com:8443/a.ics")).hasPort(8443);
        assertThat(policy.require("https://x.cal.example.org:9443/a.ics")).hasPort(9443);
        assertThatThrownBy(() -> policy.require("https://calendar.example.com/a.ics"))
                .hasMessageContaining("The port 443 of the host 'calendar.example.com' is not in allowedHosts");
        assertThatThrownBy(() -> policy.require("https://x.cal.example.org:8443/a.ics"))
                .hasMessageContaining("is not in allowedHosts");
        assertThatThrownBy(() -> policy.require("https://cal.example.org:9443/a.ics"))
                .hasMessageContaining("The host 'cal.example.org' is not in allowedHosts");
    }

    @Test
    void aPortOutsideTheListIsNeverCalled() {
        IcalService defaultPort = new IcalService(settings(1 << 20, Duration.ofSeconds(5), List.of("127.0.0.1"), true));

        assertThatThrownBy(() -> defaultPort.fetch(url("/c.ics")))
                .hasMessageContaining("is not in allowedHosts")
                .hasMessageContaining("127.0.0.1");
        assertThat(server.getAllServeEvents()).isEmpty();
    }

    @Test
    void tooBroadWildcardsAndBadPortsAreRefusedAtStartup() {
        for (String pattern : List.of(
                "*.com",
                "*.io:443",
                "*.localhost",
                "*.",
                "*",
                "a.*.com",
                "example.com:0",
                "example.com:70000",
                "example.com:x",
                "example.com:")) {
            assertThatThrownBy(() -> HostPolicy.parsePattern(pattern))
                    .as(pattern)
                    .isInstanceOf(IcalOperationException.class)
                    .hasMessageContaining("allowedHosts entry");
        }
        assertThat(HostPolicy.parsePattern("*.example.com:8443"))
                .isEqualTo(new HostPolicy.Pattern(true, "example.com", 8443));
        assertThat(HostPolicy.parsePattern("example.com"))
                .isEqualTo(new HostPolicy.Pattern(false, "example.com", null));
    }
}
