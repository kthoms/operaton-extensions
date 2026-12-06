/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.businesscalendar;

import java.time.LocalDate;

/** A rule that marks calendar dates as non-working days. Implementations must be immutable and thread-safe. */
@FunctionalInterface
public interface Holiday {

    /** Whether the rule marks {@code date} (a date in the calendar's zone) as a holiday. */
    boolean isHoliday(LocalDate date);
}
