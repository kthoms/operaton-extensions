/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.businesscalendar;

import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The text form of one calendar, as bound from {@code bpm-platform.xml}, a properties file or Spring Boot properties:
 * {@link #toCalendar(String)} validates it and builds the {@link WorkingCalendar}.
 *
 * <ul>
 *   <li>{@code timeZone}: a zone id such as {@code Europe/Berlin}; required;
 *   <li>{@code workingHours}: weekdays to ranges. A key is a day ({@code MON} or {@code MONDAY}), a range of days
 *       ({@code MON-FRI}) or a comma separated list of these; a value is comma separated {@code HH:mm-HH:mm} ranges
 *       ({@code 08:00-12:00,13:00-17:00}; {@code 24:00} ends a day) or {@code off}. Days not mentioned are non-working;
 *       at least one entry is required;
 *   <li>{@code holidays}: entries as in {@link Holidays#parse(String)};
 *   <li>{@code holidayFiles}: locations of {@code .ics} files, see {@link IcsHolidays}, as {@code classpath:/x.ics},
 *       {@code file:/x.ics} or a file path.
 * </ul>
 */
public class CalendarSettings {

    private String timeZone;
    private Map<String, String> workingHours = new LinkedHashMap<>();
    private List<String> holidays = new ArrayList<>();
    private List<String> holidayFiles = new ArrayList<>();

    public String getTimeZone() {
        return timeZone;
    }

    public void setTimeZone(String timeZone) {
        this.timeZone = timeZone;
    }

    public Map<String, String> getWorkingHours() {
        return workingHours;
    }

    public void setWorkingHours(Map<String, String> workingHours) {
        this.workingHours = new LinkedHashMap<>(Objects.requireNonNull(workingHours, "workingHours"));
    }

    public List<String> getHolidays() {
        return holidays;
    }

    public void setHolidays(List<String> holidays) {
        this.holidays = new ArrayList<>(Objects.requireNonNull(holidays, "holidays"));
    }

    public List<String> getHolidayFiles() {
        return holidayFiles;
    }

    public void setHolidayFiles(List<String> holidayFiles) {
        this.holidayFiles = new ArrayList<>(Objects.requireNonNull(holidayFiles, "holidayFiles"));
    }

    /**
     * Builds the calendar.
     *
     * @throws IllegalArgumentException with the calendar named, if a setting is missing or invalid
     */
    public WorkingCalendar toCalendar(String name) {
        try {
            if (timeZone == null || timeZone.isBlank()) {
                throw new IllegalArgumentException("time-zone is required");
            }
            if (workingHours.isEmpty()) {
                throw new IllegalArgumentException(
                        "working-hours needs at least one entry, for example " + "'MON-FRI' = '09:00-17:00'");
            }
            WorkingCalendar.Builder builder = WorkingCalendar.builder(name).timeZone(zone(timeZone));
            for (Map.Entry<String, String> entry : workingHours.entrySet()) {
                builder.workingHours(days(entry.getKey()), ranges(entry.getValue()));
            }
            for (String holiday : holidays) {
                builder.holiday(Holidays.parse(holiday));
            }
            for (String file : holidayFiles) {
                builder.holidays(IcsHolidays.parse(file, ResourceText.read(file)));
            }
            return builder.build();
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("calendar '" + name + "': " + e.getMessage(), e);
        }
    }

    /**
     * Parses calendars from lines of {@code key=value} ({@code #} starts a comment line): keys are
     * {@code <calendar>.time-zone}, {@code <calendar>.working-hours.<days>}, {@code <calendar>.holidays} and
     * {@code <calendar>.holiday-files}; the last two take comma separated values.
     *
     * @param source where the text came from, for error messages
     * @throws IllegalArgumentException on an unknown or repeated key or a line that is not {@code key=value}
     */
    public static Map<String, CalendarSettings> parseLines(String source, String text) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(text, "text");
        Map<String, CalendarSettings> result = new LinkedHashMap<>();
        Set<String> seen = new LinkedHashSet<>();
        String[] lines = text.split("\\R", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].strip();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            String where = source + ", line " + (i + 1) + ": ";
            int equals = line.indexOf('=');
            if (equals < 1) {
                throw new IllegalArgumentException(where + "not 'key=value'");
            }
            String key = line.substring(0, equals).strip();
            String value = line.substring(equals + 1).strip();
            if (!seen.add(key)) {
                throw new IllegalArgumentException(where + "'" + key + "' is set twice");
            }
            int dot = key.indexOf('.');
            if (dot < 1) {
                throw new IllegalArgumentException(where + "'" + key + "' is not '<calendar>.<setting>'");
            }
            CalendarSettings settings = result.computeIfAbsent(key.substring(0, dot), k -> new CalendarSettings());
            String setting = key.substring(dot + 1);
            if (setting.equals("time-zone")) {
                settings.setTimeZone(value);
            } else if (setting.startsWith("working-hours.") && setting.length() > "working-hours.".length()) {
                settings.workingHours.put(setting.substring("working-hours.".length()), value);
            } else if (setting.equals("holidays")) {
                settings.holidays.addAll(list(value));
            } else if (setting.equals("holiday-files")) {
                settings.holidayFiles.addAll(list(value));
            } else {
                throw new IllegalArgumentException(where + "unknown setting '" + setting
                        + "', expected time-zone, working-hours.<days>, holidays or holiday-files");
            }
        }
        return result;
    }

    private static List<String> list(String value) {
        List<String> result = new ArrayList<>();
        for (String part : value.split(",")) {
            if (!part.isBlank()) {
                result.add(part.strip());
            }
        }
        return result;
    }

    private static ZoneId zone(String id) {
        try {
            return ZoneId.of(id.strip());
        } catch (DateTimeException e) {
            throw new IllegalArgumentException("time-zone '" + id + "' is not a zone id", e);
        }
    }

    private static List<TimeRange> ranges(String value) {
        String text = value == null ? "" : value.strip();
        if (text.isEmpty() || text.equalsIgnoreCase("off") || text.equalsIgnoreCase("closed")) {
            return List.of();
        }
        List<TimeRange> result = new ArrayList<>();
        for (String part : text.split(",")) {
            result.add(TimeRange.parse(part));
        }
        return result;
    }

    private static Set<DayOfWeek> days(String key) {
        Set<DayOfWeek> result = new LinkedHashSet<>();
        for (String part : key.split(",")) {
            String token = part.strip();
            int dash = token.indexOf('-');
            DayOfWeek first = day(dash < 0 ? token : token.substring(0, dash));
            DayOfWeek last = dash < 0 ? first : day(token.substring(dash + 1));
            if (last.getValue() < first.getValue()) {
                throw new IllegalArgumentException(
                        "day range '" + token + "' runs backwards, " + "write two entries to wrap over the weekend");
            }
            for (int v = first.getValue(); v <= last.getValue(); v++) {
                if (!result.add(DayOfWeek.of(v))) {
                    throw new IllegalArgumentException(
                            "working-hours key '" + key + "' names " + DayOfWeek.of(v) + " twice");
                }
            }
        }
        return result;
    }

    private static DayOfWeek day(String text) {
        String upper = text.strip().toUpperCase(Locale.ROOT);
        for (DayOfWeek day : DayOfWeek.values()) {
            if (day.name().equals(upper) || day.name().substring(0, 3).equals(upper)) {
                return day;
            }
        }
        throw new IllegalArgumentException("'" + text + "' is not a weekday (MON..SUN or MONDAY..SUNDAY)");
    }
}
