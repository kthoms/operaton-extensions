/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.bpmnlint.rules;

import java.util.Optional;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.impl.calendar.CycleBusinessCalendar;
import org.operaton.bpm.engine.impl.calendar.DueDateBusinessCalendar;
import org.operaton.bpm.engine.impl.calendar.DurationBusinessCalendar;

/**
 * Parses timer definitions with the engine's own business calendars, the ones it uses to create the timer job
 * ({@code TimerDeclarationImpl}: dueDate for timeDate, duration for timeDuration, cycle for timeCycle). Loads engine
 * classes, so it is only touched when {@link Iso8601#engineAvailable()} is true.
 */
final class EngineTimers {

    private EngineTimers() {}

    /** The engine's rejection of a timeDate text, or empty when it accepts it. */
    static Optional<String> date(String text) {
        return run(text, () -> new DueDateBusinessCalendar().resolveDuedate(text));
    }

    /** The engine's rejection of a timeDuration text, or empty when it accepts it. */
    static Optional<String> duration(String text) {
        return run(text, () -> new DurationBusinessCalendar().resolveDuedate(text));
    }

    /** The engine's rejection of a timeCycle text, or empty when it accepts it. */
    static Optional<String> cycle(String text) {
        return run(text, () -> new CycleBusinessCalendar().resolveDuedate(text));
    }

    /**
     * Only a {@link ProcessEngineException} (what the calendars throw for text they cannot parse) is a verdict on the
     * model; any other exception is a defect or an environment problem and propagates.
     */
    private static Optional<String> run(String text, Runnable parse) {
        try {
            parse.run();
            return Optional.empty();
        } catch (ProcessEngineException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            String detail = cause.getMessage() != null
                    ? cause.getMessage()
                    : cause.getClass().getSimpleName();
            return Optional.of("'" + text + "' is rejected by the engine's timer parser (" + detail + ")");
        }
    }
}
