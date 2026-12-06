/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.businesscalendar;

import java.io.UncheckedIOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import org.operaton.bpm.engine.impl.calendar.BusinessCalendarManager;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Process engine plugin that makes ISO 8601 durations of timers and task dates count working time.
 *
 * <p>The engine resolves {@code PT8H} in a timer or a task due date through its {@code BusinessCalendarManager}, by
 * the calendar type ({@code duration}, {@code dueDate}, {@code cycle}) alone. The plugin replaces the manager in
 * {@link #postInit} with {@link WorkingTimeBusinessCalendarManager}. Which calendar a duration uses:
 *
 * <ul>
 *   <li>{@code @support:PT8H} in the model selects the calendar {@code support}; {@code @none:PT30S} stays wall-clock;
 *   <li>without a selector the {@code defaultCalendar}, if one is configured; without one, durations behave exactly
 *       as without the plugin, so installing it changes nothing until a model selects a calendar.
 * </ul>
 *
 * <p>Calendars come from {@link #addCalendar}, {@link #setCalendarsResource} and {@link #setCalendarsLines}; the
 * configuration is validated in {@link #preInit}, a missing or invalid calendar fails the engine start. One plugin
 * instance serves one engine.
 */
public class BusinessCalendarPlugin extends AbstractProcessEnginePlugin {

    private static final Logger LOG = LoggerFactory.getLogger(BusinessCalendarPlugin.class);
    private static final String PREFIX = "business-calendar: ";

    private String defaultCalendar;
    private String calendarsLines;
    private String calendarsResource;
    private final List<WorkingCalendar> additionalCalendars = new CopyOnWriteArrayList<>();
    private volatile WorkingCalendars calendars;

    /** Adds a calendar built in code; call before the engine is built. */
    public void addCalendar(WorkingCalendar calendar) {
        additionalCalendars.add(Objects.requireNonNull(calendar, PREFIX + "calendar must not be null"));
    }

    /** Name of the calendar for durations without {@code @name:}; blank for none. */
    public String getDefaultCalendar() {
        return defaultCalendar;
    }

    public void setDefaultCalendar(String defaultCalendar) {
        this.defaultCalendar = defaultCalendar;
    }

    /**
     * Calendars as text for {@code bpm-platform.xml}, which can only pass text: lines of {@code key=value}, see
     * {@link CalendarSettings#parseLines}.
     */
    public void setCalendarsLines(String calendarsLines) {
        this.calendarsLines = calendarsLines;
    }

    public String getCalendarsLines() {
        return calendarsLines;
    }

    /** Location ({@code classpath:/x.properties}, {@code file:/x} or a path) of a file in the format of {@link #setCalendarsLines}. */
    public void setCalendarsResource(String calendarsResource) {
        this.calendarsResource = calendarsResource;
    }

    public String getCalendarsResource() {
        return calendarsResource;
    }

    /**
     * The calendars after {@link #preInit}.
     *
     * @throws IllegalStateException before the engine configuration was initialised
     */
    public WorkingCalendars getCalendars() {
        WorkingCalendars current = calendars;
        if (current == null) {
            throw new IllegalStateException(PREFIX + "the plugin has not been applied to an engine yet");
        }
        return current;
    }

    @Override
    public void preInit(ProcessEngineConfigurationImpl configuration) {
        try {
            calendars = buildCalendars();
        } catch (IllegalArgumentException | UncheckedIOException e) {
            throw new IllegalArgumentException(PREFIX + e.getMessage(), e);
        }
    }

    @Override
    public void postInit(ProcessEngineConfigurationImpl configuration) {
        BusinessCalendarManager current = configuration.getBusinessCalendarManager();
        if (current == null) {
            throw new IllegalStateException(PREFIX + "the engine has no business calendar manager to wrap");
        }
        if (current instanceof WorkingTimeBusinessCalendarManager) {
            throw new IllegalStateException(PREFIX + "the plugin is registered twice in one engine configuration");
        }
        WorkingCalendars installed = getCalendars();
        configuration.setBusinessCalendarManager(new WorkingTimeBusinessCalendarManager(current, installed));
        LOG.info(
                "business calendars {} installed, default calendar: {}",
                installed.names(),
                installed.defaultCalendar().map(WorkingCalendar::name).orElse("none"));
    }

    private WorkingCalendars buildCalendars() {
        Map<String, CalendarSettings> settings = new LinkedHashMap<>();
        if (calendarsResource != null && !calendarsResource.isBlank()) {
            merge(settings, CalendarSettings.parseLines(calendarsResource, ResourceText.read(calendarsResource)));
        }
        if (calendarsLines != null && !calendarsLines.isBlank()) {
            merge(settings, CalendarSettings.parseLines("calendarsLines", calendarsLines));
        }
        WorkingCalendars.Builder builder = WorkingCalendars.builder();
        for (Map.Entry<String, CalendarSettings> entry : settings.entrySet()) {
            builder.add(entry.getValue().toCalendar(entry.getKey()));
        }
        additionalCalendars.forEach(builder::add);
        return builder.defaultCalendar(defaultCalendar).build();
    }

    private static void merge(Map<String, CalendarSettings> into, Map<String, CalendarSettings> more) {
        for (Map.Entry<String, CalendarSettings> entry : more.entrySet()) {
            if (into.putIfAbsent(entry.getKey(), entry.getValue()) != null) {
                throw new IllegalArgumentException(
                        "calendar '" + entry.getKey() + "' is defined in both calendarsResource and calendarsLines");
            }
        }
    }
}
