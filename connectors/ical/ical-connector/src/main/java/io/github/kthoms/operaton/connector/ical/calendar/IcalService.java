/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.calendar;

import io.github.kthoms.operaton.connector.ical.calendar.CalendarReader.Parsed;
import io.github.kthoms.operaton.connector.ical.calendar.FreeBusy.Interval;
import io.github.kthoms.operaton.connector.ical.calendar.FreeBusy.WorkingHours;
import io.github.kthoms.operaton.connector.ical.calendar.Occurrences.Occurrence;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.time.temporal.Temporal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The iCalendar operations: create an event, parse a calendar, expand recurrences, calculate free and busy times and
 * download a calendar. All calendar text is UTF-8. Holds only the immutable {@link Settings} and a thread-safe HTTP
 * client, so one instance serves every thread of the job executor.
 */
public final class IcalService {

    private final Settings settings;
    private final Clock clock;
    private final CalendarFetcher fetcher;

    public IcalService(Settings settings) {
        this(settings, Clock.systemUTC());
    }

    /** For tests: with the clock that supplies DTSTAMP. */
    public IcalService(Settings settings, Clock clock) {
        this.settings = Objects.requireNonNull(settings, "settings");
        TimeZoneUpdates.requireOff();
        this.clock = Objects.requireNonNull(clock, "clock");
        this.fetcher = new CalendarFetcher(settings);
    }

    /** A service with the default settings. */
    public static IcalService withDefaults() {
        return new IcalService(Settings.defaults());
    }

    /** The settings of this service. */
    public Settings settings() {
        return settings;
    }

    /** One attendee of an invitation; {@code role} and {@code rsvp} may be {@code null} for the defaults. */
    public record AttendeeInput(String email, String name, String role, Boolean rsvp) {}

    /**
     * The values of a calendar with one event.
     *
     * @param start a {@code LocalDate} for an all-day event, otherwise a date-time (with {@code zone} for a
     *     {@code LocalDateTime})
     * @param end the end (for an all-day event the day after its last day), or {@code null} with {@code duration}
     * @param duration the duration, or {@code null} with {@code end}; {@code null} too for a one-day all-day event
     * @param zone the time zone of the event, or {@code null} for UTC
     * @param method {@code PUBLISH} (also for {@code null}), {@code REQUEST} or {@code CANCEL}
     * @param sequence the SEQUENCE; required for {@code CANCEL}, otherwise {@code null} means 0
     * @param recurrence an RRULE value such as {@code FREQ=WEEKLY;COUNT=10}, or {@code null}
     */
    public record CreateRequest(
            String summary,
            Temporal start,
            Temporal end,
            Duration duration,
            ZoneId zone,
            String location,
            String description,
            String uid,
            Integer sequence,
            String status,
            String method,
            String organizer,
            String organizerName,
            List<AttendeeInput> attendees,
            String recurrence,
            List<Temporal> exceptionDates) {

        public CreateRequest {
            attendees = attendees == null ? List.of() : List.copyOf(attendees);
            exceptionDates = exceptionDates == null ? List.of() : List.copyOf(exceptionDates);
        }
    }

    /** A created calendar: its bytes (UTF-8), the UID of its event and its METHOD. */
    public record Document(byte[] bytes, String uid, String method) {}

    /** Creates a calendar with one event. */
    public Document create(CreateRequest request) {
        EventWriter.Created created = EventWriter.write(request, settings, clock);
        return new Document(created.bytes(), created.uid(), created.method());
    }

    /** The events of a calendar and its METHOD ({@code null} when it has none). */
    public record ParseResult(List<Map<String, Object>> events, String method) {}

    /**
     * Reads the events of a calendar.
     *
     * @param zone renders times and reads times without a zone
     */
    public ParseResult parse(byte[] calendar, ZoneId zone) {
        Parsed parsed = read(calendar);
        List<Map<String, Object>> events = new ArrayList<>(parsed.events().size());
        for (CalendarReader.Event event : parsed.events()) {
            events.add(CalendarReader.toMap(event, zone));
        }
        return new ParseResult(events, parsed.method());
    }

    /**
     * The occurrences of all events that overlap {@code [from, to)}, in start order, as result maps.
     *
     * @param zone renders times and reads times without a zone
     * @throws IcalOperationException for an empty or too long window, or too many occurrences
     */
    public List<Map<String, Object>> expand(byte[] calendar, Instant from, Instant to, ZoneId zone) {
        checkWindow(from, to);
        List<Occurrence> occurrences = occurrences(calendar, from, to, zone);
        List<Map<String, Object>> result = new ArrayList<>(occurrences.size());
        // the strings of a recurring event (uid, summary, location, status, transparency) are copied into every
        // occurrence: bound the total text, so that one huge SUMMARY times maxOccurrences cannot become a huge result
        long text = 0;
        for (Occurrence occurrence : occurrences) {
            Map<String, Object> map = occurrence.toMap(zone);
            for (Object value : map.values()) {
                text += length(value);
            }
            if (text > settings.maxDocumentBytes()) {
                throw new IcalOperationException(
                        "The occurrences carry more than %d characters of text (maxDocumentBytes): narrow the window"
                                .formatted(settings.maxDocumentBytes()));
            }
            result.add(map);
        }
        return result;
    }

    private static int length(Object text) {
        return text instanceof String string ? string.length() : 0;
    }

    /**
     * The working days and hours that limit free time.
     *
     * @param start the start of the working day
     * @param end the end of the working day, after {@code start}
     * @param days the weekdays that count
     */
    public record WorkingTime(LocalTime start, LocalTime end, Set<DayOfWeek> days) {}

    /** Busy and free intervals as result maps, and their total length in minutes. */
    public record FreeBusyResult(
            List<Map<String, Object>> busy, List<Map<String, Object>> free, long busyMinutes, long freeMinutes) {}

    /**
     * The busy and free times of a window.
     *
     * @param minimumFree the shortest free interval to report; {@code null} or zero reports every gap
     * @param working limits free time to these days and hours in {@code zone}; {@code null} for the whole window
     * @param zone reads times without a zone, interprets the working time and renders times
     * @throws IcalOperationException for an empty or too long window, or too many occurrences
     */
    public FreeBusyResult freeBusy(
            byte[] calendar, Instant from, Instant to, ZoneId zone, Duration minimumFree, WorkingTime working) {
        checkWindow(from, to);
        if (minimumFree != null && minimumFree.isNegative()) {
            throw new IcalOperationException("The minimum free duration must not be negative");
        }
        List<Occurrence> occurrences = occurrences(calendar, from, to, zone);
        List<Interval> busy = FreeBusy.busy(occurrences, from, to);
        WorkingHours hours = working == null ? null : new WorkingHours(working.start(), working.end(), working.days());
        List<Interval> free =
                FreeBusy.free(busy, from, to, zone, hours, minimumFree == null ? Duration.ZERO : minimumFree);
        return new FreeBusyResult(
                maps(busy, zone),
                maps(free, zone),
                busy.stream().mapToLong(Interval::minutes).sum(),
                free.stream().mapToLong(Interval::minutes).sum());
    }

    /**
     * Downloads a calendar.
     *
     * @throws IcalOperationException when downloads are not configured, the URL or its host is not allowed, or the
     *     download fails
     */
    public byte[] fetch(String url) {
        return fetcher.fetch(url);
    }

    /**
     * Downloads the calendar of a configured source ({@link Settings#calendarSources()}), with its credentials.
     *
     * @throws IcalOperationException for an unknown source, or as {@link #fetch(String)}
     */
    public byte[] fetchSource(String sourceName) {
        return fetcher.fetch(settings.calendarSource(sourceName));
    }

    /**
     * Queries the CalDAV collection of a configured source with a calendar-query REPORT (RFC 4791, section 7.8) for
     * the events that overlap {@code [from, to)} and reads the calendar data of the answer. The events are those the
     * server returns, recurring events once (not expanded): the server applies the time range.
     *
     * @param zone renders times and reads times without a zone
     * @throws IcalOperationException for an unknown source, an empty or too long window, a host that is not
     *     allowed, a failed request or an answer that is not a multistatus of calendars
     */
    public ParseResult report(String sourceName, Instant from, Instant to, ZoneId zone) {
        checkWindow(from, to);
        CalendarSource source = settings.calendarSource(sourceName);
        List<byte[]> calendars = CalDav.calendarData(fetcher.report(source, from, to), settings.maxEvents());
        List<Map<String, Object>> events = new ArrayList<>();
        for (byte[] calendar : calendars) {
            Parsed parsed = CalendarReader.read(calendar, settings.maxEvents());
            for (CalendarReader.Event event : parsed.events()) {
                if (events.size() >= settings.maxEvents()) {
                    throw new IcalOperationException(
                            "The CalDAV answer has more than %d events (maxEvents)".formatted(settings.maxEvents()));
                }
                events.add(CalendarReader.toMap(event, zone));
            }
        }
        return new ParseResult(events, null);
    }

    private Parsed read(byte[] calendar) {
        if (calendar.length > settings.maxDocumentBytes()) {
            throw new IcalOperationException("The calendar is larger than the limit of %d bytes (maxDocumentBytes)"
                    .formatted(settings.maxDocumentBytes()));
        }
        return CalendarReader.read(calendar, settings.maxEvents());
    }

    private List<Occurrence> occurrences(byte[] calendar, Instant from, Instant to, ZoneId zone) {
        return Occurrences.expand(read(calendar), from, to, zone, settings.maxOccurrences());
    }

    private void checkWindow(Instant from, Instant to) {
        if (!to.isAfter(from)) {
            throw new IcalOperationException("The window must end after it starts: 'to' is not after 'from'");
        }
        if (Duration.between(from, to).compareTo(Duration.of(settings.maxWindowDays(), ChronoUnit.DAYS)) > 0) {
            throw new IcalOperationException(
                    "The window is longer than %d days (maxWindowDays)".formatted(settings.maxWindowDays()));
        }
    }

    private static List<Map<String, Object>> maps(List<Interval> intervals, ZoneId zone) {
        List<Map<String, Object>> result = new ArrayList<>(intervals.size());
        for (Interval interval : intervals) {
            result.add(new LinkedHashMap<>(interval.toMap(zone)));
        }
        return result;
    }
}
