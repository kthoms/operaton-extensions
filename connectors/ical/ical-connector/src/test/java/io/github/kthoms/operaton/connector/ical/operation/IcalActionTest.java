/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.operation;

import static io.github.kthoms.operaton.connector.ical.calendar.Ics.calendar;
import static io.github.kthoms.operaton.connector.ical.calendar.Ics.event;
import static io.github.kthoms.operaton.connector.ical.calendar.Ics.lines;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.ical.calendar.IcalOperationException;
import io.github.kthoms.operaton.connector.ical.calendar.IcalService;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.operaton.bpm.engine.variable.value.FileValue;

/** The parameter contract of the operations without an engine: required, unknown, inapplicable and malformed. */
class IcalActionTest {

    private static final IcalService SERVICE = IcalService.withDefaults();
    private static final byte[] ICS = calendar(
                    lines(event("e", "DTSTART:20260302T090000Z", "DTEND:20260302T100000Z", "SUMMARY:Hi")))
            .getBytes(StandardCharsets.UTF_8);

    private static Map<String, Object> params(Object... keyValues) {
        Map<String, Object> map = new HashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            map.put((String) keyValues[i], keyValues[i + 1]);
        }
        return map;
    }

    private static Map<String, Object> run(Map<String, Object> parameters) {
        return IcalAction.execute(SERVICE, parameters, null);
    }

    @Test
    void theOperationIsRequiredAndCaseInsensitiveAndMustBeKnown() {
        assertThatThrownBy(() -> run(params())).hasMessageContaining("'operation' is required");
        assertThatThrownBy(() -> run(params("operation", "READ")))
                .hasMessageContaining(
                        "Unknown operation; known: [CREATE_EVENT, PARSE, EXPAND, FREE_BUSY, FETCH, CALDAV_REPORT]");
        assertThat(run(params("operation", " parse ", "document", ICS))).containsEntry("eventCount", 1);
    }

    @Test
    void anUnknownParameterIsRefusedAndAnInapplicableOneToo() {
        assertThatThrownBy(() -> run(params("operation", "PARSE", "document", ICS, "colour", "red")))
                .hasMessageContaining("Unknown parameter 'colour'");
        assertThatThrownBy(() -> run(params("operation", "PARSE", "document", ICS, "summary", "x")))
                .hasMessageContaining("Parameter 'summary' does not apply to the operation PARSE");
        assertThatThrownBy(() -> run(params("operation", "FETCH", "url", "https://x", "timeZone", "UTC")))
                .hasMessageContaining("Parameter 'timeZone' does not apply to the operation FETCH");
        assertThatThrownBy(() -> run(params(
                        "operation", "CREATE_EVENT", "summary", "x", "start", "2026-03-02", "from", "2026-03-01")))
                .hasMessageContaining("Parameter 'from' does not apply to the operation CREATE_EVENT");
    }

    @Test
    void exactlyOneSourceIsRequired() {
        assertThatThrownBy(() -> run(params("operation", "PARSE")))
                .hasMessageContaining(
                        "Exactly one of ['document', 'documentVariable', 'source', 'url'] is required for PARSE");
        assertThatThrownBy(() -> run(params("operation", "PARSE", "document", ICS, "url", "https://example.com/x.ics")))
                .hasMessageContaining("Exactly one of");
        assertThatThrownBy(() -> run(params("operation", "PARSE", "document", ICS, "source", "team")))
                .hasMessageContaining("Exactly one of");
        assertThatThrownBy(() -> run(params("operation", "PARSE", "documentVariable", "invite")))
                .hasMessageContaining("'documentVariable' needs a process activity");
    }

    @Test
    void aDocumentCanBeBytesATextOrAStream() {
        assertThat(run(params("operation", "PARSE", "document", ICS))).containsEntry("eventCount", 1);
        assertThat(run(params("operation", "PARSE", "document", new String(ICS, StandardCharsets.UTF_8))))
                .containsEntry("eventCount", 1);
        assertThat(run(params("operation", "PARSE", "document", new java.io.ByteArrayInputStream(ICS))))
                .containsEntry("eventCount", 1);
        assertThatThrownBy(() -> run(params("operation", "PARSE", "document", 42)))
                .isInstanceOf(IcalOperationException.class);
    }

    @Test
    void windowParametersAreRequiredForExpandAndFreeBusy() {
        assertThatThrownBy(() -> run(params("operation", "EXPAND", "document", ICS, "to", "2026-04-01")))
                .hasMessageContaining("Parameter 'from' is required for EXPAND");
        assertThatThrownBy(() -> run(params("operation", "FREE_BUSY", "document", ICS, "from", "2026-04-01")))
                .hasMessageContaining("Parameter 'to' is required for FREE_BUSY");
        assertThatThrownBy(() ->
                        run(params("operation", "EXPAND", "document", ICS, "from", "yesterday", "to", "2026-04-01")))
                .hasMessageContaining("is not an ISO-8601 date");
    }

    @Test
    void aDateWindowIsMidnightInTheTimeZone() {
        Map<String, Object> result = run(params(
                "operation",
                "EXPAND",
                "document",
                ICS,
                "from",
                "2026-03-02",
                "to",
                "2026-03-03",
                "timeZone",
                "Europe/Berlin"));

        assertThat(result).containsEntry("occurrenceCount", 1);
        // 09:00Z is 10:00 in Berlin, inside 2026-03-02 local
        assertThat(run(params(
                        "operation",
                        "EXPAND",
                        "document",
                        ICS,
                        "from",
                        "2026-03-02",
                        "to",
                        "2026-03-03",
                        "timeZone",
                        "America/Los_Angeles")))
                .containsEntry("occurrenceCount", 1);
        // the same date window in UTC+14 ends before the event
        assertThat(run(params(
                        "operation",
                        "EXPAND",
                        "document",
                        ICS,
                        "from",
                        "2026-03-03",
                        "to",
                        "2026-03-04",
                        "timeZone",
                        "Pacific/Kiritimati")))
                .containsEntry("occurrenceCount", 0);
    }

    @Test
    void javaDatesAreAcceptedForTheWindow() {
        Date from = Date.from(Instant.parse("2026-03-02T00:00:00Z"));
        Date to = Date.from(Instant.parse("2026-03-03T00:00:00Z"));

        assertThat(run(params("operation", "EXPAND", "document", ICS, "from", from, "to", to)))
                .containsEntry("occurrenceCount", 1);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "minimumFreeDuration|30 minutes|is not an ISO-8601 duration",
                "workdayStart|9am|is not a local time such as 09:00",
                "workdays|MON,FUNDAY|is not a weekday",
                "workdays|MON,,TUE|contains an empty entry"
            })
    void malformedFreeBusyParametersAreExplained(String name, String value, String message) {
        Map<String, Object> parameters = params(
                "operation", "FREE_BUSY", "document", ICS, "from", "2026-03-02", "to", "2026-03-03", name, value);
        parameters.putIfAbsent("workdayStart", "09:00");
        parameters.putIfAbsent("workdayEnd", "17:00");
        parameters.put(name, value);

        assertThatThrownBy(() -> run(parameters)).hasMessageContaining(message);
    }

    @Test
    void workdayParametersGoTogetherAndWorkdaysNeedThem() {
        Map<String, Object> base =
                params("operation", "FREE_BUSY", "document", ICS, "from", "2026-03-02", "to", "2026-03-03");

        assertThatThrownBy(() -> run(withEntry(base, "workdayStart", "09:00")))
                .hasMessageContaining("'workdayStart' and 'workdayEnd' are used together");
        assertThatThrownBy(() -> run(withEntry(base, "workdays", "MON")))
                .hasMessageContaining("'workdays' needs 'workdayStart' and 'workdayEnd'");
    }

    private static Map<String, Object> withEntry(Map<String, Object> base, String key, Object value) {
        Map<String, Object> copy = new HashMap<>(base);
        copy.put(key, value);
        return copy;
    }

    @Test
    void createEventParametersAreValidated() {
        Map<String, Object> base = params(
                "operation", "CREATE_EVENT", "summary", "Hi", "start", "2026-03-02", "organizer", "host@example.com");

        assertThat(run(base)).containsKeys("document", "uid", "method", "size").doesNotContainKey("text");
        assertThat(run(withEntry(base, "includeText", "true"))).containsKey("text");
        assertThatThrownBy(() -> run(params("operation", "CREATE_EVENT", "start", "2026-03-02")))
                .hasMessageContaining("'summary' is required");
        assertThatThrownBy(() -> run(params("operation", "CREATE_EVENT", "summary", "x")))
                .hasMessageContaining("'start' is required for CREATE_EVENT");
        assertThatThrownBy(() -> run(withEntry(base, "status", "MAYBE")))
                .hasMessageContaining("'status' must be CONFIRMED, TENTATIVE or CANCELLED");
        assertThatThrownBy(() -> run(withEntry(base, "duration", "one hour")))
                .hasMessageContaining("is not an ISO-8601 duration");
        assertThatThrownBy(() -> run(withEntry(base, "timeZone", "Mars/Olympus")))
                .hasMessageContaining("is not a time zone id");
        assertThatThrownBy(() -> run(withEntry(base, "fileName", "../x.ics")))
                .hasMessageContaining("file name without a path");
        assertThatThrownBy(() -> run(withEntry(base, "resultVariable", "x")))
                .hasMessageContaining("'resultVariable' needs a process activity");
    }

    @Test
    void aRecurrenceWithALineBreakIsRefusedLikeASummary() {
        Map<String, Object> base = params(
                "operation",
                "CREATE_EVENT",
                "summary",
                "Hi",
                "start",
                "2026-03-02T09:00:00Z",
                "duration",
                "PT1H",
                "organizer",
                "bob@example.com");

        for (String rule : List.of("FREQ=DAILY\r\nATTENDEE:mailto:evil@example.com", "FREQ=DAILY\nX-A:b")) {
            assertThatThrownBy(() -> run(withEntry(base, "recurrence", rule)))
                    .isInstanceOf(IcalOperationException.class)
                    .hasMessageContaining("'recurrence'")
                    .hasMessageContaining("no control characters");
        }
    }

    @Test
    void anAttendeeKeyFromProcessDataIsCutAndCleanedBeforeItIsEchoed() {
        Map<String, Object> base = params(
                "operation",
                "CREATE_EVENT",
                "summary",
                "Hi",
                "start",
                "2026-03-02T09:00:00Z",
                "duration",
                "PT1H",
                "method",
                "REQUEST",
                "organizer",
                "bob@example.com");
        String key = "bad\nkey" + "k".repeat(500);

        assertThatThrownBy(() -> run(withEntry(base, "attendees", List.of(Map.of(key, "x@example.com")))))
                .isInstanceOf(IcalOperationException.class)
                .hasMessageContaining("unknown key 'bad?key")
                .satisfies(e -> assertThat(e.getMessage()).hasSizeLessThan(200).doesNotContain("\n"));
    }

    @Test
    void parameterValuesNeverReachTheStackTraceThroughACause() {
        Map<String, Object> base =
                params("operation", "CREATE_EVENT", "summary", "Hi", "start", "2026-03-02T09:00:00Z");
        List<Map<String, Object>> hostile = List.of(
                withEntry(base, "duration", "PT-marker-hunter2"),
                withEntry(base, "sequence", "marker-hunter2"),
                withEntry(withEntry(base, "duration", "PT1H"), "timeZone", "marker/hunter2"),
                withEntry(withEntry(base, "duration", "PT1H"), "start", "marker-hunter2"),
                params(
                        "operation",
                        "FREE_BUSY",
                        "document",
                        ICS,
                        "from",
                        "2026-03-02T00:00:00Z",
                        "to",
                        "2026-03-03T00:00:00Z",
                        "workdayStart",
                        "marker-hunter2"));

        for (Map<String, Object> parameters : hostile) {
            assertThatThrownBy(() -> run(parameters))
                    .isInstanceOf(IcalOperationException.class)
                    .satisfies(e -> assertThat(org.apache.commons.lang3.exception.ExceptionUtils.getStackTrace(e))
                            .doesNotContain("hunter2"));
        }
    }

    @Test
    void attendeesCanBeAListOfAddressesMapsOrACommaSeparatedString() {
        Map<String, Object> base = params(
                "operation",
                "CREATE_EVENT",
                "summary",
                "Hi",
                "start",
                "2026-03-02T09:00:00Z",
                "duration",
                "PT1H",
                "method",
                "REQUEST",
                "organizer",
                "bob@example.com");

        for (Object attendees : List.of(
                List.of("al@example.com", "cy@example.com"),
                "al@example.com, cy@example.com",
                List.of(
                        Map.of("email", "al@example.com", "name", "Al", "rsvp", "false"),
                        Map.of("email", "cy@example.com")))) {
            Map<String, Object> result = run(withEntry(base, "attendees", attendees));
            FileValue document = (FileValue) result.get("document");
            assertThat(document.getFilename()).isEqualTo("event.ics");
            assertThat(new String((byte[]) readBytes(document), StandardCharsets.UTF_8))
                    .contains("mailto:al@example.com")
                    .contains("mailto:cy@example.com");
        }
        assertThatThrownBy(() -> run(withEntry(base, "attendees", List.of(Map.of("mail", "x@example.com")))))
                .hasMessageContaining("unknown key 'mail'");
        assertThatThrownBy(() -> run(withEntry(base, "attendees", List.of(42))))
                .hasMessageContaining("must be an e-mail address or a map");
        assertThatThrownBy(() -> run(withEntry(base, "attendees", 42)))
                .hasMessageContaining("must be a list or a comma-separated string");
    }

    private static Object readBytes(FileValue value) {
        try (java.io.InputStream in = value.getValue()) {
            return in.readAllBytes();
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void fetchNeedsAUrlOrASourceAndRefusesWhenDownloadsAreOff() {
        assertThatThrownBy(() -> run(params("operation", "FETCH")))
                .hasMessageContaining("Exactly one of ['source', 'url'] is required for FETCH");
        assertThatThrownBy(() -> run(params("operation", "FETCH", "url", "https://x/c.ics", "source", "team")))
                .hasMessageContaining("Exactly one of ['source', 'url']");
        assertThatThrownBy(() -> run(params("operation", "FETCH", "source", "team")))
                .hasMessageContaining("Unknown calendar source 'team'; configured: []");
        assertThatThrownBy(() -> run(params("operation", "FETCH", "url", "https://example.com/c.ics")))
                .hasMessageContaining("Downloads are switched off");
    }

    @Test
    void caldavReportNeedsASourceAndAWindowAndTakesNothingElse() {
        assertThatThrownBy(() -> run(params("operation", "CALDAV_REPORT", "from", "2026-03-01", "to", "2026-03-08")))
                .hasMessageContaining("Parameter 'source' is required");
        assertThatThrownBy(() -> run(params("operation", "CALDAV_REPORT", "source", "work", "to", "2026-03-08")))
                .hasMessageContaining("Parameter 'from' is required for CALDAV_REPORT");
        assertThatThrownBy(() -> run(params(
                        "operation",
                        "CALDAV_REPORT",
                        "source",
                        "work",
                        "from",
                        "2026-03-01",
                        "to",
                        "2026-03-08",
                        "url",
                        "https://example.com/dav/")))
                .hasMessageContaining("Parameter 'url' does not apply to the operation CALDAV_REPORT");
        assertThatThrownBy(() -> run(params(
                        "operation", "CALDAV_REPORT", "source", "work", "from", "2026-03-01", "to", "2026-03-08")))
                .hasMessageContaining("Unknown calendar source 'work'");
    }
}
