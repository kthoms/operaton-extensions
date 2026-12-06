/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.businesscalendar;

import java.util.Objects;

/**
 * A due date or timer expression with its optional calendar selector. {@code @support:PT8H} selects the calendar
 * {@code support} for {@code PT8H}; without the prefix {@link #calendarName()} is null and the default applies.
 */
record CalendarSelection(String calendarName, String expression) {

    static CalendarSelection parse(String description) {
        Objects.requireNonNull(description, "description");
        String text = description.strip();
        if (!text.startsWith("@")) {
            return new CalendarSelection(null, description);
        }
        int colon = text.indexOf(':');
        if (colon < 2) {
            throw new IllegalArgumentException(
                    "'" + description + "' has a malformed calendar selector, expected '@<calendar>:<duration>'");
        }
        String name = text.substring(1, colon).strip();
        String expression = text.substring(colon + 1).strip();
        if (expression.isEmpty()) {
            throw new IllegalArgumentException(
                    "'" + description + "' selects calendar '" + name + "' but has no duration");
        }
        return new CalendarSelection(name, expression);
    }
}
