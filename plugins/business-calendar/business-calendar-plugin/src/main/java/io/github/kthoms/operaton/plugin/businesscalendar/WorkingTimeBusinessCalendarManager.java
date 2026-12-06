/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.businesscalendar;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.impl.calendar.BusinessCalendar;
import org.operaton.bpm.engine.impl.calendar.BusinessCalendarManager;
import org.operaton.bpm.engine.impl.calendar.CycleBusinessCalendar;
import org.operaton.bpm.engine.impl.calendar.DueDateBusinessCalendar;
import org.operaton.bpm.engine.impl.calendar.DurationBusinessCalendar;

/**
 * The engine's {@link BusinessCalendarManager} with working-time aware calendars for the types {@code duration}
 * (timer durations) and {@code dueDate} (timer dates and task due and follow-up dates). The {@code cycle} calendar keeps the engine's
 * behaviour (cycle timers stay wall-clock) but rejects a calendar selector with a clear message; every other
 * reference is answered by the manager that was installed before.
 *
 * <p>This class and the calendars it wraps are Operaton engine internals ({@code org.operaton.bpm.engine.impl}), not
 * stable API: the build verifies them on every declared minor, a new minor is claimed only after it passes.
 *
 * <p>The engine asks the manager by calendar type only (see {@code TimerDeclarationImpl#resolveAndSetDuedate} and
 * {@code TaskDecorator#getBusinessCalender}), so which {@link WorkingCalendar} applies is decided from the expression.
 */
public final class WorkingTimeBusinessCalendarManager implements BusinessCalendarManager {

    private final BusinessCalendarManager original;
    private final WorkingCalendars calendars;
    private final Map<String, BusinessCalendar> replaced;

    /**
     * @param original the manager the engine configured, asked for every reference this class does not replace
     * @throws IllegalStateException if the original has no {@code duration} or {@code dueDate} calendar to fall back to
     */
    public WorkingTimeBusinessCalendarManager(BusinessCalendarManager original, WorkingCalendars calendars) {
        this.original = Objects.requireNonNull(original, "original");
        this.calendars = Objects.requireNonNull(calendars, "calendars");
        Map<String, BusinessCalendar> wrapped = new HashMap<>();
        wrapped.put(DurationBusinessCalendar.NAME, wrap(DurationBusinessCalendar.NAME));
        wrapped.put(DueDateBusinessCalendar.NAME, wrap(DueDateBusinessCalendar.NAME));
        BusinessCalendar cycle = guardCycle();
        if (cycle != null) {
            wrapped.put(CycleBusinessCalendar.NAME, cycle);
        }
        this.replaced = Map.copyOf(wrapped);
    }

    public WorkingCalendars calendars() {
        return calendars;
    }

    @Override
    public BusinessCalendar getBusinessCalendar(String businessCalendarRef) {
        BusinessCalendar wrapped = replaced.get(businessCalendarRef);
        return wrapped != null ? wrapped : original.getBusinessCalendar(businessCalendarRef);
    }

    /**
     * The engine casts its {@code cycle} calendar to {@link CycleBusinessCalendar}, so the guard is a subclass. A
     * custom cycle calendar of the host is left alone, and a host without a {@code cycle} calendar stays without one
     * (the engine fails on a cycle timer exactly as it would without the plugin).
     */
    private BusinessCalendar guardCycle() {
        BusinessCalendar delegate = original.getBusinessCalendar(CycleBusinessCalendar.NAME);
        if (delegate != null && delegate.getClass() == CycleBusinessCalendar.class) {
            return new WallClockCycleBusinessCalendar();
        }
        return delegate;
    }

    private BusinessCalendar wrap(String type) {
        BusinessCalendar delegate = original.getBusinessCalendar(type);
        if (delegate == null) {
            throw new IllegalStateException("the engine's business calendar manager has no '" + type
                    + "' calendar to fall back to, the business calendar plugin cannot wrap it");
        }
        return new WorkingTimeBusinessCalendar(type, delegate, calendars);
    }
}
