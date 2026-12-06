/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.businesscalendar;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngineConfiguration;
import org.operaton.bpm.engine.impl.calendar.BusinessCalendarManager;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * The named {@link WorkingCalendar}s of an engine and the optional default one. Immutable and thread-safe.
 *
 * <p>In a delegate or a test, {@link #of(ProcessEngine)} returns the calendars the plugin registered, for example to
 * compute the working-time deadline that a process will use.
 */
public final class WorkingCalendars {

    /** Reserved selector name: {@code @none:PT30S} is a plain wall-clock duration even with a default calendar. */
    public static final String NONE = "none";

    private final Map<String, WorkingCalendar> calendars;
    private final String defaultName;

    private WorkingCalendars(Map<String, WorkingCalendar> calendars, String defaultName) {
        this.calendars = calendars;
        this.defaultName = defaultName;
    }

    public static Builder builder() {
        return new Builder();
    }

    /**
     * The calendars of a running engine whose configuration has the {@link BusinessCalendarPlugin} applied.
     *
     * @throws IllegalStateException if the plugin is not registered in that engine
     */
    public static WorkingCalendars of(ProcessEngine engine) {
        Objects.requireNonNull(engine, "engine");
        ProcessEngineConfiguration configuration = engine.getProcessEngineConfiguration();
        if (configuration instanceof ProcessEngineConfigurationImpl impl) {
            BusinessCalendarManager manager = impl.getBusinessCalendarManager();
            if (manager instanceof WorkingTimeBusinessCalendarManager working) {
                return working.calendars();
            }
        }
        throw new IllegalStateException("engine '" + engine.getName() + "' has no business calendars: register the "
                + BusinessCalendarPlugin.class.getName() + " as a process engine plugin");
    }

    /**
     * The calendar with this name.
     *
     * @throws IllegalArgumentException if there is none, the message lists the known names
     */
    public WorkingCalendar get(String name) {
        WorkingCalendar calendar = calendars.get(name);
        if (calendar == null) {
            throw new IllegalArgumentException("unknown business calendar '" + name + "', known: " + calendars.keySet()
                    + " (and '" + NONE + "' for wall-clock time)");
        }
        return calendar;
    }

    /** The calendar applied to durations without an {@code @name:} selector, if one is configured. */
    public Optional<WorkingCalendar> defaultCalendar() {
        return Optional.ofNullable(defaultName).map(calendars::get);
    }

    public Set<String> names() {
        return calendars.keySet();
    }

    /** Collects calendars; {@link #build()} fails when none was added or the default is not among them. */
    public static final class Builder {

        private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_-]+");

        private final Map<String, WorkingCalendar> calendars = new LinkedHashMap<>();
        private String defaultName;

        private Builder() {}

        public Builder add(WorkingCalendar calendar) {
            Objects.requireNonNull(calendar, "calendar");
            if (calendar.name().equals(NONE)) {
                throw new IllegalArgumentException("'" + NONE + "' is reserved for wall-clock time");
            }
            if (!NAME.matcher(calendar.name()).matches()) {
                throw new IllegalArgumentException("calendar name '" + calendar.name() + "' is invalid");
            }
            if (calendars.putIfAbsent(calendar.name(), calendar) != null) {
                throw new IllegalArgumentException("calendar '" + calendar.name() + "' is defined twice");
            }
            return this;
        }

        /** The calendar for durations without a selector; null or blank for none (nothing changes unless selected). */
        public Builder defaultCalendar(String name) {
            this.defaultName = name == null || name.isBlank() ? null : name.strip();
            return this;
        }

        public WorkingCalendars build() {
            if (calendars.isEmpty()) {
                throw new IllegalArgumentException("no business calendar is defined");
            }
            if (defaultName != null && !calendars.containsKey(defaultName)) {
                throw new IllegalArgumentException(
                        "default calendar '" + defaultName + "' is not defined, known: " + calendars.keySet());
            }
            return new WorkingCalendars(Collections.unmodifiableMap(new LinkedHashMap<>(calendars)), defaultName);
        }
    }
}
