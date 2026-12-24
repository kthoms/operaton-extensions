/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.calendar;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.ical.calendar.IcalService.AttendeeInput;
import io.github.kthoms.operaton.connector.ical.calendar.IcalService.CreateRequest;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Creating events: what is written, and that it reads back as what was put in. */
class CreateTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-01-15T10:00:00Z"), ZoneOffset.UTC);
    private static final IcalService SERVICE = new IcalService(Settings.defaults(), CLOCK);
    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    private static CreateRequest timed(
            String method, String uid, Integer sequence, List<AttendeeInput> attendees, String organizerOrNull) {
        // a published event has an ORGANIZER (RFC 5546, section 3.2.1)
        String organizer = organizerOrNull == null && (method == null || method.equalsIgnoreCase("PUBLISH"))
                ? "host@example.com"
                : organizerOrNull;
        return new CreateRequest(
                "Kick-off, phase 2; \"quoted\"",
                LocalDateTime.of(2026, 3, 2, 9, 0),
                LocalDateTime.of(2026, 3, 2, 10, 30),
                null,
                BERLIN,
                "Room 1",
                "Line one\r\nLine two",
                uid,
                sequence,
                null,
                method,
                organizer,
                organizer == null ? null : "Bob Boss",
                attendees,
                null,
                null);
    }

    private static CreateRequest simple(Object start, Object end, Duration duration, ZoneId zone) {
        return new CreateRequest(
                "Meeting",
                (java.time.temporal.Temporal) start,
                (java.time.temporal.Temporal) end,
                duration,
                zone,
                null,
                null,
                "fixed@example.com",
                null,
                null,
                null,
                "host@example.com",
                null,
                null,
                null,
                null);
    }

    private static String text(IcalService.Document document) {
        return new String(document.bytes(), StandardCharsets.UTF_8);
    }

    @Test
    void writesAPublishedEventWithATimeZoneAndItsDefinition() {
        IcalService.Document document = SERVICE.create(timed(null, "kickoff@example.com", null, null, null));

        String ics = text(document);
        assertThat(document.method()).isEqualTo("PUBLISH");
        assertThat(document.uid()).isEqualTo("kickoff@example.com");
        assertThat(ics)
                .startsWith("BEGIN:VCALENDAR\r\n")
                .contains("VERSION:2.0\r\n")
                .contains("PRODID:-//Operaton Extensions//iCalendar connector//EN\r\n")
                .contains("METHOD:PUBLISH\r\n")
                .contains("BEGIN:VTIMEZONE\r\n")
                .contains("TZID:Europe/Berlin\r\n")
                .contains("DTSTAMP:20260115T100000Z\r\n")
                .contains("DTSTART;TZID=Europe/Berlin:20260302T090000\r\n")
                .contains("DTEND;TZID=Europe/Berlin:20260302T103000\r\n")
                .contains("UID:kickoff@example.com\r\n")
                .contains("SEQUENCE:0\r\n")
                .contains("LOCATION:Room 1\r\n")
                .contains("SUMMARY:Kick-off\\, phase 2\\; \"quoted\"\r\n")
                .contains("DESCRIPTION:Line one\\nLine two\r\n")
                .endsWith("END:VEVENT\r\nEND:VCALENDAR\r\n");
        assertThat(ics).doesNotContain("ATTENDEE");
    }

    @Test
    void whatIsWrittenReadsBackAsWhatWasPutIn() {
        IcalService.Document document =
                SERVICE.create(timed(null, "kickoff@example.com", null, null, "bob@example.com"));

        Map<String, Object> event =
                SERVICE.parse(document.bytes(), BERLIN).events().get(0);

        assertThat(event)
                .containsEntry("uid", "kickoff@example.com")
                .containsEntry("summary", "Kick-off, phase 2; \"quoted\"")
                .containsEntry("description", "Line one\nLine two")
                .containsEntry("start", "2026-03-02T09:00:00+01:00")
                .containsEntry("end", "2026-03-02T10:30:00+01:00")
                .containsEntry("organizer", "bob@example.com")
                .containsEntry("organizerName", "Bob Boss");
    }

    @Test
    void writesAnInvitationWithAttendeesThatAskForAnAnswer() {
        List<AttendeeInput> attendees = List.of(
                new AttendeeInput("al@example.com", "Al", null, null),
                new AttendeeInput("mailto:cy@example.com", null, "opt-participant", false));

        IcalService.Document document = SERVICE.create(timed("request", null, 1, attendees, "bob@example.com"));

        String ics = text(document);
        assertThat(document.method()).isEqualTo("REQUEST");
        assertThat(document.uid()).endsWith("@operaton");
        assertThat(ics)
                .contains("METHOD:REQUEST\r\n")
                .contains("SEQUENCE:1\r\n")
                .contains("ORGANIZER;CN=Bob Boss:mailto:bob@example.com")
                .contains("mailto:al@example.com")
                .contains("mailto:cy@example.com");
        Map<String, Object> event =
                SERVICE.parse(document.bytes(), BERLIN).events().get(0);
        assertThat(event.get("attendees"))
                .isEqualTo(List.of(
                        Map.of(
                                "email", "al@example.com",
                                "name", "Al",
                                "role", "REQ-PARTICIPANT",
                                "status", "NEEDS-ACTION",
                                "rsvp", true),
                        Map.of(
                                "email", "cy@example.com",
                                "role", "OPT-PARTICIPANT",
                                "status", "NEEDS-ACTION",
                                "rsvp", false)));
    }

    @Test
    void aCancellationNamesTheEventAndIsCancelled() {
        IcalService.Document document = SERVICE.create(timed(
                "CANCEL",
                "kickoff@example.com",
                2,
                List.of(new AttendeeInput("al@example.com", null, null, null)),
                "bob@example.com"));

        String ics = text(document);
        assertThat(ics)
                .contains("METHOD:CANCEL\r\n")
                .contains("STATUS:CANCELLED\r\n")
                .contains("SEQUENCE:2\r\n");
        Map<String, Object> event =
                SERVICE.parse(document.bytes(), BERLIN).events().get(0);
        assertThat(event).containsEntry("status", "CANCELLED").containsEntry("uid", "kickoff@example.com");
    }

    @Test
    void aCancellationNeedsUidSequenceOrganizerAndAttendees() {
        List<AttendeeInput> al = List.of(new AttendeeInput("al@example.com", null, null, null));

        assertThatThrownBy(() -> SERVICE.create(timed("CANCEL", null, 1, al, "bob@example.com")))
                .hasMessageContaining("'uid' is required for the method CANCEL");
        assertThatThrownBy(() -> SERVICE.create(timed("CANCEL", "u@x", null, al, "bob@example.com")))
                .hasMessageContaining("'sequence' is required for the method CANCEL");
        assertThatThrownBy(() -> SERVICE.create(timed("CANCEL", "u@x", 1, null, "bob@example.com")))
                .hasMessageContaining("needs the parameters 'organizer' and 'attendees'");
        assertThatThrownBy(() -> SERVICE.create(timed("REQUEST", "u@x", 0, al, null)))
                .hasMessageContaining("needs the parameters 'organizer' and 'attendees'");
    }

    @Test
    void aPublicationCarriesNoAttendees() {
        List<AttendeeInput> al = List.of(new AttendeeInput("al@example.com", null, null, null));

        assertThatThrownBy(() -> SERVICE.create(timed("PUBLISH", "u@x", 0, al, "bob@example.com")))
                .hasMessageContaining("PUBLISH carries no attendees");
    }

    @Test
    void anUnknownMethodIsRefused() {
        assertThatThrownBy(() -> SERVICE.create(timed("REPLY", "u@x", 0, null, null)))
                .hasMessageContaining("'method' must be PUBLISH, REQUEST or CANCEL");
    }

    @Test
    void anAllDayEventHasAnExclusiveEndAndDefaultsToOneDay() {
        IcalService.Document oneDay = SERVICE.create(simple(LocalDate.of(2026, 3, 5), null, null, null));
        IcalService.Document threeDays =
                SERVICE.create(simple(LocalDate.of(2026, 3, 5), null, Duration.ofDays(3), null));
        IcalService.Document untilEnd =
                SERVICE.create(simple(LocalDate.of(2026, 3, 5), LocalDate.of(2026, 3, 7), null, null));

        assertThat(text(oneDay)).contains("DTSTART;VALUE=DATE:20260305").contains("DTEND;VALUE=DATE:20260306");
        assertThat(text(threeDays)).contains("DTEND;VALUE=DATE:20260308");
        assertThat(text(untilEnd)).contains("DTEND;VALUE=DATE:20260307");
        assertThat(SERVICE.parse(threeDays.bytes(), ZoneOffset.UTC).events().get(0))
                .containsEntry("allDay", true)
                .containsEntry("start", "2026-03-05")
                .containsEntry("end", "2026-03-08");
    }

    @Test
    void anAllDayEventRefusesATimeZoneADateTimeEndAndAnEndBeforeTheStart() {
        assertThatThrownBy(() -> SERVICE.create(simple(LocalDate.of(2026, 3, 5), null, null, BERLIN)))
                .hasMessageContaining("'timeZone' does not apply to an all-day event");
        assertThatThrownBy(() -> SERVICE.create(
                        simple(LocalDate.of(2026, 3, 5), LocalDateTime.of(2026, 3, 6, 1, 0), null, null)))
                .hasMessageContaining("'end' must be a date");
        assertThatThrownBy(() -> SERVICE.create(simple(LocalDate.of(2026, 3, 5), LocalDate.of(2026, 3, 5), null, null)))
                .hasMessageContaining("must be after its start");
        assertThatThrownBy(() -> SERVICE.create(simple(LocalDate.of(2026, 3, 5), null, Duration.ofHours(5), null)))
                .hasMessageContaining("whole number of days");
    }

    @Test
    void aTimedEventInUtcIsWrittenWithZAndNoTimeZoneBlock() {
        IcalService.Document document = SERVICE.create(simple(
                OffsetDateTime.of(2026, 3, 2, 9, 0, 0, 0, ZoneOffset.ofHours(1)), null, Duration.ofMinutes(45), null));

        assertThat(text(document))
                .contains("DTSTART:20260302T080000Z")
                .contains("DTEND:20260302T084500Z")
                .doesNotContain("VTIMEZONE");
    }

    @Test
    void theTimeZoneDefinitionCarriesNoDownloadUrlAndNoModificationDate() {
        String ics = text(SERVICE.create(timed(null, "u@x", 0, null, null)));

        assertThat(ics).contains("BEGIN:VTIMEZONE").doesNotContain("TZURL").doesNotContain("LAST-MODIFIED");
    }

    @Test
    void anInstantWithATimeZoneIsConvertedIntoTheZone() {
        IcalService.Document document = SERVICE.create(
                simple(ZonedDateTime.of(2026, 7, 2, 7, 0, 0, 0, ZoneOffset.UTC), null, Duration.ofHours(1), BERLIN));

        assertThat(text(document)).contains("DTSTART;TZID=Europe/Berlin:20260702T090000");
    }

    @Test
    void timeErrorsAreExplained() {
        assertThatThrownBy(() ->
                        SERVICE.create(simple(LocalDateTime.of(2026, 3, 2, 9, 0), null, Duration.ofHours(1), null)))
                .hasMessageContaining("has no offset: set 'timeZone'");
        assertThatThrownBy(() -> SERVICE.create(
                        simple(OffsetDateTime.of(2026, 3, 2, 9, 0, 0, 0, ZoneOffset.UTC), null, null, null)))
                .hasMessageContaining("Give 'end' or 'duration'");
        assertThatThrownBy(() -> SERVICE.create(simple(
                        OffsetDateTime.of(2026, 3, 2, 9, 0, 0, 0, ZoneOffset.UTC),
                        OffsetDateTime.of(2026, 3, 2, 10, 0, 0, 0, ZoneOffset.UTC),
                        Duration.ofHours(1),
                        null)))
                .hasMessageContaining("'end' or 'duration', not both");
        assertThatThrownBy(() -> SERVICE.create(simple(
                        OffsetDateTime.of(2026, 3, 2, 9, 0, 0, 0, ZoneOffset.UTC),
                        OffsetDateTime.of(2026, 3, 2, 9, 0, 0, 0, ZoneOffset.UTC),
                        null,
                        null)))
                .hasMessageContaining("end of the event must be after its start");
        assertThatThrownBy(() -> SERVICE.create(simple(
                        OffsetDateTime.of(2026, 3, 2, 9, 0, 0, 0, ZoneOffset.UTC), null, Duration.ofHours(-1), null)))
                .hasMessageContaining("positive ISO-8601 duration");
        assertThatThrownBy(() -> SERVICE.create(simple(
                        OffsetDateTime.of(2026, 3, 2, 9, 0, 0, 0, ZoneOffset.UTC),
                        null,
                        Duration.ofHours(1),
                        ZoneOffset.ofHours(2))))
                .hasMessageContaining("must be a region such as Europe/Berlin");
    }

    @Test
    void aRecurringEventWithExceptionDatesExpandsWithoutTheExceptions() {
        CreateRequest request = new CreateRequest(
                "Stand-up",
                LocalDateTime.of(2026, 3, 2, 9, 0),
                null,
                Duration.ofMinutes(15),
                BERLIN,
                null,
                null,
                "standup@example.com",
                null,
                null,
                null,
                "host@example.com",
                null,
                null,
                "FREQ=DAILY;COUNT=5",
                List.of(LocalDateTime.of(2026, 3, 4, 9, 0)));

        IcalService.Document document = SERVICE.create(request);

        assertThat(text(document))
                .contains("RRULE:FREQ=DAILY;COUNT=5")
                .contains("EXDATE;TZID=Europe/Berlin:20260304T090000");
        List<Map<String, Object>> occurrences = SERVICE.expand(
                document.bytes(), Instant.parse("2026-03-01T00:00:00Z"), Instant.parse("2026-03-31T00:00:00Z"), BERLIN);
        assertThat(occurrences)
                .extracting(o -> o.get("start"))
                .containsExactly(
                        "2026-03-02T09:00:00+01:00",
                        "2026-03-03T09:00:00+01:00",
                        "2026-03-05T09:00:00+01:00",
                        "2026-03-06T09:00:00+01:00");
    }

    @Test
    void exceptionDatesNeedARecurrenceAndABadRuleIsRefused() {
        CreateRequest noRule = new CreateRequest(
                "x",
                LocalDateTime.of(2026, 3, 2, 9, 0),
                null,
                Duration.ofHours(1),
                BERLIN,
                null,
                null,
                "u@x",
                null,
                null,
                null,
                "host@example.com",
                null,
                null,
                null,
                List.of(LocalDateTime.of(2026, 3, 4, 9, 0)));
        CreateRequest badRule = new CreateRequest(
                "x",
                LocalDateTime.of(2026, 3, 2, 9, 0),
                null,
                Duration.ofHours(1),
                BERLIN,
                null,
                null,
                "u@x",
                null,
                null,
                null,
                "host@example.com",
                null,
                null,
                "FREQ=SOMETIMES",
                null);

        assertThatThrownBy(() -> SERVICE.create(noRule)).hasMessageContaining("'exceptionDates' needs 'recurrence'");
        assertThatThrownBy(() -> SERVICE.create(badRule)).hasMessageContaining("is not a valid recurrence rule");
    }

    @Test
    void textFieldsCannotInjectContentLines() {
        String attack = "Hello\r\nATTENDEE:mailto:evil@example.com";
        CreateRequest injectedSummary = new CreateRequest(
                attack,
                LocalDateTime.of(2026, 3, 2, 9, 0),
                null,
                Duration.ofHours(1),
                BERLIN,
                null,
                null,
                "u@x",
                null,
                null,
                null,
                "host@example.com",
                null,
                null,
                null,
                null);
        CreateRequest injectedLocation = new CreateRequest(
                "ok",
                LocalDateTime.of(2026, 3, 2, 9, 0),
                null,
                Duration.ofHours(1),
                BERLIN,
                attack,
                null,
                "u@x",
                null,
                null,
                null,
                "host@example.com",
                null,
                null,
                null,
                null);
        CreateRequest injectedDescription = new CreateRequest(
                "ok",
                LocalDateTime.of(2026, 3, 2, 9, 0),
                null,
                Duration.ofHours(1),
                BERLIN,
                null,
                attack,
                "u@x",
                null,
                null,
                null,
                "host@example.com",
                null,
                null,
                null,
                null);
        CreateRequest injectedUid = new CreateRequest(
                "ok",
                LocalDateTime.of(2026, 3, 2, 9, 0),
                null,
                Duration.ofHours(1),
                BERLIN,
                null,
                null,
                "a\r\nB:c",
                null,
                null,
                null,
                "host@example.com",
                null,
                null,
                null,
                null);

        assertThatThrownBy(() -> SERVICE.create(injectedSummary)).hasMessageContaining("'summary'");
        assertThatThrownBy(() -> SERVICE.create(injectedUid)).hasMessageContaining("'uid'");
        // a line break in a description or location is content, and is escaped: no new line, no new property
        for (CreateRequest request : List.of(injectedLocation, injectedDescription)) {
            String ics = text(SERVICE.create(request));
            assertThat(ics).doesNotContain("\r\nATTENDEE");
            assertThat(SERVICE.parse(ics.getBytes(StandardCharsets.UTF_8), BERLIN)
                            .events()
                            .get(0))
                    .containsEntry("attendees", List.of());
        }
    }

    @Test
    void namesAndAddressesCannotInjectParameters() {
        CreateRequest badName = timed(
                "REQUEST",
                "u@x",
                0,
                List.of(new AttendeeInput("al@example.com", "Al\";ROLE=CHAIR", null, null)),
                "bob@example.com");
        CreateRequest badMail = timed(
                "REQUEST",
                "u@x",
                0,
                List.of(new AttendeeInput("al@example.com>\r\nX:y", null, null, null)),
                "bob@example.com");
        CreateRequest badRole = timed(
                "REQUEST",
                "u@x",
                0,
                List.of(new AttendeeInput("al@example.com", null, "BOSS", null)),
                "bob@example.com");

        assertThatThrownBy(() -> SERVICE.create(badName)).hasMessageContaining("without quotes or control characters");
        assertThatThrownBy(() -> SERVICE.create(badMail)).hasMessageContaining("not an e-mail address");
        assertThatThrownBy(() -> SERVICE.create(badRole)).hasMessageContaining("role of an attendee must be");
    }

    @Test
    void theDocumentSizeIsLimited() {
        Settings d = Settings.defaults();
        IcalService tiny = new IcalService(
                new Settings(
                        200,
                        d.maxEvents(),
                        d.maxOccurrences(),
                        d.maxWindowDays(),
                        d.connectTimeout(),
                        d.requestTimeout(),
                        d.allowedHosts(),
                        d.allowInsecureHttp(),
                        d.stringVariableLimit(),
                        d.prodId()),
                CLOCK);

        assertThatThrownBy(() -> tiny.create(timed(null, "u@x", 0, null, null)))
                .hasMessageContaining("larger than the limit of 200 bytes (maxDocumentBytes)");
    }

    @Test
    void anAddressWithControlCharactersOrCharactersInvalidInAMailtoUriIsRefusedWithoutEchoingIt() {
        for (String address : List.of(
                "a\u0001b@example.com",
                "a|b@example.com",
                "a{b@example.com",
                "a^b@example.com",
                "a`b@example.com",
                "a%zzb@example.com",
                "al@example.com?cc=evil@example.com",
                "al@exa mple.com",
                "al@exämple.com",
                "al@example.com#x",
                "al@-example.com",
                "al@example..com",
                "@example.com",
                "al@")) {
            CreateRequest attendee = timed(
                    "REQUEST", "u@x", 0, List.of(new AttendeeInput(address, null, null, null)), "bob@example.com");
            CreateRequest organizer =
                    timed("REQUEST", "u@x", 0, List.of(new AttendeeInput("al@example.com", null, null, null)), address);

            for (CreateRequest request : List.of(attendee, organizer)) {
                assertThatThrownBy(() -> SERVICE.create(request))
                        .as(address)
                        .isInstanceOf(IcalOperationException.class)
                        .hasMessageContaining("not an e-mail address")
                        .satisfies(e -> assertThat(org.apache.commons.lang3.exception.ExceptionUtils.getStackTrace(e))
                                .doesNotContain("a|b")
                                .doesNotContain("evil@example.com")
                                .doesNotContain("exa mple"));
            }
        }
        assertThatThrownBy(() -> SERVICE.create(timed(
                        "REQUEST",
                        "u@x",
                        0,
                        List.of(new AttendeeInput("a|b@example.com", null, null, null)),
                        "bob@example.com")))
                .isInstanceOf(IcalOperationException.class)
                .isNotInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void ordinaryAddressesStillPass() {
        String ics = text(SERVICE.create(timed(
                "REQUEST",
                "u@x",
                0,
                List.of(
                        new AttendeeInput("first.last+tag@sub.example.com", null, null, null),
                        new AttendeeInput("o'brien_1@example-corp.de", null, null, null)),
                "bob@example.com")));

        assertThat(ics).contains("mailto:first.last+tag@sub.example.com").contains("mailto:o'brien_1@example-corp.de");
    }

    @Test
    void aBlankUidIsRefusedAndAMissingOneIsGenerated() {
        for (String blank : List.of("", " ", "\t")) {
            assertThatThrownBy(() -> SERVICE.create(timed(null, blank, 0, null, null)))
                    .as("uid '%s'", blank)
                    .isInstanceOf(IcalOperationException.class)
                    .hasMessageContaining("'uid' must not be blank");
        }
        IcalService.Document generated = SERVICE.create(timed(null, null, 0, null, null));

        assertThat(generated.uid()).endsWith("@operaton").hasSizeGreaterThan("@operaton".length());
        assertThat(text(generated)).contains("UID:" + generated.uid());
    }

    @Test
    void aPublishedEventNeedsAnOrganizer() {
        CreateRequest withoutOrganizer = new CreateRequest(
                "Open day",
                LocalDate.of(2026, 3, 5),
                null,
                null,
                null,
                null,
                null,
                "u@x",
                null,
                null,
                "PUBLISH",
                null,
                null,
                null,
                null,
                null);
        CreateRequest implicitMethod = new CreateRequest(
                "Open day",
                LocalDate.of(2026, 3, 5),
                null,
                null,
                null,
                null,
                null,
                "u@x",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null);

        assertThatThrownBy(() -> SERVICE.create(withoutOrganizer))
                .hasMessageContaining("PUBLISH needs the parameter 'organizer'")
                .hasMessageContaining("RFC 5546");
        assertThatThrownBy(() -> SERVICE.create(implicitMethod))
                .hasMessageContaining("PUBLISH needs the parameter 'organizer'");
        assertThat(text(SERVICE.create(timed(null, "u@x", 0, null, "bob@example.com"))))
                .contains("METHOD:PUBLISH")
                .contains("ORGANIZER;CN=Bob Boss:mailto:bob@example.com");
    }

    @Test
    void namesWithSemicolonCommaOrColonAreQuotedAndReadBackUnchanged() {
        for (String name : List.of("Boss, Bob; Dr.", "Al: the \"first\"".replace("\"", "'"), "a;b", "a,b", "a:b")) {
            String ics = text(SERVICE.create(timed(
                    "REQUEST",
                    "u@x",
                    0,
                    List.of(new AttendeeInput("al@example.com", name, null, null)),
                    "bob@example.com")));

            assertThat(ics).as(name).contains("CN=\"" + name + "\"");
            assertThat(SERVICE.parse(ics.getBytes(StandardCharsets.UTF_8), ZoneOffset.UTC)
                            .events()
                            .get(0))
                    .as(name)
                    .extracting(e -> ((List<?>) e.get("attendees")).get(0))
                    .extracting(a -> ((Map<?, ?>) a).get("name"))
                    .isEqualTo(name);
        }
    }
}
