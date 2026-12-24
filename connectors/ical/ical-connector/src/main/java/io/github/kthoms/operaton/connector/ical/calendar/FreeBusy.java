/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.calendar;

import io.github.kthoms.operaton.connector.ical.calendar.Occurrences.Occurrence;
import io.github.kthoms.operaton.connector.ical.internal.Times;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Busy and free times of a window from occurrences. Stateless and thread-safe. */
final class FreeBusy {

    private FreeBusy() {}

    /** A half-open interval of time. */
    record Interval(Instant start, Instant end) {

        long minutes() {
            return Duration.between(start, end).toMinutes();
        }

        Map<String, Object> toMap(ZoneId zone) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("start", Times.format(start, zone));
            map.put("end", Times.format(end, zone));
            map.put("minutes", minutes());
            return map;
        }
    }

    /**
     * The days and hours in which free time is wanted.
     *
     * @param start the start of the working day, in the zone of the calculation
     * @param end the end of the working day, after {@code start}
     * @param days the weekdays that count
     */
    record WorkingHours(LocalTime start, LocalTime end, Set<DayOfWeek> days) {

        WorkingHours {
            if (!end.isAfter(start)) {
                throw new IcalOperationException("The end of the working day must be after its start");
            }
            if (days.isEmpty()) {
                throw new IcalOperationException("The working days must not be empty");
            }
        }
    }

    /**
     * The merged busy intervals inside {@code [from, to)}: opaque occurrences with a duration, cancelled ones were
     * already left out by the expansion.
     */
    static List<Interval> busy(List<Occurrence> occurrences, Instant from, Instant to) {
        List<Interval> clipped = new ArrayList<>();
        for (Occurrence occurrence : occurrences) {
            if (occurrence.event().transparent() || !occurrence.endInstant().isAfter(occurrence.startInstant())) {
                continue;
            }
            Instant start = occurrence.startInstant().isBefore(from) ? from : occurrence.startInstant();
            Instant end = occurrence.endInstant().isAfter(to) ? to : occurrence.endInstant();
            if (start.isBefore(end)) {
                clipped.add(new Interval(start, end));
            }
        }
        clipped.sort(Comparator.comparing(Interval::start).thenComparing(Interval::end));
        List<Interval> merged = new ArrayList<>();
        for (Interval interval : clipped) {
            Interval last = merged.isEmpty() ? null : merged.get(merged.size() - 1);
            if (last != null && !interval.start().isAfter(last.end())) {
                if (interval.end().isAfter(last.end())) {
                    merged.set(merged.size() - 1, new Interval(last.start(), interval.end()));
                }
            } else {
                merged.add(interval);
            }
        }
        return merged;
    }

    /**
     * The free intervals of {@code [from, to)}: the window, or its working hours, minus the busy intervals, without
     * the gaps shorter than {@code minimum}.
     *
     * @param workingHours the working hours, or {@code null} for the whole window
     * @param minimum the shortest free interval kept; zero keeps every gap
     */
    static List<Interval> free(
            List<Interval> busy, Instant from, Instant to, ZoneId zone, WorkingHours workingHours, Duration minimum) {
        List<Interval> candidates = new ArrayList<>();
        if (workingHours == null) {
            candidates.add(new Interval(from, to));
        } else {
            LocalDate last = to.atZone(zone).toLocalDate();
            for (LocalDate day = from.atZone(zone).toLocalDate(); !day.isAfter(last); day = day.plusDays(1)) {
                if (!workingHours.days().contains(day.getDayOfWeek())) {
                    continue;
                }
                Instant start = day.atTime(workingHours.start()).atZone(zone).toInstant();
                Instant end = day.atTime(workingHours.end()).atZone(zone).toInstant();
                start = start.isBefore(from) ? from : start;
                end = end.isAfter(to) ? to : end;
                if (start.isBefore(end)) {
                    candidates.add(new Interval(start, end));
                }
            }
        }
        List<Interval> free = new ArrayList<>();
        for (Interval candidate : candidates) {
            Instant cursor = candidate.start();
            for (Interval taken : busy) {
                if (!taken.end().isAfter(cursor) || !taken.start().isBefore(candidate.end())) {
                    continue;
                }
                if (taken.start().isAfter(cursor)) {
                    free.add(new Interval(cursor, taken.start()));
                }
                if (taken.end().isAfter(cursor)) {
                    cursor = taken.end();
                }
            }
            if (cursor.isBefore(candidate.end())) {
                free.add(new Interval(cursor, candidate.end()));
            }
        }
        return free.stream()
                .filter(interval ->
                        Duration.between(interval.start(), interval.end()).compareTo(minimum) >= 0)
                .toList();
    }
}
