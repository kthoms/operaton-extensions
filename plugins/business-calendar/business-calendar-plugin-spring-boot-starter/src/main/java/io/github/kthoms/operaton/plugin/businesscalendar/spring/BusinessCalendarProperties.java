/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.businesscalendar.spring;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.plugin.business-calendar.*}; mapped one to one onto the plugin. */
@ConfigurationProperties(prefix = "operaton.extensions.plugin.business-calendar")
public class BusinessCalendarProperties {

    /** Whether the plugin is registered. */
    private boolean enabled = true;
    /** Calendar for durations without an {@code @name:} selector; none by default, so nothing changes unless selected. */
    private String defaultCalendar;
    /** The calendars by name; at least one is required. */
    private final Map<String, Calendar> calendars = new LinkedHashMap<>();

    public static class Calendar {
        /** Zone id of the working hours and holidays, for example Europe/Berlin; required. */
        private String timeZone;
        /** Weekdays to ranges, for example MON-FRI: 08:00-12:00,13:00-17:00; at least one entry is required. */
        private Map<String, String> workingHours = new LinkedHashMap<>();
        /** Holidays: yyyy-MM-dd, yyyy-MM-dd..yyyy-MM-dd, MM-dd, easter, easter+N or easter-N. */
        private List<String> holidays = new ArrayList<>();
        /** Locations of iCalendar files with holidays: classpath:/x.ics, file:/x.ics or a path. */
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
            this.workingHours = workingHours;
        }

        public List<String> getHolidays() {
            return holidays;
        }

        public void setHolidays(List<String> holidays) {
            this.holidays = holidays;
        }

        public List<String> getHolidayFiles() {
            return holidayFiles;
        }

        public void setHolidayFiles(List<String> holidayFiles) {
            this.holidayFiles = holidayFiles;
        }
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getDefaultCalendar() {
        return defaultCalendar;
    }

    public void setDefaultCalendar(String defaultCalendar) {
        this.defaultCalendar = defaultCalendar;
    }

    public Map<String, Calendar> getCalendars() {
        return calendars;
    }
}
