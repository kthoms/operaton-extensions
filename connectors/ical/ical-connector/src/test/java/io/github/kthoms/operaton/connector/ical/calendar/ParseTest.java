/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.calendar;

import static io.github.kthoms.operaton.connector.ical.calendar.Ics.bytes;
import static io.github.kthoms.operaton.connector.ical.calendar.Ics.calendar;
import static io.github.kthoms.operaton.connector.ical.calendar.Ics.event;
import static io.github.kthoms.operaton.connector.ical.calendar.Ics.lines;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Reading calendars: the fields of an event, the kinds of date, escaping, hostile input and its limits. */
class ParseTest {

    private static final IcalService SERVICE = IcalService.withDefaults();
    private static final ZoneId UTC = ZoneOffset.UTC;

    private static IcalService.ParseResult parse(String calendar) {
        return SERVICE.parse(bytes(calendar), UTC);
    }

    @Test
    void readsTheFieldsOfAnInvitationInTheZoneOfTheReader() {
        String ics = Ics.withMethod(
                "REQUEST",
                lines(
                        Ics.BERLIN,
                        event(
                                "kickoff@example.com",
                                "DTSTART;TZID=Europe/Berlin:20260302T090000",
                                "DTEND;TZID=Europe/Berlin:20260302T103000",
                                "SUMMARY:Kick-off\\, phase 2",
                                "DESCRIPTION:Line one\\nLine two\\; with a semicolon",
                                "LOCATION:Room 1",
                                "STATUS:CONFIRMED",
                                "SEQUENCE:3",
                                "ORGANIZER;CN=Bob Boss:mailto:bob@example.com",
                                "ATTENDEE;ROLE=REQ-PARTICIPANT;PARTSTAT=NEEDS-ACTION;RSVP=TRUE;CN=Al:mailto:al@example.com",
                                "ATTENDEE;ROLE=OPT-PARTICIPANT:mailto:cy@example.com")));

        IcalService.ParseResult result = SERVICE.parse(bytes(ics), ZoneId.of("Europe/Berlin"));

        assertThat(result.method()).isEqualTo("REQUEST");
        assertThat(result.events()).hasSize(1);
        Map<String, Object> event = result.events().get(0);
        assertThat(event)
                .containsEntry("uid", "kickoff@example.com")
                .containsEntry("summary", "Kick-off, phase 2")
                .containsEntry("description", "Line one\nLine two; with a semicolon")
                .containsEntry("location", "Room 1")
                .containsEntry("start", "2026-03-02T09:00:00+01:00")
                .containsEntry("end", "2026-03-02T10:30:00+01:00")
                .containsEntry("allDay", false)
                .containsEntry("timeZone", "Europe/Berlin")
                .containsEntry("status", "CONFIRMED")
                .containsEntry("sequence", 3)
                .containsEntry("organizer", "bob@example.com")
                .containsEntry("organizerName", "Bob Boss")
                .containsEntry("recurring", false);
        assertThat(event).doesNotContainKeys("recurrence", "recurrenceId", "transparency");
        assertThat(event.get("attendees"))
                .isEqualTo(List.of(
                        Map.of(
                                "email", "al@example.com",
                                "name", "Al",
                                "role", "REQ-PARTICIPANT",
                                "status", "NEEDS-ACTION",
                                "rsvp", true),
                        Map.of("email", "cy@example.com", "role", "OPT-PARTICIPANT")));
    }

    @Test
    void theSameEventIsRenderedInUtcByDefault() {
        String ics = calendar(lines(
                Ics.BERLIN,
                event("e1", "DTSTART;TZID=Europe/Berlin:20260702T090000", "DTEND;TZID=Europe/Berlin:20260702T100000")));

        Map<String, Object> event = parse(ics).events().get(0);

        assertThat(event).containsEntry("start", "2026-07-02T07:00:00Z").containsEntry("end", "2026-07-02T08:00:00Z");
    }

    @Test
    void readsUtcAllDayAndFloatingEventsAndDerivesTheEnd() {
        String ics = calendar(lines(
                event("utc", "DTSTART:20260306T100000Z", "DURATION:PT90M"),
                event("allday", "DTSTART;VALUE=DATE:20260305", "SUMMARY:Holiday"),
                event("range", "DTSTART;VALUE=DATE:20260305", "DTEND;VALUE=DATE:20260308"),
                event("floating", "DTSTART:20260306T100000", "DTEND:20260306T110000"),
                event("instant", "DTSTART:20260306T100000Z")));

        List<Map<String, Object>> events =
                SERVICE.parse(bytes(ics), ZoneId.of("Europe/Berlin")).events();

        assertThat(events.get(0))
                .containsEntry("start", "2026-03-06T11:00:00+01:00")
                .containsEntry("end", "2026-03-06T12:30:00+01:00")
                .containsEntry("timeZone", "UTC");
        assertThat(events.get(1))
                .containsEntry("start", "2026-03-05")
                .containsEntry("end", "2026-03-06")
                .containsEntry("allDay", true);
        assertThat(events.get(2)).containsEntry("start", "2026-03-05").containsEntry("end", "2026-03-08");
        // a time without zone is read in the zone of the reader
        assertThat(events.get(3))
                .containsEntry("start", "2026-03-06T10:00:00+01:00")
                .containsEntry("end", "2026-03-06T11:00:00+01:00")
                .doesNotContainKey("timeZone");
        // no DTEND and no DURATION: an event of no length
        assertThat(events.get(4))
                .containsEntry("start", "2026-03-06T11:00:00+01:00")
                .containsEntry("end", "2026-03-06T11:00:00+01:00");
    }

    @Test
    void reportsRecurrenceAndTransparencyAndTheExceptionOfASeries() {
        String ics = calendar(lines(
                event(
                        "series",
                        "DTSTART:20260302T090000Z",
                        "DTEND:20260302T100000Z",
                        "RRULE:FREQ=DAILY;COUNT=5",
                        "TRANSP:TRANSPARENT"),
                event("series", "DTSTART:20260304T150000Z", "DTEND:20260304T160000Z", "RECURRENCE-ID:20260304T090000Z"),
                event("dates", "DTSTART:20260302T090000Z", "DTEND:20260302T100000Z", "RDATE:20260310T090000Z")));

        List<Map<String, Object>> events = parse(ics).events();

        assertThat(events.get(0))
                .containsEntry("recurrence", "FREQ=DAILY;COUNT=5")
                .containsEntry("recurring", true)
                .containsEntry("transparency", "TRANSPARENT");
        assertThat(events.get(1))
                .containsEntry("recurring", true)
                .containsEntry("recurrenceId", "2026-03-04T09:00:00Z");
        assertThat(events.get(2)).containsEntry("recurring", true).doesNotContainKey("recurrence");
    }

    @Test
    void anEmptyCalendarHasNoEventsAndNoMethod() {
        IcalService.ParseResult result = parse(calendar());

        assertThat(result.events()).isEmpty();
        assertThat(result.method()).isNull();
    }

    @Test
    void aByteOrderMarkAndFoldedLinesAreAccepted() {
        String folded =
                "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//T//T//EN\r\nBEGIN:VEVENT\r\nUID:f1\r\nDTSTAMP:20260101T000000Z\r\n"
                        + "DTSTART:20260306T100000Z\r\nSUMMARY:A very long\r\n  summary that was folded\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n";
        byte[] withBom = ("\uFEFF" + folded).getBytes(StandardCharsets.UTF_8);

        Map<String, Object> event = SERVICE.parse(withBom, UTC).events().get(0);

        assertThat(event).containsEntry("summary", "A very long summary that was folded");
    }

    @Test
    void nonAsciiTextSurvives() {
        String ics = calendar(
                lines(event("u1", "DTSTART:20260306T100000Z", "SUMMARY:Pr\u00fcfung \u2013 \u00dcbersicht \u2603")));

        assertThat(parse(ics).events().get(0)).containsEntry("summary", "Pr\u00fcfung \u2013 \u00dcbersicht \u2603");
    }

    @Test
    void aTextThatIsNoCalendarFailsWithoutQuotingIt() {
        assertThatThrownBy(() -> SERVICE.parse(bytes("this is my secret password, not a calendar"), UTC))
                .isInstanceOf(IcalOperationException.class)
                .hasMessageContaining("is not a valid iCalendar (RFC 5545) text")
                .hasMessageNotContaining("secret");
    }

    @Test
    void aBrokenEventFailsWithoutQuotingTheContent() {
        String ics = "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//T//T//EN\r\nBEGIN:VEVENT\r\nUID:u1\r\n"
                + "DTSTART:not-a-date-hunter2\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n";

        assertThatThrownBy(() -> SERVICE.parse(bytes(ics), UTC))
                .isInstanceOf(IcalOperationException.class)
                .hasMessageNotContaining("hunter2")
                .satisfies(e -> assertThat(e.getCause()).isInstanceOf(IcalOperationException.LibraryFailure.class))
                .satisfies(e -> assertThat(e.getCause().getMessage()).doesNotContain("hunter2"));
    }

    @Test
    void anEventWithoutUidOrStartFailsNamingTheProblem() {
        String noUid = calendar("BEGIN:VEVENT", "DTSTAMP:20260101T000000Z", "DTSTART:20260306T100000Z", "END:VEVENT");
        String noStart = calendar(event("lonely"));

        assertThatThrownBy(() -> parse(noUid)).hasMessageContaining("An event of the calendar has no UID");
        assertThatThrownBy(() -> parse(noStart)).hasMessageContaining("The event 'lonely' has no DTSTART");
    }

    @Test
    void aCalendarWithMoreEventsThanTheLimitIsRefusedAtTheBoundary() {
        Settings settings = withMaxEvents(2);
        IcalService limited = new IcalService(settings);
        String two = calendar(lines(event("a", "DTSTART:20260306T100000Z"), event("b", "DTSTART:20260306T100000Z")));
        String three = calendar(lines(
                event("a", "DTSTART:20260306T100000Z"),
                event("b", "DTSTART:20260306T100000Z"),
                event("c", "DTSTART:20260306T100000Z")));

        assertThat(limited.parse(bytes(two), UTC).events()).hasSize(2);
        assertThatThrownBy(() -> limited.parse(bytes(three), UTC))
                .hasMessageContaining("more than 2 events (maxEvents)");
    }

    @Test
    void aCalendarLargerThanTheLimitIsRefusedAtTheBoundary() {
        String ics = calendar(lines(event("a", "DTSTART:20260306T100000Z")));
        int size = bytes(ics).length;
        IcalService exact = new IcalService(withMaxBytes(size));
        IcalService oneShort = new IcalService(withMaxBytes(size - 1));

        assertThat(exact.parse(bytes(ics), UTC).events()).hasSize(1);
        assertThatThrownBy(() -> oneShort.parse(bytes(ics), UTC))
                .hasMessageContaining("larger than the limit of " + (size - 1) + " bytes (maxDocumentBytes)");
    }

    private static String nested(int levels) {
        StringBuilder text = new StringBuilder("BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//T//T//EN\r\n");
        for (int i = 0; i < levels - 1; i++) {
            text.append("BEGIN:X-A\r\n");
        }
        for (int i = 0; i < levels - 1; i++) {
            text.append("END:X-A\r\n");
        }
        return text.append("END:VCALENDAR\r\n").toString();
    }

    @Test
    void nestingBeyondSixtyFourLevelsIsRefusedWithoutAStackOverflow() {
        // iCal4j itself refuses more than 12 nested components ("Components nested too deep"); the connector's own
        // limit of 64 is checked first, so it names the cause for deeper input and holds whatever the parser does
        assertThat(parse(nested(12)).events()).isEmpty();
        assertThatThrownBy(() -> parse(nested(64)))
                .isInstanceOf(IcalOperationException.class)
                .hasMessageNotContaining("nests components deeper");
        assertThatThrownBy(() -> parse(nested(65)))
                .isInstanceOf(IcalOperationException.class)
                .hasMessage("The calendar nests components deeper than 64 levels");
        // lower-case lines count, and the scan does not need the closing lines
        String hostile = "BEGIN:VCALENDAR\r\n" + "begin:X-A\r\n".repeat(200_000);
        assertThatThrownBy(() -> parse(hostile))
                .isInstanceOf(IcalOperationException.class)
                .hasMessage("The calendar nests components deeper than 64 levels");
        String closed = nested(200_000);
        assertThatThrownBy(() -> parse(closed))
                .isInstanceOf(IcalOperationException.class)
                .hasMessage("The calendar nests components deeper than 64 levels");
    }

    @Test
    void anRsvpThatIsNeitherTrueNorFalseFailsNamingTheEvent() {
        String yes = calendar(
                lines(event("rsvp@example.com", "DTSTART:20260306T100000Z", "ATTENDEE;RSVP=yes:mailto:a@example.com")));
        String upper = calendar(lines(
                event("rsvp2@example.com", "DTSTART:20260306T100000Z", "ATTENDEE;RSVP=true:mailto:a@example.com")));

        assertThatThrownBy(() -> parse(yes))
                .isInstanceOf(IcalOperationException.class)
                .hasMessageContaining("RSVP")
                .hasMessageContaining("rsvp@example.com");
        assertThat(parse(upper).events().get(0).get("attendees").toString()).contains("rsvp=true");
    }

    @Test
    void aTimeZoneWithoutADefinitionFailsNamingTheEventButNotTheZoneValue() {
        String ics = calendar(lines(event("nozone@example.com", "DTSTART;TZID=Mars/Secret-Olympus:20260302T090000")));

        assertThatThrownBy(() -> parse(ics))
                .isInstanceOf(IcalOperationException.class)
                .hasMessageContaining("nozone@example.com")
                .hasMessageContaining("DTSTART")
                .hasMessageContaining("VTIMEZONE")
                .satisfies(e -> assertThat(e.toString()).doesNotContain("Secret-Olympus"));
    }

    @Test
    void aTimeZoneWithoutADefinitionInDtEndOrRecurrenceIdFailsNamingTheEvent() {
        String zone = "Mars/Secret-Olympus";
        String known = "DTSTART;TZID=Europe/Berlin:20260302T090000";
        String dtEnd = Ics.calendar(
                lines(Ics.BERLIN, event("endzone@example.com", known, "DTEND;TZID=" + zone + ":20260302T100000")));
        String recurrenceId = Ics.calendar(lines(
                Ics.BERLIN, event("recurzone@example.com", known, "RECURRENCE-ID;TZID=" + zone + ":20260302T090000")));

        assertThatThrownBy(() -> parse(dtEnd))
                .isInstanceOf(IcalOperationException.class)
                .hasMessageContaining("endzone@example.com")
                .hasMessageContaining("DTEND")
                .satisfies(e -> assertThat(e.toString()).doesNotContain("Secret-Olympus"));
        assertThatThrownBy(() -> parse(recurrenceId))
                .isInstanceOf(IcalOperationException.class)
                .hasMessageContaining("recurzone@example.com")
                .hasMessageContaining("RECURRENCE-ID")
                .satisfies(e -> assertThat(e.toString()).doesNotContain("Secret-Olympus"));
    }

    @Test
    void aSequenceThatIsNoIntegerFailsWithoutTheValueInTheStackTrace() {
        String ics = calendar(lines(event("seq@example.com", "DTSTART:20260306T100000Z", "SEQUENCE:marker-hunter2")));

        assertThatThrownBy(() -> parse(ics))
                .isInstanceOf(IcalOperationException.class)
                .satisfies(e -> assertThat(e.getCause()).isInstanceOf(IcalOperationException.LibraryFailure.class))
                .satisfies(e -> assertThat(org.apache.commons.lang3.exception.ExceptionUtils.getStackTrace(e))
                        .doesNotContain("hunter2"));
    }

    @Test
    void aDurationThatOverflowsTheStartFailsWithoutAnythingButTheClassOfTheCause() {
        String ics = calendar(lines(event("dur@example.com", "DTSTART:99991231T000000Z", "DURATION:P999999999W")));

        assertThatThrownBy(() -> parse(ics))
                .isInstanceOf(IcalOperationException.class)
                .satisfies(e -> assertThat(e.getCause()).isInstanceOf(IcalOperationException.LibraryFailure.class));
    }

    private static Settings withMaxEvents(int maxEvents) {
        Settings d = Settings.defaults();
        return new Settings(
                d.maxDocumentBytes(),
                maxEvents,
                d.maxOccurrences(),
                d.maxWindowDays(),
                d.connectTimeout(),
                d.requestTimeout(),
                d.allowedHosts(),
                d.allowInsecureHttp(),
                d.stringVariableLimit(),
                d.prodId());
    }

    private static Settings withMaxBytes(long maxBytes) {
        Settings d = Settings.defaults();
        return new Settings(
                maxBytes,
                d.maxEvents(),
                d.maxOccurrences(),
                d.maxWindowDays(),
                d.connectTimeout(),
                d.requestTimeout(),
                d.allowedHosts(),
                d.allowInsecureHttp(),
                d.stringVariableLimit(),
                d.prodId());
    }
}
