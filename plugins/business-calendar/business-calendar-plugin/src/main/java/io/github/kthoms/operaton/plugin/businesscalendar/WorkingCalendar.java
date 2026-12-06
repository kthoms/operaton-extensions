/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.businesscalendar;

import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.time.zone.ZoneOffsetTransition;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * A named business calendar: the working hours of each weekday (any number of ranges per day, for example a lunch
 * break), the holidays and the time zone that gives both their meaning. Immutable and thread-safe.
 *
 * <p>Working time is the set of instants inside a working range of a day that is not a holiday; a range includes its
 * start and excludes its end. Ranges are applied in the calendar's zone and measured in elapsed time, so a range that
 * spans a daylight saving change is shorter or longer by the hour that was skipped or repeated; a range boundary that
 * falls into the skipped hour is the moment of the change, one in the repeated hour its first occurrence.
 *
 * <p>The arithmetic treats the units of an ISO 8601 duration as follows (see {@link #plus(Instant, String)}):
 * <ul>
 *   <li>hours, minutes and seconds count working time;
 *   <li>days count working days: the same time of day on the n-th following working day, moved to the next working
 *       instant when that time is outside the working hours;
 *   <li>years, months and weeks are plain calendar arithmetic in the calendar's zone, moved to the next working
 *       instant when the result is outside the working hours.
 * </ul>
 * A zero duration returns the start unchanged, even outside working time. Every search is bounded by
 * {@link #MAX_SCAN_DAYS}; a calendar without a single working day in that span fails instead of looping.
 */
public final class WorkingCalendar {

    /** Longest span in days that one operation scans for working time (about one hundred years). */
    public static final int MAX_SCAN_DAYS = 36_600;

    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_-]+");

    private final String name;
    private final ZoneId zone;
    private final Map<DayOfWeek, List<TimeRange>> hours;
    private final List<Holiday> holidays;

    private WorkingCalendar(String name, ZoneId zone, Map<DayOfWeek, List<TimeRange>> hours, List<Holiday> holidays) {
        this.name = name;
        this.zone = zone;
        this.hours = hours;
        this.holidays = holidays;
    }

    /** Starts a calendar; the name is what {@code @name:} in a model and the plugin's default refer to. */
    public static Builder builder(String name) {
        return new Builder(name);
    }

    public String name() {
        return name;
    }

    public ZoneId zone() {
        return zone;
    }

    /** The working ranges of a weekday, in ascending order; empty when the day is not a working day. */
    public List<TimeRange> workingHours(DayOfWeek day) {
        return hours.get(day);
    }

    public boolean isHoliday(LocalDate date) {
        Objects.requireNonNull(date, "date");
        for (Holiday holiday : holidays) {
            if (holiday.isHoliday(date)) {
                return true;
            }
        }
        return false;
    }

    /** Whether the date has working hours and is not a holiday. */
    public boolean isWorkingDay(LocalDate date) {
        return !intervals(date).isEmpty();
    }

    /** Whether {@code instant} lies inside a working range (the start counts, the end does not). */
    public boolean isWorkingTime(Instant instant) {
        Objects.requireNonNull(instant, "instant");
        for (Interval interval : intervals(instant.atZone(zone).toLocalDate())) {
            if (!instant.isBefore(interval.start) && instant.isBefore(interval.end)) {
                return true;
            }
        }
        return false;
    }

    /** {@code instant} itself when it is working time, otherwise the start of the next working range. */
    public Instant nextWorkingInstant(Instant instant) {
        Objects.requireNonNull(instant, "instant");
        LocalDate first = instant.atZone(zone).toLocalDate();
        for (int i = 0; i <= MAX_SCAN_DAYS; i++) {
            for (Interval interval : intervals(first.plusDays(i))) {
                if (interval.end.isAfter(instant)) {
                    return interval.start.isAfter(instant) ? interval.start : instant;
                }
            }
        }
        throw noWorkingTime("after " + instant);
    }

    /**
     * The instant at which {@code amount} of working time has elapsed since {@code start}. The result may be the
     * end of a working range (adding one hour at 16:00 to a day that closes at 17:00 gives 17:00).
     *
     * @throws IllegalArgumentException if the amount is negative
     */
    public Instant plusWorkingTime(Instant start, Duration amount) {
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(amount, "amount");
        if (amount.isNegative()) {
            throw new IllegalArgumentException("working time to add must not be negative: " + amount);
        }
        if (amount.isZero()) {
            return start;
        }
        Instant cursor = start;
        Duration remaining = amount;
        LocalDate first = start.atZone(zone).toLocalDate();
        for (int i = 0; i <= MAX_SCAN_DAYS; i++) {
            for (Interval interval : intervals(first.plusDays(i))) {
                if (!interval.end.isAfter(cursor)) {
                    continue;
                }
                Instant from = interval.start.isAfter(cursor) ? interval.start : cursor;
                Duration available = Duration.between(from, interval.end);
                if (remaining.compareTo(available) <= 0) {
                    return from.plus(remaining);
                }
                remaining = remaining.minus(available);
                cursor = interval.end;
            }
        }
        throw noWorkingTime("to add " + amount + " of working time to " + start);
    }

    /**
     * The same local time of day on the {@code days}-th following working day, moved to the next working instant
     * when that time is outside the working hours. The days are counted from the local date of {@code start}, whether
     * or not that date is a working day.
     *
     * @throws IllegalArgumentException if the number of days is negative
     */
    public Instant plusWorkingDays(Instant start, long days) {
        Objects.requireNonNull(start, "start");
        if (days < 0) {
            throw new IllegalArgumentException("working days to add must not be negative: " + days);
        }
        if (days == 0) {
            return start;
        }
        ZonedDateTime from = start.atZone(zone);
        LocalDate date = from.toLocalDate();
        long left = days;
        for (int i = 0; i < MAX_SCAN_DAYS && left > 0; i++) {
            date = date.plusDays(1);
            if (isWorkingDay(date)) {
                left--;
            }
        }
        if (left > 0) {
            throw noWorkingTime("to add " + days + " working days to " + start);
        }
        return nextWorkingInstant(
                ZonedDateTime.of(date, from.toLocalTime(), zone).toInstant());
    }

    /**
     * Adds an ISO 8601 duration such as {@code PT8H}, {@code P2D} or {@code P1DT4H}: first years, months and weeks as
     * calendar arithmetic, then days as working days, then the time as working time (see the class comment).
     *
     * @throws IllegalArgumentException if the text is not a supported duration or the result is out of range
     */
    public Instant plus(Instant start, String isoDuration) {
        Objects.requireNonNull(start, "start");
        IsoDuration duration = IsoDuration.parse(isoDuration);
        if (duration.isZero()) {
            return start;
        }
        try {
            Instant result = start;
            if (!duration.calendarPeriod().isZero()) {
                result = nextWorkingInstant(
                        result.atZone(zone).plus(duration.calendarPeriod()).toInstant());
            }
            if (duration.workingDays() > 0) {
                result = plusWorkingDays(result, duration.workingDays());
            }
            if (!duration.workingTime().isZero()) {
                result = plusWorkingTime(result, duration.workingTime());
            }
            return result;
        } catch (DateTimeException | ArithmeticException e) {
            throw new IllegalArgumentException(
                    "'" + isoDuration + "' added to " + start + " is out of the supported range", e);
        }
    }

    /** {@link #plus(Instant, String)} for {@link Date}, the type the engine uses. */
    public Date plus(Date start, String isoDuration) {
        Objects.requireNonNull(start, "start");
        return Date.from(plus(start.toInstant(), isoDuration));
    }

    /** {@link #plus(Instant, String)} for {@link ZonedDateTime}; the result is in the zone of {@code start}. */
    public ZonedDateTime plus(ZonedDateTime start, String isoDuration) {
        Objects.requireNonNull(start, "start");
        return plus(start.toInstant(), isoDuration).atZone(start.getZone());
    }

    /**
     * The working time between two instants.
     *
     * @throws IllegalArgumentException if {@code to} is before {@code from} or the span exceeds {@link #MAX_SCAN_DAYS}
     */
    public Duration workingTimeBetween(Instant from, Instant to) {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        if (to.isBefore(from)) {
            throw new IllegalArgumentException("'to' (" + to + ") is before 'from' (" + from + ")");
        }
        LocalDate first = from.atZone(zone).toLocalDate();
        LocalDate last = to.atZone(zone).toLocalDate();
        if (ChronoUnit.DAYS.between(first, last) > MAX_SCAN_DAYS) {
            throw new IllegalArgumentException(
                    "the span from " + from + " to " + to + " exceeds " + MAX_SCAN_DAYS + " days");
        }
        Duration sum = Duration.ZERO;
        for (LocalDate date = first; !date.isAfter(last); date = date.plusDays(1)) {
            for (Interval interval : intervals(date)) {
                Instant start = interval.start.isAfter(from) ? interval.start : from;
                Instant end = interval.end.isBefore(to) ? interval.end : to;
                if (end.isAfter(start)) {
                    sum = sum.plus(Duration.between(start, end));
                }
            }
        }
        return sum;
    }

    @Override
    public String toString() {
        return "WorkingCalendar[" + name + ", " + zone + ", " + hours + "]";
    }

    private IllegalStateException noWorkingTime(String what) {
        return new IllegalStateException("calendar '" + name + "': cannot find working time within " + MAX_SCAN_DAYS
                + " days " + what + "; either the calendar has no working days in that span (check its working hours "
                + "and holidays) or the amount is larger than the span");
    }

    private List<Interval> intervals(LocalDate date) {
        List<TimeRange> ranges = hours.get(date.getDayOfWeek());
        if (ranges.isEmpty() || isHoliday(date)) {
            return List.of();
        }
        List<Interval> result = new ArrayList<>(ranges.size());
        for (TimeRange range : ranges) {
            Instant start = instantAt(date, range.start());
            Instant end = range.endsAtMidnight()
                    ? date.plusDays(1).atStartOfDay(zone).toInstant()
                    : instantAt(date, range.end());
            if (end.isAfter(start)) {
                result.add(new Interval(start, end));
            }
        }
        return result;
    }

    /**
     * The instant of a local time. A time that does not exist (inside the hour skipped by a daylight saving change) is
     * the moment of the change, so a range 02:30-03:30 on that day is the half hour that exists; a time that occurs
     * twice is its first occurrence.
     */
    private Instant instantAt(LocalDate date, LocalTime time) {
        LocalDateTime local = date.atTime(time);
        ZoneOffsetTransition transition = zone.getRules().getTransition(local);
        if (transition != null && transition.isGap()) {
            return transition.getInstant();
        }
        return ZonedDateTime.of(local, zone).toInstant();
    }

    private record Interval(Instant start, Instant end) {}

    /** Collects the parts of a {@link WorkingCalendar}; every problem fails {@link #build()} with its reason. */
    public static final class Builder {

        private final String name;
        private ZoneId zone;
        private final Map<DayOfWeek, List<TimeRange>> hours = new EnumMap<>(DayOfWeek.class);
        private final List<Holiday> holidays = new ArrayList<>();

        private Builder(String name) {
            this.name = name;
        }

        /** The zone of the working hours and holidays; required, there is no default. */
        public Builder timeZone(ZoneId zone) {
            this.zone = Objects.requireNonNull(zone, "zone");
            return this;
        }

        /** The working ranges of one weekday; they may be given in any order but must not overlap. */
        public Builder workingHours(DayOfWeek day, TimeRange... ranges) {
            return workingHours(List.of(day), List.of(ranges));
        }

        /** The same working ranges for several weekdays. */
        public Builder workingHours(Collection<DayOfWeek> days, Collection<TimeRange> ranges) {
            Objects.requireNonNull(days, "days");
            Objects.requireNonNull(ranges, "ranges");
            List<TimeRange> sorted = new ArrayList<>(ranges);
            sorted.sort(Comparator.comparing(TimeRange::start));
            for (int i = 1; i < sorted.size(); i++) {
                TimeRange before = sorted.get(i - 1);
                TimeRange after = sorted.get(i);
                if (before.endsAtMidnight() || before.end().isAfter(after.start())) {
                    throw new IllegalArgumentException("working time ranges overlap: " + before + " and " + after);
                }
            }
            for (DayOfWeek day : days) {
                if (hours.containsKey(day)) {
                    throw new IllegalArgumentException("working hours of " + day + " are set twice");
                }
                hours.put(day, List.copyOf(sorted));
            }
            return this;
        }

        public Builder holiday(Holiday holiday) {
            holidays.add(Objects.requireNonNull(holiday, "holiday"));
            return this;
        }

        public Builder holidays(Collection<? extends Holiday> more) {
            Objects.requireNonNull(more, "holidays");
            more.forEach(this::holiday);
            return this;
        }

        public WorkingCalendar build() {
            if (name == null || !NAME.matcher(name).matches()) {
                throw new IllegalArgumentException(
                        "calendar name '" + name + "' must consist of letters, digits, '_' and '-'");
            }
            if (zone == null) {
                throw new IllegalArgumentException("calendar '" + name + "': a time zone is required, without it "
                        + "the working hours would depend on the default zone of the JVM");
            }
            if (hours.values().stream().allMatch(List::isEmpty)) {
                throw new IllegalArgumentException("calendar '" + name + "': at least one weekday needs working hours");
            }
            Map<DayOfWeek, List<TimeRange>> all = new EnumMap<>(DayOfWeek.class);
            for (DayOfWeek day : DayOfWeek.values()) {
                all.put(day, hours.getOrDefault(day, List.of()));
            }
            return new WorkingCalendar(name, zone, Collections.unmodifiableMap(all), List.copyOf(holidays));
        }
    }
}
