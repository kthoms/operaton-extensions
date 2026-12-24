/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.operation;

import io.github.kthoms.operaton.connector.ical.calendar.IcalOperationException;
import io.github.kthoms.operaton.connector.ical.calendar.IcalService;
import io.github.kthoms.operaton.connector.ical.internal.Documents;
import io.github.kthoms.operaton.connector.ical.internal.Times;
import io.github.kthoms.operaton.connector.ical.internal.Values;
import java.nio.charset.StandardCharsets;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.time.temporal.Temporal;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.delegate.VariableScope;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.FileValue;

/**
 * Executes one operation from its parameters; shared by the {@code ical} connector and the {@code ical} delegate.
 *
 * <p>Parameters by operation (strings may come from literal BPMN input parameters). A parameter that does not apply to
 * the operation fails the task instead of being ignored. Dates and times are ISO-8601 strings
 * ({@code 2026-03-05}, {@code 2026-03-05T09:00:00}, {@code 2026-03-05T09:00:00Z},
 * {@code 2026-03-05T09:00:00+01:00}) or Java date and time objects, a {@code java.util.Date} included.
 *
 * <ul>
 *   <li>all: {@value #OPERATION} (required)
 *   <li>{@code CREATE_EVENT}: {@value #SUMMARY} (required); {@value #START} (required; a date makes an all-day event,
 *       a date-time without offset needs {@value #TIME_ZONE}); {@value #END} or {@value #DURATION} (ISO-8601, such as
 *       {@code PT1H}; one of them for a timed event; the end of an all-day event is the day after its last day and
 *       defaults to one day); {@value #TIME_ZONE} (a region such as {@code Europe/Berlin}; the event is written in
 *       that zone with its VTIMEZONE; default UTC); {@value #LOCATION}; {@value #DESCRIPTION}; {@value #UID} (default
 *       a random UID; required for {@code CANCEL}); {@value #SEQUENCE} (default 0; required for {@code CANCEL});
 *       {@value #STATUS} ({@code CONFIRMED}, {@code TENTATIVE} or {@code CANCELLED}); {@value #METHOD}
 *       ({@code PUBLISH}, the default, {@code REQUEST} or {@code CANCEL}; every method needs {@value #ORGANIZER},
 *       {@code REQUEST} and {@code CANCEL} also need {@value #ATTENDEES}, which {@code PUBLISH} does not allow);
 *       {@value #ORGANIZER} (an e-mail address) and
 *       {@value #ORGANIZER_NAME}; {@value #ATTENDEES} (a list of e-mail addresses or maps with the keys {@code email},
 *       {@code name}, {@code role} and {@code rsvp}, or a comma-separated string of addresses); {@value #RECURRENCE}
 *       (an RRULE value such as {@code FREQ=WEEKLY;COUNT=10}); {@value #EXCEPTION_DATES} (dates or date-times of the
 *       occurrences that do not take place, in the kind of {@value #START}); {@value #FILE_NAME} (default
 *       {@code event.ics}); {@value #RESULT_VARIABLE}; {@value #INCLUDE_TEXT} (default {@code false})
 *   <li>{@code PARSE}: the calendar from {@value #DOCUMENT} (a file variable, byte array, stream or text) or
 *       {@value #DOCUMENT_VARIABLE} (the name of a process variable that holds it) or {@value #URL} (downloaded from an
 *       allowed host) or {@value #SOURCE} (the name of a configured calendar source, downloaded with its
 *       credentials), exactly one; {@value #TIME_ZONE} (reads times without a zone and renders times; default UTC)
 *   <li>{@code EXPAND}: as {@code PARSE}, plus {@value #FROM} and {@value #TO} (required; the window is half-open and
 *       a date means midnight in {@value #TIME_ZONE})
 *   <li>{@code FREE_BUSY}: as {@code EXPAND}, plus {@value #MINIMUM_FREE_DURATION} (an ISO-8601 duration; shorter free
 *       gaps are not reported), {@value #WORKDAY_START} and {@value #WORKDAY_END} (local times such as {@code 09:00},
 *       both or none: free time is then limited to these hours) and {@value #WORKDAYS} (a list or comma-separated
 *       string such as {@code MON,TUE,WED,THU,FRI}, the default; needs the working hours)
 *   <li>{@code FETCH}: {@value #URL} or {@value #SOURCE} (exactly one); {@value #FILE_NAME}
 *       (default {@code calendar.ics}); {@value #RESULT_VARIABLE}
 *   <li>{@code CALDAV_REPORT}: {@value #SOURCE} (required: a configured source whose URL is a CalDAV calendar
 *       collection), {@value #FROM} and {@value #TO} (required, the window is half-open), {@value #TIME_ZONE} (reads
 *       times without a zone and renders times; default UTC)
 * </ul>
 *
 * <p>Outputs, each also with {@code operation}: {@code CREATE_EVENT}: {@code document} (a file value), {@code uid},
 * {@code method}, {@code size} (bytes) and, with {@value #INCLUDE_TEXT}, {@code text}; {@code PARSE}:
 * {@code events} (a list of maps; keys the calendar does not have are absent), {@code eventCount} and, when the
 * calendar has one, {@code method}; {@code EXPAND}: {@code occurrences} (a list of maps) and {@code occurrenceCount};
 * {@code FREE_BUSY}: {@code busy} and {@code free} (lists of maps with {@code start}, {@code end} and
 * {@code minutes}), {@code busyMinutes} and {@code freeMinutes}; {@code FETCH}: {@code document} and {@code size}; {@code CALDAV_REPORT}: {@code events} and {@code eventCount} (the events the
 * server returns for the window, recurring events once). With
 * {@value #RESULT_VARIABLE} the document is also stored as a file variable of that name in the process (filename and
 * mime type kept); an output mapping {@code ${document}} alone stores only the content, as a byte array, because
 * expressions resolve a file value to its content. Stateless apart from the thread-safe service.
 */
public final class IcalAction {

    public static final String OPERATION = "operation";
    public static final String DOCUMENT = "document";
    public static final String DOCUMENT_VARIABLE = "documentVariable";
    public static final String URL = "url";
    public static final String SOURCE = "source";
    public static final String TIME_ZONE = "timeZone";
    public static final String FROM = "from";
    public static final String TO = "to";
    public static final String MINIMUM_FREE_DURATION = "minimumFreeDuration";
    public static final String WORKDAY_START = "workdayStart";
    public static final String WORKDAY_END = "workdayEnd";
    public static final String WORKDAYS = "workdays";
    public static final String SUMMARY = "summary";
    public static final String START = "start";
    public static final String END = "end";
    public static final String DURATION = "duration";
    public static final String LOCATION = "location";
    public static final String DESCRIPTION = "description";
    public static final String UID = "uid";
    public static final String SEQUENCE = "sequence";
    public static final String STATUS = "status";
    public static final String METHOD = "method";
    public static final String ORGANIZER = "organizer";
    public static final String ORGANIZER_NAME = "organizerName";
    public static final String ATTENDEES = "attendees";
    public static final String RECURRENCE = "recurrence";
    public static final String EXCEPTION_DATES = "exceptionDates";
    public static final String FILE_NAME = "fileName";
    public static final String RESULT_VARIABLE = "resultVariable";
    public static final String INCLUDE_TEXT = "includeText";

    private static final Set<String> CALENDAR_INPUTS = Set.of(DOCUMENT, DOCUMENT_VARIABLE, URL, SOURCE);
    private static final Set<String> CREATE_PARAMETERS = Set.of(
            OPERATION,
            SUMMARY,
            START,
            END,
            DURATION,
            TIME_ZONE,
            LOCATION,
            DESCRIPTION,
            UID,
            SEQUENCE,
            STATUS,
            METHOD,
            ORGANIZER,
            ORGANIZER_NAME,
            ATTENDEES,
            RECURRENCE,
            EXCEPTION_DATES,
            FILE_NAME,
            RESULT_VARIABLE,
            INCLUDE_TEXT);
    private static final Set<String> PARSE_PARAMETERS =
            Set.of(OPERATION, DOCUMENT, DOCUMENT_VARIABLE, URL, SOURCE, TIME_ZONE);
    private static final Set<String> EXPAND_PARAMETERS =
            Set.of(OPERATION, DOCUMENT, DOCUMENT_VARIABLE, URL, SOURCE, TIME_ZONE, FROM, TO);
    private static final Set<String> FREE_BUSY_PARAMETERS = Set.of(
            OPERATION,
            DOCUMENT,
            DOCUMENT_VARIABLE,
            URL,
            SOURCE,
            TIME_ZONE,
            FROM,
            TO,
            MINIMUM_FREE_DURATION,
            WORKDAY_START,
            WORKDAY_END,
            WORKDAYS);
    private static final Set<String> FETCH_PARAMETERS = Set.of(OPERATION, URL, SOURCE, FILE_NAME, RESULT_VARIABLE);
    private static final Set<String> CALDAV_REPORT_PARAMETERS = Set.of(OPERATION, SOURCE, FROM, TO, TIME_ZONE);

    /** Every parameter name; an unknown name is rejected. */
    public static final List<String> PARAMETERS = List.of(
            OPERATION,
            DOCUMENT,
            DOCUMENT_VARIABLE,
            URL,
            SOURCE,
            TIME_ZONE,
            FROM,
            TO,
            MINIMUM_FREE_DURATION,
            WORKDAY_START,
            WORKDAY_END,
            WORKDAYS,
            SUMMARY,
            START,
            END,
            DURATION,
            LOCATION,
            DESCRIPTION,
            UID,
            SEQUENCE,
            STATUS,
            METHOD,
            ORGANIZER,
            ORGANIZER_NAME,
            ATTENDEES,
            RECURRENCE,
            EXCEPTION_DATES,
            FILE_NAME,
            RESULT_VARIABLE,
            INCLUDE_TEXT);

    private IcalAction() {}

    /**
     * Runs the operation.
     *
     * @param scope the variable scope of the calling activity; {@code null} when there is none, which makes
     *     {@code documentVariable} and {@code resultVariable} fail
     * @throws IcalOperationException for an unknown or inapplicable parameter, invalid input or a failing operation
     */
    public static Map<String, Object> execute(
            IcalService service, Map<String, Object> parameters, VariableScope scope) {
        for (String name : parameters.keySet()) {
            if (!PARAMETERS.contains(name)) {
                throw new IcalOperationException(
                        "Unknown parameter '%s' for the ical connector; known: %s".formatted(name, PARAMETERS));
            }
        }
        IcalOperation operation = IcalOperation.parse(Values.requireString(parameters, OPERATION));
        Set<String> allowed = switch (operation) {
            case CREATE_EVENT -> CREATE_PARAMETERS;
            case PARSE -> PARSE_PARAMETERS;
            case EXPAND -> EXPAND_PARAMETERS;
            case FREE_BUSY -> FREE_BUSY_PARAMETERS;
            case FETCH -> FETCH_PARAMETERS;
            case CALDAV_REPORT -> CALDAV_REPORT_PARAMETERS;
        };
        for (String name : parameters.keySet()) {
            if (!allowed.contains(name)) {
                throw new IcalOperationException(
                        "Parameter '%s' does not apply to the operation %s".formatted(name, operation));
            }
        }
        Map<String, Object> outputs = new LinkedHashMap<>();
        outputs.put("operation", operation.name());
        switch (operation) {
            case CREATE_EVENT -> create(service, parameters, scope, outputs);
            case PARSE -> parse(service, parameters, scope, outputs);
            case EXPAND -> expand(service, parameters, scope, outputs);
            case FREE_BUSY -> freeBusy(service, parameters, scope, outputs);
            case FETCH -> fetch(service, parameters, scope, outputs);
            case CALDAV_REPORT -> caldavReport(service, parameters, outputs);
        }
        return outputs;
    }

    private static void create(
            IcalService service, Map<String, Object> parameters, VariableScope scope, Map<String, Object> outputs) {
        String zoneText = Values.string(parameters, TIME_ZONE);
        ZoneId zone = zoneText == null ? null : Times.zone(TIME_ZONE, zoneText);
        if (parameters.get(START) == null) {
            throw new IcalOperationException("Parameter 'start' is required for CREATE_EVENT");
        }
        Temporal start = Times.temporal(START, parameters.get(START));
        Temporal end = parameters.get(END) == null ? null : Times.temporal(END, parameters.get(END));
        Duration duration = duration(parameters, DURATION);
        Integer sequence = Values.integer(parameters, SEQUENCE);
        List<IcalService.AttendeeInput> attendees = attendees(parameters.get(ATTENDEES));
        List<Temporal> exceptionDates = new ArrayList<>();
        Object exceptions = parameters.get(EXCEPTION_DATES);
        if (exceptions != null) {
            for (Object item : listOf(EXCEPTION_DATES, exceptions)) {
                exceptionDates.add(Times.temporal(EXCEPTION_DATES, item));
            }
        }
        String status = Values.string(parameters, STATUS);
        IcalService.CreateRequest request = new IcalService.CreateRequest(
                Values.requireString(parameters, SUMMARY),
                start,
                end,
                duration,
                zone,
                Values.string(parameters, LOCATION),
                Values.string(parameters, DESCRIPTION),
                Values.string(parameters, UID),
                sequence,
                status == null ? null : status.trim().toUpperCase(Locale.ROOT),
                Values.string(parameters, METHOD),
                Values.string(parameters, ORGANIZER),
                Values.string(parameters, ORGANIZER_NAME),
                attendees,
                Values.string(parameters, RECURRENCE),
                exceptionDates);
        if (request.status() != null
                && !Set.of("CONFIRMED", "TENTATIVE", "CANCELLED").contains(request.status())) {
            throw new IcalOperationException("Parameter 'status' must be CONFIRMED, TENTATIVE or CANCELLED");
        }
        Boolean includeText = Values.bool(parameters, INCLUDE_TEXT);
        String fileName = fileName(parameters, "event.ics");
        IcalService.Document document = service.create(request);
        outputs.put("document", file(document.bytes(), fileName, scope, Values.string(parameters, RESULT_VARIABLE)));
        outputs.put("uid", document.uid());
        outputs.put("method", document.method());
        outputs.put("size", (long) document.bytes().length);
        if (includeText != null && includeText) {
            outputs.put("text", new String(document.bytes(), StandardCharsets.UTF_8));
        }
    }

    private static void parse(
            IcalService service, Map<String, Object> parameters, VariableScope scope, Map<String, Object> outputs) {
        ZoneId zone = zone(parameters);
        IcalService.ParseResult result = service.parse(source(service, parameters, scope), zone);
        outputs.put("events", new ArrayList<>(result.events()));
        outputs.put("eventCount", result.events().size());
        if (result.method() != null) {
            outputs.put("method", result.method());
        }
    }

    private static void expand(
            IcalService service, Map<String, Object> parameters, VariableScope scope, Map<String, Object> outputs) {
        ZoneId zone = zone(parameters);
        Instant from = window(parameters, FROM, zone);
        Instant to = window(parameters, TO, zone);
        List<Map<String, Object>> occurrences = service.expand(source(service, parameters, scope), from, to, zone);
        outputs.put("occurrences", new ArrayList<>(occurrences));
        outputs.put("occurrenceCount", occurrences.size());
    }

    private static void freeBusy(
            IcalService service, Map<String, Object> parameters, VariableScope scope, Map<String, Object> outputs) {
        ZoneId zone = zone(parameters);
        Instant from = window(parameters, FROM, zone);
        Instant to = window(parameters, TO, zone);
        Duration minimum = duration(parameters, MINIMUM_FREE_DURATION);
        IcalService.WorkingTime working = workingTime(parameters);
        IcalService.FreeBusyResult result =
                service.freeBusy(source(service, parameters, scope), from, to, zone, minimum, working);
        outputs.put("busy", new ArrayList<>(result.busy()));
        outputs.put("free", new ArrayList<>(result.free()));
        outputs.put("busyMinutes", result.busyMinutes());
        outputs.put("freeMinutes", result.freeMinutes());
    }

    private static void fetch(
            IcalService service, Map<String, Object> parameters, VariableScope scope, Map<String, Object> outputs) {
        String fileName = fileName(parameters, "calendar.ics");
        requireOneCalendarInput(parameters, Set.of(URL, SOURCE));
        byte[] bytes = parameters.get(SOURCE) != null
                ? service.fetchSource(Values.requireString(parameters, SOURCE))
                : service.fetch(Values.requireString(parameters, URL));
        outputs.put("document", file(bytes, fileName, scope, Values.string(parameters, RESULT_VARIABLE)));
        outputs.put("size", (long) bytes.length);
    }

    private static void caldavReport(IcalService service, Map<String, Object> parameters, Map<String, Object> outputs) {
        ZoneId zone = zone(parameters);
        Instant from = window(parameters, FROM, zone);
        Instant to = window(parameters, TO, zone);
        IcalService.ParseResult result = service.report(Values.requireString(parameters, SOURCE), from, to, zone);
        outputs.put("events", new ArrayList<>(result.events()));
        outputs.put("eventCount", result.events().size());
    }

    private static FileValue file(byte[] bytes, String fileName, VariableScope scope, String resultVariable) {
        FileValue value = Variables.fileValue(fileName)
                .file(bytes)
                .mimeType("text/calendar")
                .encoding(StandardCharsets.UTF_8.name())
                .create();
        if (resultVariable != null) {
            if (scope == null) {
                throw new IcalOperationException("'resultVariable' needs a process activity to store the variable in");
            }
            scope.setVariable(resultVariable, value);
        }
        return value;
    }

    private static void requireOneCalendarInput(Map<String, Object> parameters, Set<String> names) {
        int given = 0;
        for (String name : names) {
            if (parameters.get(name) != null) {
                given++;
            }
        }
        if (given != 1) {
            throw new IcalOperationException("Exactly one of %s is required for %s"
                    .formatted(
                            names.stream().sorted().map("'%s'"::formatted).toList(),
                            parameters.get(OPERATION).toString().trim().toUpperCase(Locale.ROOT)));
        }
    }

    /**
     * The bytes of the calendar named by exactly one of {@code document}, {@code documentVariable}, {@code url} and
     * {@code source}.
     */
    private static byte[] source(IcalService service, Map<String, Object> parameters, VariableScope scope) {
        requireOneCalendarInput(parameters, CALENDAR_INPUTS);
        long limit = service.settings().maxDocumentBytes();
        if (parameters.get(SOURCE) != null) {
            return service.fetchSource(Values.requireString(parameters, SOURCE));
        }
        if (parameters.get(URL) != null) {
            return service.fetch(Values.requireString(parameters, URL));
        }
        if (parameters.get(DOCUMENT) != null) {
            return Documents.bytes(DOCUMENT, parameters.get(DOCUMENT), limit);
        }
        String variable = Values.requireString(parameters, DOCUMENT_VARIABLE);
        if (scope == null) {
            throw new IcalOperationException("'documentVariable' needs a process activity to read the variable from");
        }
        Object input = scope.getVariableTyped(variable);
        if (input == null) {
            throw new IcalOperationException("The process variable '%s' does not exist".formatted(variable));
        }
        return Documents.bytes(variable, input, limit);
    }

    private static ZoneId zone(Map<String, Object> parameters) {
        String text = Values.string(parameters, TIME_ZONE);
        return text == null ? ZoneOffset.UTC : Times.zone(TIME_ZONE, text);
    }

    private static Instant window(Map<String, Object> parameters, String name, ZoneId zone) {
        if (parameters.get(name) == null) {
            throw new IcalOperationException("Parameter '%s' is required for %s"
                    .formatted(name, parameters.get(OPERATION).toString().trim().toUpperCase(Locale.ROOT)));
        }
        return Times.instant(name, parameters.get(name), zone);
    }

    private static Duration duration(Map<String, Object> parameters, String name) {
        Object value = parameters.get(name);
        if (value == null) {
            return null;
        }
        if (value instanceof Duration duration) {
            return duration;
        }
        if (value instanceof CharSequence text) {
            try {
                return Duration.parse(text.toString().trim());
            } catch (DateTimeParseException e) {
                throw new IcalOperationException(
                        "Parameter '%s' is not an ISO-8601 duration such as PT1H or P2D".formatted(name),
                        new IcalOperationException.LibraryFailure(e));
            }
        }
        throw new IcalOperationException("Parameter '%s' must be an ISO-8601 duration string, got %s"
                .formatted(name, value.getClass().getName()));
    }

    private static IcalService.WorkingTime workingTime(Map<String, Object> parameters) {
        String start = Values.string(parameters, WORKDAY_START);
        String end = Values.string(parameters, WORKDAY_END);
        Object days = parameters.get(WORKDAYS);
        if (start == null && end == null) {
            if (days != null) {
                throw new IcalOperationException("Parameter 'workdays' needs 'workdayStart' and 'workdayEnd'");
            }
            return null;
        }
        if (start == null || end == null) {
            throw new IcalOperationException("Parameters 'workdayStart' and 'workdayEnd' are used together");
        }
        Set<DayOfWeek> workdays = EnumSet.noneOf(DayOfWeek.class);
        if (days == null) {
            workdays.addAll(EnumSet.range(DayOfWeek.MONDAY, DayOfWeek.FRIDAY));
        } else {
            for (Object item : listOf(WORKDAYS, days)) {
                workdays.add(day(item));
            }
        }
        return new IcalService.WorkingTime(localTime(WORKDAY_START, start), localTime(WORKDAY_END, end), workdays);
    }

    private static LocalTime localTime(String name, String text) {
        try {
            return LocalTime.parse(text.trim());
        } catch (DateTimeParseException e) {
            throw new IcalOperationException(
                    "Parameter '%s' is not a local time such as 09:00".formatted(name),
                    new IcalOperationException.LibraryFailure(e));
        }
    }

    private static DayOfWeek day(Object item) {
        if (item instanceof DayOfWeek day) {
            return day;
        }
        String text = item == null ? "" : item.toString().trim().toUpperCase(Locale.ROOT);
        for (DayOfWeek day : DayOfWeek.values()) {
            if (day.name().equals(text) || day.name().substring(0, 3).equals(text)) {
                return day;
            }
        }
        throw new IcalOperationException(
                "Parameter 'workdays' has an entry that is not a weekday such as MON or MONDAY");
    }

    /** A list given as a collection, an array or a comma-separated string. */
    private static List<Object> listOf(String name, Object value) {
        List<Object> items = new ArrayList<>();
        if (value instanceof CharSequence text) {
            for (String item : text.toString().split(",", -1)) {
                items.add(item.trim());
            }
        } else if (value instanceof Iterable<?> iterable) {
            iterable.forEach(items::add);
        } else if (value instanceof Object[] array) {
            items.addAll(List.of(array));
        } else {
            throw new IcalOperationException("Parameter '%s' must be a list or a comma-separated string, got %s"
                    .formatted(name, value.getClass().getName()));
        }
        for (Object item : items) {
            if (item == null
                    || (item instanceof CharSequence text && text.toString().isEmpty())) {
                throw new IcalOperationException("Parameter '%s' contains an empty entry".formatted(name));
            }
        }
        return items;
    }

    private static List<IcalService.AttendeeInput> attendees(Object value) {
        List<IcalService.AttendeeInput> result = new ArrayList<>();
        if (value == null) {
            return result;
        }
        for (Object item : listOf(ATTENDEES, value)) {
            if (item instanceof CharSequence email) {
                result.add(new IcalService.AttendeeInput(email.toString(), null, null, null));
            } else if (item instanceof Map<?, ?> map) {
                for (Object key : map.keySet()) {
                    if (!Set.of("email", "name", "role", "rsvp").contains(String.valueOf(key))) {
                        throw new IcalOperationException(
                                "An attendee has the unknown key '%s'; known: email, name, role, rsvp"
                                        .formatted(io.github.kthoms.operaton.connector.ical.internal.Values.printable(
                                                key)));
                    }
                }
                Object email = map.get("email");
                if (!(email instanceof CharSequence)) {
                    throw new IcalOperationException("An attendee map needs the key 'email' with a string value");
                }
                result.add(new IcalService.AttendeeInput(
                        email.toString(), text(map.get("name")), text(map.get("role")), flag(map.get("rsvp"))));
            } else {
                throw new IcalOperationException("An attendee must be an e-mail address or a map, got %s"
                        .formatted(item.getClass().getName()));
            }
        }
        return result;
    }

    private static String text(Object value) {
        if (value == null) {
            return null;
        }
        if (!(value instanceof CharSequence text)) {
            throw new IcalOperationException("An attendee value must be a string, got "
                    + value.getClass().getName());
        }
        return text.toString();
    }

    private static Boolean flag(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Boolean flag) {
            return flag;
        }
        String text = value.toString().trim();
        if (text.equalsIgnoreCase("true") || text.equalsIgnoreCase("false")) {
            return Boolean.valueOf(text);
        }
        throw new IcalOperationException("The key 'rsvp' of an attendee must be true or false");
    }

    private static String fileName(Map<String, Object> parameters, String fallback) {
        String name = Values.string(parameters, FILE_NAME);
        if (name == null) {
            return fallback;
        }
        if (name.contains("/") || name.contains("\\") || name.equals(".") || name.equals("..")) {
            throw new IcalOperationException("Parameter 'fileName' must be a file name without a path");
        }
        if (name.chars().anyMatch(Character::isISOControl)) {
            throw new IcalOperationException("Parameter 'fileName' must not contain control characters");
        }
        return name;
    }
}
