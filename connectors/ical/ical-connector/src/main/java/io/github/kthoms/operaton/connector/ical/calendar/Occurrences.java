/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.calendar;

import io.github.kthoms.operaton.connector.ical.calendar.CalendarReader.Event;
import io.github.kthoms.operaton.connector.ical.calendar.CalendarReader.Parsed;
import io.github.kthoms.operaton.connector.ical.internal.Times;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.time.temporal.Temporal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.fortuna.ical4j.model.Parameter;
import net.fortuna.ical4j.model.Period;
import net.fortuna.ical4j.model.Property;
import net.fortuna.ical4j.model.Recur;
import net.fortuna.ical4j.model.RecurrenceSet;
import net.fortuna.ical4j.model.component.VEvent;
import net.fortuna.ical4j.model.property.DateListProperty;
import net.fortuna.ical4j.model.property.ExRule;
import net.fortuna.ical4j.model.property.RDate;
import net.fortuna.ical4j.model.property.RRule;

/**
 * Expands the events of a calendar into the occurrences that overlap a window: RRULE, RDATE, EXRULE and EXDATE of
 * the master event, then the exceptions (events with a RECURRENCE-ID) replace or remove the occurrence they name.
 * Cancelled events and occurrences are left out. Stateless and thread-safe.
 */
final class Occurrences {

    private Occurrences() {}

    /** One occurrence of an event that overlaps the window. */
    record Occurrence(Event event, Temporal start, Temporal end, Instant startInstant, Instant endInstant) {

        static Occurrence of(Event event, Temporal start, Temporal end, ZoneId zone) {
            return new Occurrence(event, start, end, Times.toInstant(start, zone), Times.toInstant(end, zone));
        }

        /** The result map of the occurrence. */
        Map<String, Object> toMap(ZoneId zone) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("uid", event.uid());
            if (event.summary() != null) {
                map.put("summary", event.summary());
            }
            if (event.location() != null) {
                map.put("location", event.location());
            }
            map.put("start", Times.format(start, zone));
            map.put("end", Times.format(end, zone));
            map.put("allDay", event.allDay());
            if (event.status() != null) {
                map.put("status", event.status());
            }
            if (event.transparency() != null) {
                map.put("transparency", event.transparency());
            }
            map.put("recurring", CalendarReader.isRecurring(event));
            return map;
        }
    }

    /**
     * The occurrences that overlap {@code [from, to)}, in start order.
     *
     * @param zone reads dates and times without a zone, and renders results
     * @throws IcalOperationException when one event, or all events together, produce more than {@code max}
     *     occurrences, or an event uses a feature that is not supported
     */
    static List<Occurrence> expand(Parsed calendar, Instant from, Instant to, ZoneId zone, int max) {
        Map<String, List<Event>> exceptions = new LinkedHashMap<>();
        for (Event event : calendar.events()) {
            if (event.recurrenceId() != null) {
                rangeCheck(event);
                exceptions
                        .computeIfAbsent(event.uid(), uid -> new ArrayList<>())
                        .add(event);
            }
        }
        List<Occurrence> result = new ArrayList<>();
        for (Event event : calendar.events()) {
            if (event.recurrenceId() != null) {
                if (!event.cancelled()) {
                    add(result, Occurrence.of(event, event.start(), event.end(), zone), from, to, max);
                }
                continue;
            }
            if (event.cancelled()) {
                continue;
            }
            Set<Period<Temporal>> periods = periods(event, from, to, zone, max);
            List<Instant> replaced = new ArrayList<>();
            for (Event exception : exceptions.getOrDefault(event.uid(), List.of())) {
                replaced.add(Times.toInstant(exception.recurrenceId(), zone));
            }
            for (Period<Temporal> period : periods) {
                if (!replaced.contains(Times.toInstant(period.getStart(), zone))) {
                    add(result, Occurrence.of(event, period.getStart(), period.getEnd(), zone), from, to, max);
                }
            }
        }
        result.sort(Comparator.comparing(Occurrence::startInstant)
                .thenComparing(Occurrence::endInstant)
                .thenComparing(o -> o.event().uid()));
        return result;
    }

    private static void add(List<Occurrence> result, Occurrence candidate, Instant from, Instant to, int max) {
        Instant start = candidate.startInstant();
        Instant end = candidate.endInstant();
        boolean overlaps = start.equals(end)
                ? !start.isBefore(from) && start.isBefore(to)
                : start.isBefore(to) && end.isAfter(from);
        if (!overlaps) {
            return;
        }
        if (result.size() >= max) {
            throw new IcalOperationException(
                    "The calendar has more than %d occurrences in the window (maxOccurrences)".formatted(max));
        }
        result.add(candidate);
    }

    private static void rangeCheck(Event exception) {
        Optional<Property> recurrenceId = exception.source().getProperty(Property.RECURRENCE_ID);
        if (recurrenceId.isPresent()
                && recurrenceId.get().getParameter(Parameter.RANGE).isPresent()) {
            throw new IcalOperationException(
                    "The event '%s' has a RECURRENCE-ID with a RANGE parameter (THISANDFUTURE), which is not supported"
                            .formatted(CalendarReader.label(exception.uid())));
        }
    }

    /** The periods of the event's own recurrence set around the window, at most {@code max}. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Set<Period<Temporal>> periods(Event event, Instant from, Instant to, ZoneId zone, int max) {
        VEvent source = event.source();
        RecurrenceSet.Builder<Temporal> builder = new RecurrenceSet.Builder<Temporal>()
                .start(event.start())
                .end(event.end())
                .period(window(event.start(), from, to, zone))
                .maxPeriods(max);
        List<Recur<Temporal>> rules = new ArrayList<>();
        for (Property rule : source.<Property>getProperties(Property.RRULE)) {
            rules.add(((RRule<Temporal>) rule).getRecur());
        }
        builder.recurrenceRules(rules);
        List<Recur<Temporal>> exceptionRules = new ArrayList<>();
        for (Property rule : source.<Property>getProperties(Property.EXRULE)) {
            exceptionRules.add(((ExRule<Temporal>) rule).getRecur());
        }
        builder.exceptionRules(exceptionRules);
        List<Temporal> recurrenceDates = new ArrayList<>();
        java.util.Set<Period<Temporal>> recurrencePeriods = new java.util.TreeSet<>();
        for (Property property : source.<Property>getProperties(Property.RDATE)) {
            RDate<Temporal> rdate = (RDate<Temporal>) property;
            Optional<Set<Period<Temporal>>> periods = rdate.getPeriods();
            if (periods.isPresent()) {
                recurrencePeriods.addAll(periods.get());
            } else {
                recurrenceDates.addAll(rdate.getDates());
            }
        }
        builder.recurrenceDates(recurrenceDates);
        builder.recurrencePeriods(recurrencePeriods);
        List<Temporal> exceptionDates = new ArrayList<>();
        for (Property property : source.<Property>getProperties(Property.EXDATE)) {
            exceptionDates.addAll(((DateListProperty<Temporal>) property).getDates());
        }
        builder.exceptionDates(exceptionDates);
        try {
            return builder.build();
        } catch (IllegalArgumentException e) {
            if (String.valueOf(e.getMessage()).contains("maxperiods")) {
                throw new IcalOperationException(
                        "The recurrence of the event '%s' produces more than %d occurrences in the window (maxOccurrences)"
                                .formatted(CalendarReader.label(event.uid()), max),
                        new IcalOperationException.LibraryFailure(e));
            }
            throw IcalOperationException.libraryFailure(
                    "The recurrence of the event '%s' cannot be expanded".formatted(CalendarReader.label(event.uid())),
                    e);
        } catch (RuntimeException e) {
            throw IcalOperationException.libraryFailure(
                    "The recurrence of the event '%s' cannot be expanded".formatted(CalendarReader.label(event.uid())),
                    e);
        }
    }

    /**
     * The query window in the type of the event's start, one day wider on each side so that the exact comparison
     * of instants decides, not a time zone rounding.
     */
    private static Period<? extends Temporal> window(Temporal start, Instant from, Instant to, ZoneId zone) {
        Instant wideFrom = from.minus(1, ChronoUnit.DAYS);
        Instant wideTo = to.plus(1, ChronoUnit.DAYS);
        if (start instanceof LocalDate) {
            return new Period<>(
                    wideFrom.atZone(zone).toLocalDate(), wideTo.atZone(zone).toLocalDate());
        }
        if (start instanceof LocalDateTime) {
            return new Period<>(
                    wideFrom.atZone(zone).toLocalDateTime(), wideTo.atZone(zone).toLocalDateTime());
        }
        return new Period<>(wideFrom, wideTo);
    }
}
