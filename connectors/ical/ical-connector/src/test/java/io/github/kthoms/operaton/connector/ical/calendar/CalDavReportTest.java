/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.calendar;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matching;
import static com.github.tomakehurst.wiremock.client.WireMock.request;
import static com.github.tomakehurst.wiremock.client.WireMock.requestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The CalDAV calendar-query REPORT (RFC 4791, section 7.8) against a WireMock server that answers like a CalDAV one. */
class CalDavReportTest {

    private static final String PASSWORD = "p4ss-w0rd-s3cr3t";
    private static final Instant FROM = Instant.parse("2026-03-01T00:00:00Z");
    private static final Instant TO = Instant.parse("2026-03-08T00:00:00Z");

    /** A multistatus as Radicale and Nextcloud write it: href, etag and calendar-data per resource. */
    private static final String MULTISTATUS = """
            <?xml version="1.0" encoding="utf-8"?>
            <D:multistatus xmlns:D="DAV:" xmlns:C="urn:ietf:params:xml:ns:caldav" xmlns:CS="http://calendarserver.org/ns/">
              <D:response>
                <D:href>/dav/work/standup-1.ics</D:href>
                <D:propstat>
                  <D:prop>
                    <D:getetag>"2f4a-standup"</D:getetag>
                    <C:calendar-data>BEGIN:VCALENDAR
            VERSION:2.0
            PRODID:-//Example Corp.//CalDAV Server//EN
            BEGIN:VEVENT
            UID:standup-1@example.com
            DTSTAMP:20260101T000000Z
            DTSTART:20260302T080000Z
            DTEND:20260302T081500Z
            SUMMARY:Stand-up &amp; sync
            RRULE:FREQ=DAILY;COUNT=5
            END:VEVENT
            END:VCALENDAR
            </C:calendar-data>
                  </D:prop>
                  <D:status>HTTP/1.1 200 OK</D:status>
                </D:propstat>
              </D:response>
              <D:response>
                <D:href>/dav/work/review-2.ics</D:href>
                <D:propstat>
                  <D:prop>
                    <D:getetag>"91bc-review"</D:getetag>
                    <C:calendar-data><![CDATA[BEGIN:VCALENDAR
            VERSION:2.0
            PRODID:-//Example Corp.//CalDAV Server//EN
            BEGIN:VEVENT
            UID:review-2@example.com
            DTSTAMP:20260101T000000Z
            DTSTART;VALUE=DATE:20260305
            DTEND;VALUE=DATE:20260306
            SUMMARY:Review day
            END:VEVENT
            END:VCALENDAR
            ]]></C:calendar-data>
                  </D:prop>
                  <D:status>HTTP/1.1 200 OK</D:status>
                </D:propstat>
              </D:response>
              <D:response>
                <D:href>/dav/work/no-data.ics</D:href>
                <D:propstat>
                  <D:prop><C:calendar-data/></D:prop>
                  <D:status>HTTP/1.1 404 Not Found</D:status>
                </D:propstat>
              </D:response>
            </D:multistatus>
            """;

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

    private static String collection() {
        return "http://127.0.0.1:" + server.port() + "/dav/work/";
    }

    private static IcalService service(long maxBytes, int maxEvents, CalendarSource... sources) {
        Settings d = Settings.defaults();
        return new IcalService(new Settings(
                maxBytes,
                maxEvents,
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

    private static IcalService service() {
        return service(
                Settings.DEFAULT_MAX_DOCUMENT_BYTES,
                Settings.DEFAULT_MAX_EVENTS,
                new CalendarSource("work", collection(), CalendarSource.Auth.BASIC, "alice", PASSWORD));
    }

    private static void answer(int status, String body) {
        server.stubFor(request("REPORT", urlEqualTo("/dav/work/"))
                .willReturn(aResponse()
                        .withStatus(status)
                        .withHeader("Content-Type", "application/xml; charset=utf-8")
                        .withBody(body)));
    }

    @Test
    void aCalendarQueryWithATimeRangeIsSentAndTheEventsOfEveryResponseAreRead() {
        answer(207, MULTISTATUS);

        IcalService.ParseResult result = service().report("work", FROM, TO, ZoneOffset.UTC);

        assertThat(result.events())
                .extracting(e -> e.get("uid"))
                .containsExactly("standup-1@example.com", "review-2@example.com");
        Map<String, Object> standup = result.events().get(0);
        assertThat(standup)
                .containsEntry("summary", "Stand-up & sync")
                .containsEntry("start", "2026-03-02T08:00:00Z")
                .containsEntry("recurrence", "FREQ=DAILY;COUNT=5");
        assertThat(result.events().get(1)).containsEntry("allDay", true).containsEntry("start", "2026-03-05");
        server.verify(
                1,
                requestedFor("REPORT", urlEqualTo("/dav/work/"))
                        .withHeader("Depth", equalTo("1"))
                        .withHeader("Content-Type", containing("application/xml"))
                        .withHeader("Authorization", matching("Basic [A-Za-z0-9+/=]+"))
                        .withRequestBody(containing(
                                "<C:calendar-query xmlns:D=\"DAV:\" xmlns:C=\"urn:ietf:params:xml:ns:caldav\">"))
                        .withRequestBody(containing("<C:calendar-data/>"))
                        .withRequestBody(containing("<C:comp-filter name=\"VCALENDAR\">"))
                        .withRequestBody(containing("<C:comp-filter name=\"VEVENT\">"))
                        .withRequestBody(
                                containing("<C:time-range start=\"20260301T000000Z\" end=\"20260308T000000Z\"/>")));
    }

    @Test
    void anEmptyMultistatusIsAnEmptyResult() {
        answer(207, "<D:multistatus xmlns:D=\"DAV:\"/>");

        assertThat(service().report("work", FROM, TO, ZoneOffset.UTC).events()).isEmpty();
    }

    @Test
    void anEmptyCalendarDataInASuccessfulPropstatFailsInsteadOfBeingSkipped() {
        answer(207, """
                <D:multistatus xmlns:D="DAV:" xmlns:C="urn:ietf:params:xml:ns:caldav"><D:response><D:propstat><D:prop>
                <C:calendar-data>  </C:calendar-data></D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response></D:multistatus>
                """);

        assertThatThrownBy(() -> service().report("work", FROM, TO, ZoneOffset.UTC))
                .isInstanceOf(IcalOperationException.class)
                .hasMessage("The CalDAV answer has an empty calendar-data for a resource with status 200");
    }

    @Test
    void timesWithoutAZoneAreReadInTheGivenZone() {
        answer(207, """
                <D:multistatus xmlns:D="DAV:" xmlns:C="urn:ietf:params:xml:ns:caldav"><D:response><D:propstat><D:prop>
                <C:calendar-data>BEGIN:VCALENDAR
                VERSION:2.0
                PRODID:-//x//y//EN
                BEGIN:VEVENT
                UID:floating
                DTSTAMP:20260101T000000Z
                DTSTART:20260302T090000
                DTEND:20260302T100000
                END:VEVENT
                END:VCALENDAR
                </C:calendar-data></D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response></D:multistatus>
                """);

        assertThat(service()
                        .report("work", FROM, TO, ZoneId.of("Europe/Berlin"))
                        .events()
                        .get(0))
                .containsEntry("start", "2026-03-02T09:00:00+01:00");
    }

    @Test
    void aStatusOtherThan207FailsWithTheStatusAndNeitherSecretNorUrl() {
        answer(401, "<error>login password " + PASSWORD + "</error>");

        assertThatThrownBy(() -> service().report("work", FROM, TO, ZoneOffset.UTC))
                .isInstanceOf(IcalOperationException.class)
                .hasMessageContaining("HTTP status 401 (207 expected)")
                .hasMessageContaining("127.0.0.1")
                .hasMessageNotContaining(PASSWORD)
                .hasMessageNotContaining("alice")
                .hasMessageNotContaining("/dav/work");
    }

    @Test
    void aRedirectIsRefusedAndNotFollowed() {
        server.stubFor(request("REPORT", urlEqualTo("/dav/work/"))
                .willReturn(aResponse().withStatus(301).withHeader("Location", "http://127.0.0.1:1/elsewhere/")));

        assertThatThrownBy(() -> service().report("work", FROM, TO, ZoneOffset.UTC))
                .hasMessageContaining("answered the REPORT with a redirect (HTTP status 301), which is refused")
                .hasMessageNotContaining("elsewhere");
        assertThat(server.getAllServeEvents()).hasSize(1);
    }

    @Test
    void aDocumentTypeDeclarationIsRefusedAndNoEntityIsResolved() {
        server.stubFor(request("GET", urlEqualTo("/xxe")).willReturn(aResponse().withBody("secret")));
        answer(
                207,
                "<?xml version=\"1.0\"?><!DOCTYPE multistatus [<!ENTITY xxe SYSTEM \"http://127.0.0.1:" + server.port()
                        + "/xxe\">]><D:multistatus xmlns:D=\"DAV:\">&xxe;</D:multistatus>");

        assertThatThrownBy(() -> service().report("work", FROM, TO, ZoneOffset.UTC))
                .isInstanceOf(IcalOperationException.class)
                .hasMessageContaining("not valid XML")
                .hasMessageNotContaining("xxe");
        assertThat(server.findAll(com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor(urlEqualTo("/xxe"))))
                .isEmpty();
    }

    @Test
    void anEntityExpansionBombIsRefusedFast() {
        StringBuilder bomb = new StringBuilder("<?xml version=\"1.0\"?><!DOCTYPE m [<!ENTITY a \"aaaaaaaaaa\">");
        for (char c = 'b'; c <= 'i'; c++) {
            char previous = (char) (c - 1);
            bomb.append("<!ENTITY ").append(c).append(" \"");
            bomb.append(("&" + previous + ";").repeat(10)).append("\">");
        }
        bomb.append("]><D:multistatus xmlns:D=\"DAV:\">&i;</D:multistatus>");
        answer(207, bomb.toString());

        org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(
                Duration.ofSeconds(5),
                () -> assertThatThrownBy(() -> service().report("work", FROM, TO, ZoneOffset.UTC))
                        .isInstanceOf(IcalOperationException.class)
                        .hasMessageContaining("not valid XML"));
    }

    /** A multistatus whose {@code D:response} holds a chain of unknown elements, so the whole document is {@code depth} deep. */
    private static String nested(int depth) {
        // multistatus (1) + response (2) + (depth - 2) wrapper elements
        int wrappers = depth - 2;
        return "<D:multistatus xmlns:D=\"DAV:\"><D:response>" + "<x>".repeat(wrappers) + "</x>".repeat(wrappers)
                + "</D:response></D:multistatus>";
    }

    @Test
    void aMultistatusNestedUpTo64LevelsIsReadAndDeeperOnesAreRefusedWithoutAStackOverflow() {
        answer(207, nested(64));
        assertThat(service().report("work", FROM, TO, ZoneOffset.UTC).events()).isEmpty();

        for (int depth : new int[] {65, 20_000}) {
            answer(207, nested(depth));
            org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(
                    Duration.ofSeconds(10),
                    () -> assertThatThrownBy(() -> service().report("work", FROM, TO, ZoneOffset.UTC))
                            .isInstanceOf(IcalOperationException.class)
                            .hasMessageContaining("not valid XML"));
        }
    }

    @Test
    void calendarDataAndStatusHoldTextOnlyAndAnElementInsideIsRefusedAtAnyDepth() {
        for (int depth : new int[] {1, 65, 20_000}) {
            String inside = "<x>".repeat(depth) + "BEGIN:VCALENDAR" + "</x>".repeat(depth);
            answer(
                    207,
                    "<D:multistatus xmlns:D=\"DAV:\" xmlns:C=\"urn:ietf:params:xml:ns:caldav\"><D:response><D:propstat><D:prop>"
                            + "<C:calendar-data>" + inside + "</C:calendar-data></D:prop>"
                            + "<D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response></D:multistatus>");
            assertThatThrownBy(() -> service().report("work", FROM, TO, ZoneOffset.UTC))
                    .isInstanceOf(IcalOperationException.class)
                    .satisfies(e -> assertThat(e.getMessage())
                            .containsAnyOf("holds text only", "not valid XML")
                            .doesNotContain("BEGIN:VCALENDAR"));
        }
        answer(
                207,
                "<D:multistatus xmlns:D=\"DAV:\"><D:response><D:propstat><D:prop/>"
                        + "<D:status>HTTP/1.1 <x>200</x> OK</D:status></D:propstat></D:response></D:multistatus>");
        assertThatThrownBy(() -> service().report("work", FROM, TO, ZoneOffset.UTC))
                .isInstanceOf(IcalOperationException.class)
                .hasMessageContaining("inside a status element, which holds text only");
        answer(
                207,
                "<D:multistatus xmlns:D=\"DAV:\" xmlns:C=\"urn:ietf:params:xml:ns:caldav\"><D:response><D:propstat><D:prop>"
                        + "<C:calendar-data>BEGIN:VCALENDAR<x/></C:calendar-data></D:prop>"
                        + "<D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response></D:multistatus>");
        assertThatThrownBy(() -> service().report("work", FROM, TO, ZoneOffset.UTC))
                .isInstanceOf(IcalOperationException.class)
                .hasMessageContaining("inside a calendar-data element, which holds text only");
    }

    @Test
    void anAnswerThatIsNotAMultistatusIsRefused() {
        answer(207, "<html><body>hunter2</body></html>");
        assertThatThrownBy(() -> service().report("work", FROM, TO, ZoneOffset.UTC))
                .hasMessageContaining("not a DAV multistatus document")
                .hasMessageNotContaining("hunter2");

        answer(207, "this is not xml, hunter2");
        assertThatThrownBy(() -> service().report("work", FROM, TO, ZoneOffset.UTC))
                .hasMessageContaining("not valid XML")
                .hasMessageNotContaining("hunter2");

        answer(
                207,
                "<D:multistatus xmlns:D=\"DAV:\"><D:response><D:propstat><D:prop/></D:propstat></D:response></D:multistatus>");
        assertThatThrownBy(() -> service().report("work", FROM, TO, ZoneOffset.UTC))
                .hasMessageContaining("propstat without a status");
    }

    @Test
    void calendarDataThatIsNoCalendarFailsWithoutQuotingIt() {
        answer(207, """
                <D:multistatus xmlns:D="DAV:" xmlns:C="urn:ietf:params:xml:ns:caldav"><D:response><D:propstat><D:prop>
                <C:calendar-data>BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                DTSTART:hunter2
                END:VEVENT
                END:VCALENDAR
                </C:calendar-data></D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response></D:multistatus>
                """);

        assertThatThrownBy(() -> service().report("work", FROM, TO, ZoneOffset.UTC))
                .isInstanceOf(IcalOperationException.class)
                .satisfies(e -> assertThat(org.apache.commons.lang3.exception.ExceptionUtils.getStackTrace(e))
                        .doesNotContain("hunter2"));
    }

    @Test
    void theLimitsOfTheCalendarsApplyToTheAnswer() {
        answer(207, MULTISTATUS);
        CalendarSource source = new CalendarSource("work", collection(), CalendarSource.Auth.NONE, null, null);

        assertThatThrownBy(() -> service(200, 5000, source).report("work", FROM, TO, ZoneOffset.UTC))
                .hasMessageContaining("larger than the limit of 200 bytes");
        assertThatThrownBy(() -> service(1 << 20, 2, source).report("work", FROM, TO, ZoneOffset.UTC))
                .hasMessageContaining("more than 2 responses (maxEvents)");
        assertThat(service(1 << 20, 2, source).settings().maxEvents()).isEqualTo(2);
    }

    @Test
    void theWindowIsValidatedBeforeAnythingIsSent() {
        assertThatThrownBy(() -> service().report("work", TO, FROM, ZoneOffset.UTC))
                .hasMessageContaining("'to' is not after 'from'");
        assertThatThrownBy(() -> service().report("work", FROM, FROM.plusSeconds(3660L * 86400 + 1), ZoneOffset.UTC))
                .hasMessageContaining("maxWindowDays");
        assertThat(server.getAllServeEvents()).isEmpty();
    }

    @Test
    void anUnknownSourceFails() {
        assertThatThrownBy(() -> service().report("home", FROM, TO, ZoneOffset.UTC))
                .hasMessageContaining("Unknown calendar source 'home'; configured: [work]");
    }
}
