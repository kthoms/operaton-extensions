/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.bpmnlint.rules;

import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Optional;
import javax.xml.datatype.DatatypeConfigurationException;
import javax.xml.datatype.DatatypeFactory;

/**
 * Validates timer definitions. With the engine on the classpath (always the case inside an engine, see
 * {@link #engineAvailable()}) the text goes through the engine's own timer parsing ({@link EngineTimers}), so the
 * rule accepts exactly what the engine accepts, for the Operaton version that is running. Without an engine
 * (standalone linting) an approximation is used: durations through {@code javax.xml.datatype} (plus {@code PnW}),
 * repeating intervals like {@code DurationHelper}, cron by field count, dates as {@code java.time} ISO date-time or
 * date; it is stricter than the engine's Joda parser for partial forms (such as {@code 2026-12-31T23}) and more
 * lenient for an offset followed by a zone id ({@code +01:00[Europe/Berlin]}). Each method returns the problem, or empty when the text is valid.
 */
final class Iso8601 {

    private static final String WEEKS = "P\\d+W";

    private static final boolean ENGINE = engineClassesPresent();

    private Iso8601() {}

    private static boolean engineClassesPresent() {
        try {
            Class.forName(
                    "org.operaton.bpm.engine.impl.calendar.CycleBusinessCalendar",
                    false,
                    Iso8601.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException e) {
            // standalone use without an engine on the classpath: the approximation below is used, see the class doc
            return false;
        }
    }

    /** Whether the engine's timer parsers are used (the engine is on the classpath). */
    static boolean engineAvailable() {
        return ENGINE;
    }

    static Optional<String> duration(String text) {
        return ENGINE ? EngineTimers.duration(text) : durationFallback(text);
    }

    static Optional<String> dateTime(String text) {
        return ENGINE ? EngineTimers.date(text) : dateTimeFallback(text);
    }

    static Optional<String> cycle(String text) {
        return ENGINE ? EngineTimers.cycle(text) : cycleFallback(text);
    }

    static Optional<String> durationFallback(String text) {
        if (!text.startsWith("P")) {
            return Optional.of("'" + text + "' is not an ISO 8601 duration (it must start with P, for example PT30M)");
        }
        if (text.matches(WEEKS)) {
            return Optional.empty();
        }
        try {
            DatatypeFactory.newInstance().newDuration(text);
            return Optional.empty();
        } catch (IllegalArgumentException e) {
            return Optional.of("'" + text + "' is not an ISO 8601 duration (for example P1DT12H or PT30M)");
        } catch (DatatypeConfigurationException e) {
            throw new IllegalStateException("no javax.xml.datatype implementation to validate durations", e);
        }
    }

    static Optional<String> dateTimeFallback(String text) {
        try {
            DateTimeFormatter.ISO_DATE_TIME.parse(text);
            return Optional.empty();
        } catch (DateTimeParseException e) {
            try {
                DateTimeFormatter.ISO_DATE.parse(text);
                return Optional.empty();
            } catch (DateTimeParseException ignoredDateOnlyAttempt) {
                return Optional.of("'" + text + "' is not an ISO 8601 date and time (for example 2026-12-31T23:59:00 or"
                        + " 2026-12-31T23:59:00Z)");
            }
        }
    }

    /** A time cycle: repeating interval ({@code R3/PT10H}, {@code R/2026-01-01T00:00:00/P1D}) or a cron expression. */
    static Optional<String> cycleFallback(String text) {
        if (!text.startsWith("R")) {
            int fields = text.trim().split("\\s+").length;
            if (fields < 6 || fields > 7) {
                return Optional.of("'" + text + "' is neither an ISO 8601 repeating interval (R3/PT10H) nor a cron"
                        + " expression with 6 or 7 fields (0 0/5 * * * ?)");
            }
            return Optional.empty();
        }
        String[] parts = text.split("/", -1);
        if (parts.length > 3) {
            return Optional.of(
                    "'" + text + "' has too many parts, expected R[n]/<duration> or R[n]/<start>/<duration>");
        }
        if (!parts[0].matches("R\\d*")) {
            return Optional.of("'" + parts[0] + "' is not a repetition count, expected R or R<number> such as R3");
        }
        if (parts.length < 2) {
            return Optional.of("'" + text + "' has no interval, expected R[n]/<duration>");
        }
        if (parts[1].startsWith("P")) {
            Optional<String> problem = durationFallback(parts[1]);
            if (problem.isEmpty() && parts.length == 3) {
                problem = dateTimeFallback(parts[2]);
            }
            return problem;
        }
        if (parts.length < 3) {
            return Optional.of("'" + text + "' has a start but no duration or end, expected R[n]/<start>/<duration>");
        }
        Optional<String> start = dateTimeFallback(parts[1]);
        if (start.isPresent()) {
            return start;
        }
        return parts[2].startsWith("P") ? durationFallback(parts[2]) : dateTimeFallback(parts[2]);
    }
}
