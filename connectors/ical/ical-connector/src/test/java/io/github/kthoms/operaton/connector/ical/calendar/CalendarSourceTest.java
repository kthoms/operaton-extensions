/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.calendar;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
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
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Named calendar sources: credentials reach only the source's own host, and never show up in a message or toString. */
class CalendarSourceTest {

    private static final String ICS =
            calendar(lines(event("remote", "DTSTART:20260302T090000Z", "DTEND:20260302T100000Z")));
    private static final String PASSWORD = "p4ss-w0rd-s3cr3t";
    private static final String TOKEN = "tok-s3cr3t-xyz";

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

    private static String base() {
        return "http://127.0.0.1:" + server.port();
    }

    private static IcalService service(CalendarSource... sources) {
        Settings d = Settings.defaults();
        return new IcalService(new Settings(
                d.maxDocumentBytes(),
                d.maxEvents(),
                d.maxOccurrences(),
                d.maxWindowDays(),
                Duration.ofSeconds(5),
                Duration.ofSeconds(10),
                List.of("127.0.0.1:" + server.port()),
                true,
                d.stringVariableLimit(),
                d.prodId(),
                List.of(sources)));
    }

    @Test
    void basicAuthSendsTheEncodedUserAndPasswordToTheSourceUrl() {
        server.stubFor(get(urlEqualTo("/basic.ics")).willReturn(aResponse().withBody(ICS)));
        IcalService service = service(
                new CalendarSource("team", base() + "/basic.ics", CalendarSource.Auth.BASIC, "alice", PASSWORD));

        assertThat(service.fetchSource("team")).isEqualTo(ICS.getBytes(StandardCharsets.UTF_8));

        String expected =
                "Basic " + Base64.getEncoder().encodeToString(("alice:" + PASSWORD).getBytes(StandardCharsets.UTF_8));
        server.verify(getRequestedFor(urlEqualTo("/basic.ics")).withHeader("Authorization", equalTo(expected)));
    }

    @Test
    void bearerAuthSendsTheToken() {
        server.stubFor(get(urlEqualTo("/bearer.ics")).willReturn(aResponse().withBody(ICS)));
        IcalService service =
                service(new CalendarSource("team", base() + "/bearer.ics", CalendarSource.Auth.BEARER, null, TOKEN));

        assertThat(service.fetchSource("team")).isNotEmpty();

        server.verify(
                getRequestedFor(urlEqualTo("/bearer.ics")).withHeader("Authorization", equalTo("Bearer " + TOKEN)));
    }

    @Test
    void aSourceWithoutAuthAndAFreeUrlSendNoAuthorizationHeader() {
        server.stubFor(get(urlEqualTo("/open.ics")).willReturn(aResponse().withBody(ICS)));
        server.stubFor(get(urlEqualTo("/free.ics")).willReturn(aResponse().withBody(ICS)));
        IcalService service = service(
                new CalendarSource("open", base() + "/open.ics", null, null, null),
                new CalendarSource("team", base() + "/team.ics", CalendarSource.Auth.BEARER, null, TOKEN));

        service.fetchSource("open");
        // a URL given by a process never gets the credentials of a source, even for the same host
        service.fetch(base() + "/free.ics");

        server.verify(getRequestedFor(urlEqualTo("/open.ics")).withoutHeader("Authorization"));
        server.verify(getRequestedFor(urlEqualTo("/free.ics")).withoutHeader("Authorization"));
    }

    @Test
    void aRedirectOnTheSameHostKeepsTheCredentialsAndAnotherHostIsStillRefused() {
        server.stubFor(get(urlEqualTo("/old.ics"))
                .willReturn(aResponse().withStatus(302).withHeader("Location", "/new.ics")));
        server.stubFor(get(urlEqualTo("/new.ics")).willReturn(aResponse().withBody(ICS)));
        server.stubFor(get(urlEqualTo("/away.ics"))
                .willReturn(aResponse()
                        .withStatus(302)
                        .withHeader("Location", "http://localhost:" + server.port() + "/x.ics")));
        IcalService service = service(
                new CalendarSource("old", base() + "/old.ics", CalendarSource.Auth.BEARER, null, TOKEN),
                new CalendarSource("away", base() + "/away.ics", CalendarSource.Auth.BEARER, null, TOKEN));

        assertThat(service.fetchSource("old")).isNotEmpty();
        server.verify(getRequestedFor(urlEqualTo("/new.ics")).withHeader("Authorization", equalTo("Bearer " + TOKEN)));
        assertThatThrownBy(() -> service.fetchSource("away")).hasMessageContaining("to another host or port");
        // the credentials never went to localhost: nothing but the allowed host's server exists here, and it saw
        // exactly the two requests for /away.ics and /old.ics + /new.ics
        assertThat(server.getAllServeEvents()).hasSize(3);
    }

    @Test
    void aFailureNamesTheStatusAndTheHostButNeitherTheSecretNorTheUrl() {
        server.stubFor(get(urlEqualTo("/dav/secret-path-1234.ics?key=urlsecret"))
                .willReturn(aResponse().withStatus(401)));
        IcalService service = service(new CalendarSource(
                "team",
                base() + "/dav/secret-path-1234.ics?key=urlsecret",
                CalendarSource.Auth.BASIC,
                "alice",
                PASSWORD));

        assertThatThrownBy(() -> service.fetchSource("team"))
                .isInstanceOf(IcalOperationException.class)
                .hasMessageContaining("HTTP status 401")
                .hasMessageContaining("127.0.0.1")
                .hasMessageNotContaining(PASSWORD)
                .hasMessageNotContaining("alice")
                .hasMessageNotContaining("secret-path")
                .hasMessageNotContaining("urlsecret");
    }

    @Test
    void anUnknownSourceListsTheConfiguredNamesButNothingElse() {
        IcalService service =
                service(new CalendarSource("team", base() + "/t.ics", CalendarSource.Auth.BEARER, null, TOKEN));

        assertThatThrownBy(() -> service.fetchSource("other"))
                .hasMessageContaining("Unknown calendar source 'other'; configured: [team]")
                .hasMessageNotContaining(TOKEN);
        assertThat(server.getAllServeEvents()).isEmpty();
    }

    @Test
    void anUnknownSourceNameFromTheProcessIsCleanedAndCutInTheMessage() {
        IcalService service =
                service(new CalendarSource("team", base() + "/t.ics", CalendarSource.Auth.BEARER, null, TOKEN));
        String hostile = "evil\nINJECTED" + "x".repeat(500);

        assertThatThrownBy(() -> service.fetchSource(hostile))
                .isInstanceOf(IcalOperationException.class)
                .satisfies(e -> {
                    assertThat(e.getMessage()).doesNotContain("\n").hasSizeLessThan(200);
                    assertThat(e.getMessage()).startsWith("Unknown calendar source 'evil?INJECTED");
                });
    }

    private static Settings insecureSettings(CalendarSource source) {
        Settings d = Settings.defaults();
        return new Settings(
                d.maxDocumentBytes(),
                d.maxEvents(),
                d.maxOccurrences(),
                d.maxWindowDays(),
                d.connectTimeout(),
                d.requestTimeout(),
                List.of("calendar.example.com", "localhost", "127.0.0.2"),
                true,
                d.stringVariableLimit(),
                d.prodId(),
                List.of(source));
    }

    @Test
    void credentialsAreNeverSentOverPlainHttpEvenWhenInsecureHttpIsAllowedExceptToALoopbackHost() {
        CalendarSource bearer = new CalendarSource(
                "team", "http://calendar.example.com/t.ics", CalendarSource.Auth.BEARER, null, TOKEN);
        CalendarSource basic = new CalendarSource(
                "work", "http://calendar.example.com/dav/", CalendarSource.Auth.BASIC, "alice", PASSWORD);

        for (CalendarSource source : List.of(bearer, basic)) {
            assertThatThrownBy(() -> insecureSettings(source))
                    .isInstanceOf(IcalOperationException.class)
                    .hasMessageContaining("The calendar source '%s' is not usable".formatted(source.name()))
                    .hasMessageContaining("sent unencrypted")
                    .hasMessageNotContaining(TOKEN)
                    .hasMessageNotContaining(PASSWORD);
        }
        // https with credentials, a source without credentials over http, and loopback hosts over http are accepted
        assertThat(insecureSettings(new CalendarSource(
                        "a", "https://calendar.example.com/t.ics", CalendarSource.Auth.BEARER, null, TOKEN)))
                .isNotNull();
        assertThat(insecureSettings(new CalendarSource("b", "http://calendar.example.com/t.ics", null, null, null)))
                .isNotNull();
        for (String loopback : List.of("http://localhost:80/t.ics", "http://127.0.0.2/t.ics")) {
            assertThat(insecureSettings(new CalendarSource("c", loopback, CalendarSource.Auth.BEARER, null, TOKEN)))
                    .isNotNull();
        }
    }

    @Test
    void theCauseOfARefusedSourceIsChainedWithoutTheUrlOrTheSecret() {
        CalendarSource source = new CalendarSource(
                "team", "http://calendar.example.com/t.ics?key=urlsecret", CalendarSource.Auth.BEARER, null, TOKEN);

        assertThatThrownBy(() -> insecureSettings(source))
                .isInstanceOf(IcalOperationException.class)
                .satisfies(e -> assertThat(e.getCause()).isNotNull())
                .satisfies(e -> assertThat(org.apache.commons.lang3.exception.ExceptionUtils.getStackTrace(e))
                        .doesNotContain(TOKEN)
                        .doesNotContain("urlsecret"));
    }

    @Test
    void anUnknownAuthChainsTheCauseButNotTheValue() {
        assertThatThrownBy(() -> CalendarSource.Auth.parse("foo-secret"))
                .isInstanceOf(IcalOperationException.class)
                .satisfies(e -> assertThat(e.getCause()).isNotNull())
                .satisfies(e -> assertThat(org.apache.commons.lang3.exception.ExceptionUtils.getStackTrace(e)
                                .toLowerCase(java.util.Locale.ROOT))
                        .doesNotContain("foo-secret")
                        .doesNotContain("foo"))
                .satisfies(e -> assertThat(e.getCause()).isInstanceOf(IcalOperationException.LibraryFailure.class));
    }

    @Test
    void anInvalidUrlFailsWhenTheSourceIsCreatedNamingTheSourceButNotTheUrl() {
        assertThatThrownBy(() -> new CalendarSource("team", "http://[bad-urlsecret", null, null, null))
                .isInstanceOf(IcalOperationException.class)
                .hasMessageContaining("'team'")
                .hasMessageNotContaining("urlsecret")
                .satisfies(e -> assertThat(e.getCause()).isInstanceOf(IcalOperationException.LibraryFailure.class))
                .satisfies(e -> assertThat(org.apache.commons.lang3.exception.ExceptionUtils.getStackTrace(e))
                        .doesNotContain("urlsecret"));
        assertThat(new CalendarSource("ok", "https://calendar.example.com/t.ics?key=urlsecret", null, null, null)
                        .toString())
                .contains("host=calendar.example.com")
                .doesNotContain("urlsecret");
    }

    @Test
    void onlyRealLoopbackNamesCountAsLoopback() {
        assertThat(HostPolicy.isLoopback("localhost")).isTrue();
        assertThat(HostPolicy.isLoopback("LOCALHOST")).isTrue();
        assertThat(HostPolicy.isLoopback("127.0.0.1")).isTrue();
        assertThat(HostPolicy.isLoopback("127.255.255.255")).isTrue();
        assertThat(HostPolicy.isLoopback("[::1]")).isTrue();
        assertThat(HostPolicy.isLoopback("127.0.0.256")).isFalse();
        assertThat(HostPolicy.isLoopback("127.0.0.1.example.com")).isFalse();
        assertThat(HostPolicy.isLoopback("localhost.example.com")).isFalse();
        assertThat(HostPolicy.isLoopback("128.0.0.1")).isFalse();
        assertThat(HostPolicy.isLoopback(null)).isFalse();
    }

    @Test
    void aSourceOnAHostOrPortThatIsNotAllowedStopsTheSettings() {
        Settings d = Settings.defaults();
        CalendarSource elsewhere = new CalendarSource(
                "team", "https://evil.example.net/x.ics?token=urlsecret", CalendarSource.Auth.BEARER, null, TOKEN);

        assertThatThrownBy(() -> new Settings(
                        d.maxDocumentBytes(),
                        d.maxEvents(),
                        d.maxOccurrences(),
                        d.maxWindowDays(),
                        d.connectTimeout(),
                        d.requestTimeout(),
                        List.of("calendar.example.com"),
                        false,
                        d.stringVariableLimit(),
                        d.prodId(),
                        List.of(elsewhere)))
                .isInstanceOf(IcalOperationException.class)
                .hasMessageContaining("The calendar source 'team' is not usable")
                .hasMessageContaining("evil.example.net")
                .hasMessageNotContaining("urlsecret")
                .hasMessageNotContaining(TOKEN);
        assertThatThrownBy(() -> new Settings(
                        d.maxDocumentBytes(),
                        d.maxEvents(),
                        d.maxOccurrences(),
                        d.maxWindowDays(),
                        d.connectTimeout(),
                        d.requestTimeout(),
                        List.of(),
                        false,
                        d.stringVariableLimit(),
                        d.prodId(),
                        List.of(elsewhere)))
                .hasMessageContaining("Downloads are switched off");
    }

    @Test
    void theSourceShapeIsValidatedWithoutQuotingSecrets() {
        assertThatThrownBy(() -> new CalendarSource("a b", "https://x.example.com/", null, null, null))
                .hasMessageContaining("name of a calendar source");
        assertThatThrownBy(() -> new CalendarSource("a", " ", null, null, null)).hasMessageContaining("needs a url");
        assertThatThrownBy(() -> new CalendarSource("a", "https://x.example.com/", null, "u", PASSWORD))
                .hasMessageContaining("no auth")
                .hasMessageNotContaining(PASSWORD);
        assertThatThrownBy(() ->
                        new CalendarSource("a", "https://x.example.com/", CalendarSource.Auth.BASIC, "u:v", PASSWORD))
                .hasMessageNotContaining(PASSWORD);
        assertThatThrownBy(
                        () -> new CalendarSource("a", "https://x.example.com/", CalendarSource.Auth.BASIC, "u", null))
                .hasMessageContaining("password");
        assertThatThrownBy(
                        () -> new CalendarSource("a", "https://x.example.com/", CalendarSource.Auth.BEARER, "u", TOKEN))
                .hasMessageContaining("no username");
        assertThatThrownBy(() ->
                        new CalendarSource("a", "https://x.example.com/", CalendarSource.Auth.BEARER, null, "to\nken"))
                .hasMessageContaining("control characters")
                .hasMessageNotContaining("to\nken");
    }

    @Test
    void toStringShowsNeitherTheUrlNorTheCredentials() {
        CalendarSource source = new CalendarSource(
                "team",
                "https://calendar.example.com/dav/secret-path.ics?key=urlsecret",
                CalendarSource.Auth.BASIC,
                "alice",
                PASSWORD);

        assertThat(source.toString())
                .contains("team")
                .contains("calendar.example.com")
                .contains("BASIC")
                .doesNotContain(PASSWORD)
                .doesNotContain("alice")
                .doesNotContain("secret-path")
                .doesNotContain("urlsecret");
        Settings withSource = new Settings(
                Settings.defaults().maxDocumentBytes(),
                5000,
                5000,
                3660,
                Duration.ofSeconds(1),
                Duration.ofSeconds(1),
                List.of("calendar.example.com"),
                false,
                2000,
                "-//x//y//EN",
                List.of(source));
        assertThat(withSource.toString())
                .doesNotContain(PASSWORD)
                .doesNotContain("alice")
                .doesNotContain("urlsecret");
    }
}
