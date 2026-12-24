/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.calendar;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.ical.operation.IcalAction;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/**
 * The CALDAV_REPORT operation against a real CalDAV server: Radicale 3.9.4 ({@code tomsquest/docker-radicale}) with
 * HTTP Basic authentication. The calendar is created with {@code MKCALENDAR} and filled with {@code PUT}, a recurring
 * event, an all-day event and one outside the queried window; the connector queries it through a configured calendar
 * source. Needs Docker; run by the failsafe plugin ({@code ./mvnw verify}).
 *
 * <p>The WireMock tests ({@link CalDavReportTest}) stay for the error shapes a real server does not produce on demand
 * (an oversized body, a DTD, a redirect, deep nesting).
 */
@Testcontainers
class CalDavRadicaleIT {

    private static final String USER = "alice";
    private static final String PASSWORD = "radicale-it-s3cr3t";
    private static final int PORT = 5232;

    /** Radicale with the htpasswd file below: no anonymous access. */
    private static final String CONFIG = """
            [server]
            hosts = 0.0.0.0:5232
            type = cheroot

            [auth]
            type = htpasswd
            htpasswd_filename = /config/users
            htpasswd_encryption = plain

            [storage]
            filesystem_folder = /data/collections
            """;

    @Container
    static final GenericContainer<?> RADICALE = new GenericContainer<>(
                    DockerImageName.parse("tomsquest/docker-radicale:3.9.4.0"))
            .withExposedPorts(PORT)
            .withCopyToContainer(Transferable.of(CONFIG, 0644), "/config/config")
            .withCopyToContainer(Transferable.of(USER + ":" + PASSWORD + "\n", 0644), "/config/users")
            .waitingFor(Wait.forHttp("/.web/").forStatusCode(200));

    private static final HttpClient HTTP =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    private static String collection;

    @BeforeAll
    static void createTheCalendarAndItsEvents() throws IOException, InterruptedException {
        collection = "http://" + RADICALE.getHost() + ":" + RADICALE.getMappedPort(PORT) + "/" + USER + "/work/";
        send("MKCALENDAR", collection, PASSWORD, null, 201);
        // a weekly stand-up (Mondays 09:00 Berlin, 6 times from 2026-02-23): the master starts before the window
        put(
                "standup.ics",
                Ics.calendar(Ics.lines(
                        Ics.BERLIN,
                        Ics.event(
                                "standup@example.com",
                                "DTSTART;TZID=Europe/Berlin:20260223T090000",
                                "DTEND;TZID=Europe/Berlin:20260223T091500",
                                "SUMMARY:Stand-up",
                                "RRULE:FREQ=WEEKLY;COUNT=6"))));
        put(
                "offsite.ics",
                Ics.calendar(Ics.lines(Ics.event(
                        "offsite@example.com",
                        "DTSTART;VALUE=DATE:20260312",
                        "DTEND;VALUE=DATE:20260314",
                        "SUMMARY:Offsite"))));
        put(
                "summer.ics",
                Ics.calendar(Ics.lines(Ics.event(
                        "summer@example.com",
                        "DTSTART:20260715T100000Z",
                        "DTEND:20260715T110000Z",
                        "SUMMARY:Summer party"))));
    }

    private static void put(String name, String calendar) throws IOException, InterruptedException {
        send("PUT", collection + name, PASSWORD, calendar, 201);
    }

    private static void send(String method, String url, String password, String body, int expectedStatus)
            throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(20))
                .header(
                        "Authorization",
                        "Basic "
                                + Base64.getEncoder()
                                        .encodeToString((USER + ":" + password).getBytes(StandardCharsets.UTF_8)))
                .method(
                        method,
                        body == null
                                ? HttpRequest.BodyPublishers.noBody()
                                : HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        if (body != null) {
            request.header("Content-Type", "text/calendar; charset=utf-8");
        }
        HttpResponse<String> response = HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode())
                .as("%s %s: %s", method, url.substring(url.indexOf("/", 8)), response.body())
                .isEqualTo(expectedStatus);
    }

    private static IcalService service(String password) {
        Settings d = Settings.defaults();
        URI uri = URI.create(collection);
        // Radicale is on the loopback address of the Docker host: http with credentials is allowed there only
        return new IcalService(new Settings(
                d.maxDocumentBytes(),
                d.maxEvents(),
                d.maxOccurrences(),
                d.maxWindowDays(),
                Duration.ofSeconds(10),
                Duration.ofSeconds(30),
                List.of(uri.getHost() + ":" + uri.getPort()),
                true,
                d.stringVariableLimit(),
                d.prodId(),
                List.of(new CalendarSource("work", collection, CalendarSource.Auth.BASIC, USER, password))));
    }

    @Test
    @SuppressWarnings("unchecked")
    void caldavReportThroughAConfiguredSourceReturnsExactlyTheEventsOfTheWindow() {
        Map<String, Object> outputs = IcalAction.execute(
                service(PASSWORD),
                Map.of(
                        "operation", "CALDAV_REPORT",
                        "source", "work",
                        "from", "2026-03-01",
                        "to", "2026-03-31",
                        "timeZone", "Europe/Berlin"),
                null);

        List<Map<String, Object>> events = (List<Map<String, Object>>) outputs.get("events");
        // the server applies the time range: the July event is not returned, the recurring master (it starts in
        // February) and the all-day event are; the order of the answer is the server's
        assertThat(outputs.get("eventCount")).isEqualTo(2);
        assertThat(events)
                .extracting(e -> e.get("uid"))
                .containsExactlyInAnyOrder("standup@example.com", "offsite@example.com");
        Map<String, Object> standup = events.stream()
                .filter(e -> e.get("uid").equals("standup@example.com"))
                .findFirst()
                .orElseThrow();
        assertThat(standup)
                .containsEntry("summary", "Stand-up")
                .containsEntry("start", "2026-02-23T09:00:00+01:00")
                .containsEntry("end", "2026-02-23T09:15:00+01:00")
                .containsEntry("timeZone", "Europe/Berlin")
                .containsEntry("allDay", false)
                .containsEntry("recurring", true)
                .containsEntry("recurrence", "FREQ=WEEKLY;COUNT=6");
        Map<String, Object> offsite = events.stream()
                .filter(e -> e.get("uid").equals("offsite@example.com"))
                .findFirst()
                .orElseThrow();
        assertThat(offsite)
                .containsEntry("summary", "Offsite")
                .containsEntry("start", "2026-03-12")
                .containsEntry("end", "2026-03-14")
                .containsEntry("allDay", true)
                .containsEntry("recurring", false);
    }

    @Test
    void aWindowWithoutEventsIsAnEmptyResult() {
        IcalService.ParseResult result = service(PASSWORD)
                .report(
                        "work",
                        java.time.Instant.parse("2026-05-01T00:00:00Z"),
                        java.time.Instant.parse("2026-05-02T00:00:00Z"),
                        java.time.ZoneOffset.UTC);

        assertThat(result.events()).isEmpty();
    }

    @Test
    void aWrongPasswordFailsWithTheStatusAndNeitherPasswordNorUrl() {
        assertThatThrownBy(() -> service("wrong-password-s3cr3t")
                        .report(
                                "work",
                                java.time.Instant.parse("2026-03-01T00:00:00Z"),
                                java.time.Instant.parse("2026-03-31T00:00:00Z"),
                                java.time.ZoneOffset.UTC))
                .isInstanceOf(IcalOperationException.class)
                .hasMessageContaining("HTTP status 401")
                .hasMessageNotContaining("wrong-password-s3cr3t")
                .hasMessageNotContaining("/" + USER + "/work/");
    }
}
