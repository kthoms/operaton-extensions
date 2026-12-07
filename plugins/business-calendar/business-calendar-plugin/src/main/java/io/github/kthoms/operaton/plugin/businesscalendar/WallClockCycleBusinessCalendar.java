/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.businesscalendar;

import java.util.Date;
import org.operaton.bpm.engine.impl.calendar.CycleBusinessCalendar;

/**
 * The engine's cycle calendar, unchanged except that a calendar selector is refused with a message that says why:
 * cycle timers (cron, {@code R3/PT1H}) are wall-clock. A subclass because the engine casts the calendar of the
 * {@code cycle} type to {@link CycleBusinessCalendar}.
 */
final class WallClockCycleBusinessCalendar extends CycleBusinessCalendar {

    @Override
    public Date resolveDuedate(String duedateDescription, Date startDate, long repeatOffset) {
        if (duedateDescription.strip().startsWith("@")) {
            throw new BusinessCalendarException("cannot resolve cycle '" + duedateDescription
                    + "': cycle timers are wall-clock, a business calendar cannot be selected for them");
        }
        return super.resolveDuedate(duedateDescription, startDate, repeatOffset);
    }
}
