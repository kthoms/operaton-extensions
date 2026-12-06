/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.businesscalendar;

import java.time.Duration;
import java.time.Period;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * An ISO 8601 duration split into the part that is applied as calendar arithmetic (years, months, weeks) and the parts
 * that count working time (days as working days, hours, minutes and seconds as working time). Negative durations and
 * fractions other than on the seconds are rejected.
 */
record IsoDuration(Period calendarPeriod, long workingDays, Duration workingTime) {

    private static final Pattern PATTERN = Pattern.compile("P(?:(\\d{1,9})Y)?(?:(\\d{1,9})M)?(?:(\\d{1,9})W)?"
            + "(?:(\\d{1,9})D)?(?:T(?:(\\d{1,9})H)?(?:(\\d{1,9})M)?(?:(\\d{1,9})(?:[.,](\\d{1,9}))?S)?)?");

    static IsoDuration parse(String text) {
        Objects.requireNonNull(text, "text");
        Matcher m = PATTERN.matcher(text.strip());
        if (!m.matches()) {
            throw new IllegalArgumentException("'" + text + "' is not a supported ISO 8601 duration "
                    + "(PnYnMnWnDTnHnMnS with whole numbers, seconds may have a fraction)");
        }
        boolean anyDate = false;
        for (int g = 1; g <= 4; g++) {
            anyDate |= m.group(g) != null;
        }
        boolean anyTime = false;
        for (int g = 5; g <= 7; g++) {
            anyTime |= m.group(g) != null;
        }
        if (!anyDate && !anyTime) {
            throw new IllegalArgumentException("'" + text + "' is a duration without any amount");
        }
        if (text.strip().endsWith("T")) {
            throw new IllegalArgumentException("'" + text + "' has a time designator without a time amount");
        }
        Period period = Period.of(number(m, 1), number(m, 2), 0).plusDays(7L * number(m, 3));
        long days = number(m, 4);
        long nanos = m.group(8) == null ? 0 : Long.parseLong((m.group(8) + "000000000").substring(0, 9));
        Duration time = Duration.ofHours(number(m, 5))
                .plusMinutes(number(m, 6))
                .plusSeconds(number(m, 7))
                .plusNanos(nanos);
        return new IsoDuration(period, days, time);
    }

    boolean isZero() {
        return calendarPeriod.isZero() && workingDays == 0 && workingTime.isZero();
    }

    private static int number(Matcher m, int group) {
        return m.group(group) == null ? 0 : Integer.parseInt(m.group(group));
    }
}
