/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.calendar;

import io.github.kthoms.operaton.connector.ical.internal.Times;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.Temporal;
import java.time.temporal.TemporalAmount;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import net.fortuna.ical4j.data.CalendarBuilder;
import net.fortuna.ical4j.data.ParserException;
import net.fortuna.ical4j.model.Calendar;
import net.fortuna.ical4j.model.Component;
import net.fortuna.ical4j.model.Parameter;
import net.fortuna.ical4j.model.Property;
import net.fortuna.ical4j.model.component.VEvent;
import net.fortuna.ical4j.model.property.DtEnd;
import net.fortuna.ical4j.model.property.DtStart;
import net.fortuna.ical4j.model.property.Duration;
import net.fortuna.ical4j.model.property.RecurrenceId;

/**
 * Reads a calendar into {@link Event}s and renders events as result maps. Stateless and thread-safe; a new parser is
 * built per call because iCal4j's builder keeps state.
 */
final class CalendarReader {

    /** The deepest nesting of BEGIN/END components accepted; a deeper calendar overflows the parser's stack. */
    static final int MAX_DEPTH = 64;

    private CalendarReader() {}

    /** One attendee of an event. */
    record Attendee(String email, String name, String role, String status, Boolean rsvp) {}

    /**
     * One VEVENT, read.
     *
     * @param start the DTSTART value: a date for an all-day event, otherwise a date-time with or without zone
     * @param end the end: DTEND, or DTSTART plus DURATION, or the day after an all-day start, or the start
     * @param source the parsed component, for the recurrence calculation
     */
    record Event(
            String uid,
            String summary,
            String description,
            String location,
            Temporal start,
            Temporal end,
            boolean allDay,
            String timeZone,
            String status,
            String transparency,
            Integer sequence,
            String organizer,
            String organizerName,
            List<Attendee> attendees,
            String recurrence,
            Temporal recurrenceId,
            VEvent source) {

        boolean cancelled() {
            return "CANCELLED".equals(status);
        }

        boolean transparent() {
            return "TRANSPARENT".equals(transparency);
        }
    }

    /** A parsed calendar: its METHOD (or {@code null}) and its events. */
    record Parsed(String method, List<Event> events) {}

    /**
     * Parses a calendar.
     *
     * @throws IcalOperationException when the text is not a valid calendar, or has more than {@code maxEvents} events
     */
    static Parsed read(byte[] bytes, int maxEvents) {
        scan(bytes);
        Calendar calendar;
        try (InputStreamReader reader =
                new InputStreamReader(new ByteArrayInputStream(bytes), StandardCharsets.UTF_8)) {
            calendar = new CalendarBuilder().build(reader);
        } catch (ParserException e) {
            throw IcalOperationException.libraryFailure(
                    "The document is not a valid iCalendar (RFC 5545) text, near line %d".formatted(e.getLineNo()), e);
        } catch (IOException | RuntimeException e) {
            throw IcalOperationException.libraryFailure("The document cannot be read as an iCalendar text", e);
        }
        List<VEvent> components = calendar.getComponents(Component.VEVENT);
        if (components.size() > maxEvents) {
            throw new IcalOperationException("The calendar has more than %d events (maxEvents)".formatted(maxEvents));
        }
        List<Event> events = new ArrayList<>(components.size());
        for (VEvent component : components) {
            events.add(event(component));
        }
        String method =
                calendar.getProperty(Property.METHOD).map(Property::getValue).orElse(null);
        return new Parsed(method, events);
    }

    /**
     * Scans the unfolded content lines before the parser runs and fails when
     *
     * <ul>
     *   <li>the components nest deeper than {@link #MAX_DEPTH}: a hostile calendar of a few hundred thousand BEGIN
     *       lines must be refused by this class, whatever the parser does with it;
     *   <li>an ATTENDEE of an event has an RSVP parameter that is neither TRUE nor FALSE: iCal4j turns any other value
     *       into FALSE when it parses, so the object model can no longer tell.
     * </ul>
     */
    private static void scan(byte[] bytes) {
        String text = new String(bytes, StandardCharsets.UTF_8);
        Scan state = new Scan();
        StringBuilder line = new StringBuilder();
        int length = text.length();
        int position = 0;
        while (position < length) {
            int end = position;
            while (end < length && text.charAt(end) != '\n' && text.charAt(end) != '\r') {
                end++;
            }
            if (end > position && (text.charAt(position) == ' ' || text.charAt(position) == '\t')) {
                // a folded continuation (RFC 5545, section 3.1) belongs to the previous content line
                line.append(text, position + 1, end);
            } else {
                state.accept(line);
                line.setLength(0);
                line.append(text, position, end);
            }
            position = end;
            while (position < length && (text.charAt(position) == '\n' || text.charAt(position) == '\r')) {
                position++;
            }
        }
        state.accept(line);
    }

    /** The state of {@link #scan}: the depth, and the UID and a bad RSVP of the event being read. */
    private static final class Scan {
        private int depth;
        private String uid;
        private boolean badRsvp;

        void accept(CharSequence content) {
            String line = content.toString();
            if (line.regionMatches(true, 0, "BEGIN:", 0, 6)) {
                if (++depth > MAX_DEPTH) {
                    throw new IcalOperationException(
                            "The calendar nests components deeper than %d levels".formatted(MAX_DEPTH));
                }
                if (line.regionMatches(true, 6, "VEVENT", 0, 6)) {
                    uid = null;
                    badRsvp = false;
                }
            } else if (line.regionMatches(true, 0, "END:", 0, 4)) {
                depth--;
                if (badRsvp && line.regionMatches(true, 4, "VEVENT", 0, 6)) {
                    throw new IcalOperationException(
                            "An attendee of the event '%s' has an RSVP that is neither TRUE nor FALSE"
                                    .formatted(label(uid == null ? "" : uid)));
                }
            } else if (line.regionMatches(true, 0, "UID", 0, 3)
                    && line.length() > 3
                    && ":;".indexOf(line.charAt(3)) >= 0) {
                int colon = line.indexOf(':');
                uid = colon < 0 ? null : line.substring(colon + 1).trim();
            } else if (line.regionMatches(true, 0, "ATTENDEE", 0, 8) && rsvpIsInvalid(line)) {
                badRsvp = true;
            }
        }
    }

    private static boolean rsvpIsInvalid(String line) {
        boolean quoted = false;
        int start = -1;
        for (int i = 8; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                quoted = !quoted;
            } else if (!quoted && (c == ';' || c == ':')) {
                if (start >= 0) {
                    String parameter = line.substring(start, i);
                    if (parameter.regionMatches(true, 0, "RSVP=", 0, 5)) {
                        String value = parameter.substring(5).replace("\"", "");
                        if (!"TRUE".equalsIgnoreCase(value) && !"FALSE".equalsIgnoreCase(value)) {
                            return true;
                        }
                    }
                }
                if (c == ':') {
                    return false;
                }
                start = i + 1;
            }
        }
        return false;
    }

    private static Event event(VEvent component) {
        String uid = text(component, Property.UID);
        if (uid == null) {
            throw new IcalOperationException("An event of the calendar has no UID");
        }
        Optional<DtStart<Temporal>> dtStart = component.getProperty(Property.DTSTART);
        if (dtStart.isEmpty()) {
            throw new IcalOperationException("The event '%s' has no DTSTART".formatted(label(uid)));
        }
        Temporal start = dateOf(dtStart.get()::getDate, "DTSTART", uid);
        boolean allDay = start instanceof LocalDate;
        String timeZone = dtStart.get().isUtc()
                ? "UTC"
                : dtStart.get()
                        .getParameter(Parameter.TZID)
                        .map(Parameter::getValue)
                        .orElse(null);
        Temporal end = end(component, uid, start, allDay);
        Optional<RecurrenceId<Temporal>> recurrenceId = component.getProperty(Property.RECURRENCE_ID);
        String organizer = null;
        String organizerName = null;
        Optional<Property> organizerProperty = component.getProperty(Property.ORGANIZER);
        if (organizerProperty.isPresent()) {
            organizer = address(organizerProperty.get());
            organizerName = organizerProperty
                    .get()
                    .getParameter(Parameter.CN)
                    .map(Parameter::getValue)
                    .orElse(null);
        }
        List<Attendee> attendees = new ArrayList<>();
        for (Property attendee : component.<Property>getProperties(Property.ATTENDEE)) {
            attendees.add(new Attendee(
                    address(attendee),
                    attendee.getParameter(Parameter.CN).map(Parameter::getValue).orElse(null),
                    attendee.getParameter(Parameter.ROLE)
                            .map(Parameter::getValue)
                            .orElse(null),
                    attendee.getParameter(Parameter.PARTSTAT)
                            .map(Parameter::getValue)
                            .orElse(null),
                    rsvp(attendee, uid)));
        }
        Integer sequence = null;
        String sequenceText = text(component, Property.SEQUENCE);
        if (sequenceText != null) {
            try {
                sequence = Integer.valueOf(sequenceText.trim());
            } catch (NumberFormatException e) {
                throw new IcalOperationException(
                        "The event '%s' has a SEQUENCE that is not an integer".formatted(label(uid)), e);
            }
        }
        return new Event(
                uid,
                text(component, Property.SUMMARY),
                text(component, Property.DESCRIPTION),
                text(component, Property.LOCATION),
                start,
                end,
                allDay,
                timeZone,
                upper(text(component, Property.STATUS)),
                upper(text(component, Property.TRANSP)),
                sequence,
                organizer,
                organizerName,
                List.copyOf(attendees),
                text(component, Property.RRULE),
                recurrenceId.isPresent() ? dateOf(recurrenceId.get()::getDate, "RECURRENCE-ID", uid) : null,
                component);
    }

    /**
     * The date of a DTSTART, DTEND or RECURRENCE-ID. A TZID that no VTIMEZONE of the calendar defines and that is not a
     * region of the JDK makes iCal4j throw a {@link DateTimeException}; that fails the call here, naming the event and
     * the property but not the TZID value (it comes from the file).
     */
    private static Temporal dateOf(Supplier<Temporal> date, String property, String uid) {
        try {
            return date.get();
        } catch (DateTimeException e) {
            // libraryFailure keeps the class and frames only: the original message quotes the TZID
            throw IcalOperationException.libraryFailure(
                    "The %s of the event '%s' names a time zone (TZID) that no VTIMEZONE of the calendar defines and that is not a known region"
                            .formatted(property, label(uid)),
                    e);
        }
    }

    private static Temporal end(VEvent component, String uid, Temporal start, boolean allDay) {
        Optional<DtEnd<Temporal>> dtEnd = component.getProperty(Property.DTEND);
        if (dtEnd.isPresent()) {
            return dateOf(dtEnd.get()::getDate, "DTEND", uid);
        }
        Optional<Duration> duration = component.getProperty(Property.DURATION);
        try {
            if (duration.isPresent()) {
                TemporalAmount amount = duration.get().getDuration();
                return start.plus(amount);
            }
            return allDay ? start.plus(1, java.time.temporal.ChronoUnit.DAYS) : start;
        } catch (RuntimeException e) {
            throw new IcalOperationException(
                    "The end of the event '%s' cannot be calculated from its DTSTART and DURATION"
                            .formatted(label(uid)),
                    e);
        }
    }

    private static Boolean rsvp(Property attendee, String uid) {
        Optional<Parameter> parameter = attendee.getParameter(Parameter.RSVP);
        if (parameter.isEmpty()) {
            return null;
        }
        String value = parameter.get().getValue();
        if ("TRUE".equalsIgnoreCase(value)) {
            return Boolean.TRUE;
        }
        if ("FALSE".equalsIgnoreCase(value)) {
            return Boolean.FALSE;
        }
        throw new IcalOperationException(
                "An attendee of the event '%s' has an RSVP that is neither TRUE nor FALSE".formatted(label(uid)));
    }

    private static String text(VEvent component, String name) {
        return component.getProperty(name).map(Property::getValue).orElse(null);
    }

    private static String upper(String value) {
        return value == null ? null : value.trim().toUpperCase(Locale.ROOT);
    }

    private static String address(Property property) {
        String value = property.getValue();
        if (value != null && value.regionMatches(true, 0, "mailto:", 0, 7)) {
            return value.substring(7);
        }
        try {
            URI uri = new URI(value);
            return uri.getScheme() == null ? value : uri.toString();
        } catch (java.net.URISyntaxException e) {
            return value;
        }
    }

    /** A UID for messages: cut, so that a hostile calendar cannot flood a log line or an incident message. */
    static String label(String uid) {
        String clean = uid.chars().anyMatch(Character::isISOControl) ? uid.replaceAll("\\p{Cntrl}", "?") : uid;
        return clean.length() <= 80 ? clean : clean.substring(0, 77) + "...";
    }

    /** The result map of an event; values that are absent in the calendar are absent in the map. */
    static Map<String, Object> toMap(Event event, ZoneId zone) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("uid", event.uid());
        put(map, "summary", event.summary());
        put(map, "description", event.description());
        put(map, "location", event.location());
        map.put("start", Times.format(event.start(), zone));
        map.put("end", Times.format(event.end(), zone));
        map.put("allDay", event.allDay());
        put(map, "timeZone", event.timeZone());
        put(map, "status", event.status());
        put(map, "transparency", event.transparency());
        if (event.sequence() != null) {
            map.put("sequence", event.sequence());
        }
        put(map, "organizer", event.organizer());
        put(map, "organizerName", event.organizerName());
        List<Map<String, Object>> attendees = new ArrayList<>();
        for (Attendee attendee : event.attendees()) {
            Map<String, Object> entry = new LinkedHashMap<>();
            put(entry, "email", attendee.email());
            put(entry, "name", attendee.name());
            put(entry, "role", attendee.role());
            put(entry, "status", attendee.status());
            if (attendee.rsvp() != null) {
                entry.put("rsvp", attendee.rsvp());
            }
            attendees.add(entry);
        }
        map.put("attendees", attendees);
        put(map, "recurrence", event.recurrence());
        map.put("recurring", isRecurring(event));
        if (event.recurrenceId() != null) {
            map.put("recurrenceId", Times.format(event.recurrenceId(), zone));
        }
        return map;
    }

    /** Whether the event repeats or is an exception of a repeating event. */
    static boolean isRecurring(Event event) {
        return event.recurrence() != null
                || event.recurrenceId() != null
                || event.source().getProperty(Property.RDATE).isPresent();
    }

    private static void put(Map<String, Object> map, String key, String value) {
        if (value != null) {
            map.put(key, value);
        }
    }
}
