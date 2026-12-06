/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.businesscalendar;

import java.util.Date;
import java.util.Optional;
import java.util.function.Function;
import org.operaton.bpm.engine.impl.calendar.BusinessCalendar;
import org.operaton.bpm.engine.impl.util.ClockUtil;
import org.operaton.bpm.engine.task.Task;

/**
 * The engine's {@link BusinessCalendar} for the timer types {@code duration} and {@code dueDate} (and so for task due
 * and follow-up dates) with the selected {@link WorkingCalendar} applied to ISO 8601 durations.
 *
 * <p>Absolute dates, and every expression when neither a selector nor a default calendar applies or
 * {@code @none:} selects wall-clock time, go unchanged to the calendar the engine had. When a calendar applies, every
 * other expression is a duration for it and fails loudly if it is not a supported one. Stateless apart from its immutable inputs, safe for the job executor.
 */
final class WorkingTimeBusinessCalendar implements BusinessCalendar {

    private final String type;
    private final BusinessCalendar delegate;
    private final WorkingCalendars calendars;

    WorkingTimeBusinessCalendar(String type, BusinessCalendar delegate, WorkingCalendars calendars) {
        this.type = type;
        this.delegate = delegate;
        this.calendars = calendars;
    }

    @Override
    public Date resolveDuedate(String duedateDescription) {
        return resolve(duedateDescription, null, expression -> delegate.resolveDuedate(expression));
    }

    @Override
    public Date resolveDuedate(String duedateDescription, Date startDate) {
        return resolve(duedateDescription, startDate, expression -> delegate.resolveDuedate(expression, startDate));
    }

    @Override
    public Date resolveDuedate(String duedateDescription, Task task) {
        // like the engine's own calendars, the start is the current time; the task is not consulted
        return resolve(duedateDescription, null, expression -> delegate.resolveDuedate(expression, task));
    }

    private Date resolve(String description, Date startDate, Function<String, Date> engineDefault) {
        CalendarSelection selection;
        Optional<WorkingCalendar> selected;
        try {
            selection = CalendarSelection.parse(description);
            selected = select(selection);
        } catch (IllegalArgumentException e) {
            throw new BusinessCalendarException(
                    "cannot resolve " + type + " '" + description + "': " + e.getMessage(), e);
        }
        if (selected.isEmpty() || isAbsoluteDate(selection.expression())) {
            return engineDefault.apply(selection.expression());
        }
        WorkingCalendar calendar = selected.get();
        Date start = startDate == null ? ClockUtil.getCurrentTime() : startDate;
        try {
            return calendar.plus(start, selection.expression());
        } catch (IllegalArgumentException | IllegalStateException e) {
            throw new BusinessCalendarException(
                    "cannot resolve " + type + " '" + description + "' with business calendar '" + calendar.name()
                            + "': " + e.getMessage(),
                    e);
        }
    }

    /**
     * An absolute date-time starts with the four digits of the year. Everything else is meant as a duration and goes to the
     * calendar, which rejects what is not a supported ISO 8601 duration ({@code -PT1H}, {@code pt1h}, {@code tomorrow}):
     * a duration that cannot be resolved must never turn into wall-clock time.
     */
    private static boolean isAbsoluteDate(String expression) {
        String text = expression.strip();
        return text.length() >= 4 && text.substring(0, 4).chars().allMatch(Character::isDigit);
    }

    private Optional<WorkingCalendar> select(CalendarSelection selection) {
        if (selection.calendarName() == null) {
            return calendars.defaultCalendar();
        }
        if (selection.calendarName().equals(WorkingCalendars.NONE)) {
            return Optional.empty();
        }
        return Optional.of(calendars.get(selection.calendarName()));
    }
}
