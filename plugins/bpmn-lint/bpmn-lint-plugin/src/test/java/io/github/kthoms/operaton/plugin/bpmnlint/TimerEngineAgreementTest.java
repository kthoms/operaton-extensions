/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.bpmnlint;

import static io.github.kthoms.operaton.plugin.bpmnlint.Models.flagged;
import static io.github.kthoms.operaton.plugin.bpmnlint.Models.model;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.bpmnlint.rules.TimerIso8601Rule;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.operaton.bpm.engine.impl.calendar.CycleBusinessCalendar;
import org.operaton.bpm.engine.impl.calendar.DueDateBusinessCalendar;
import org.operaton.bpm.engine.impl.calendar.DurationBusinessCalendar;

/**
 * The timer rule must flag exactly what the engine's own timer parsing rejects, on every Operaton version the build
 * runs against. Each input is run through the engine calendars directly and through the rule, and both must agree;
 * the explicit expectations pin the forms where a hand-written parser would differ from the engine's Joda and
 * DurationHelper parsing.
 */
class TimerEngineAgreementTest {

    private static final String ID = TimerIso8601Rule.ID;

    private static boolean engineAccepts(Consumer<String> parser, String text) {
        try {
            parser.accept(text);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static boolean ruleAccepts(String kind, String text) {
        String timer = "<bpmn:intermediateCatchEvent id=\"wait\" name=\"Wait\"><bpmn:timerEventDefinition><bpmn:" + kind
                + ">" + text + "</bpmn:" + kind + "></bpmn:timerEventDefinition></bpmn:intermediateCatchEvent>";
        return flagged(ID, model(timer)).isEmpty();
    }

    static Stream<Arguments> dates() {
        return Stream.of(
                        "2026-12-31T23:59:00",
                        "2026-12-31T23:59:00Z",
                        "2026-12-31T23:59:00+01:00",
                        "2026-12-31T23:59:00.123Z",
                        "2026-12-31T23:59",
                        "2026-12-31T23",
                        "2026-12-31",
                        "2026-12",
                        "2026",
                        "2026-12-31T23:59:00[Europe/Berlin]",
                        "2026-12-31T23:59:00+01:00[Europe/Berlin]",
                        "2026-12-31 23:59:00",
                        "2026-13-01T00:00:00",
                        "2026-02-30T00:00:00",
                        "2026-12-31T25:00:00",
                        "20261231T235900Z",
                        "31.12.2026",
                        "tomorrow",
                        "P1D",
                        "PT30M",
                        "")
                .map(Arguments::of);
    }

    static Stream<Arguments> durations() {
        return Stream.of(
                        "PT30M",
                        "P1DT12H",
                        "P2W",
                        "P2W1D",
                        "P1Y2M3DT4H5M6S",
                        "PT0.5S",
                        "PT0,5S",
                        "P1.5D",
                        "PT-5M",
                        "-PT5M",
                        "P",
                        "PT",
                        "pt30m",
                        "30 minutes",
                        "2026-12-31T23:59:00",
                        "R3/PT10H")
                .map(Arguments::of);
    }

    static Stream<Arguments> cycles() {
        return Stream.of(
                        "R3/PT10H",
                        "R/P1D",
                        "R0/PT1H",
                        "R5/2026-01-01T08:00:00/P1D",
                        "R5/2026-01-01T08:00/P1D",
                        "R5/2026-01-01T23/P1D",
                        "R2/2026-01-01T08:00:00/2026-01-02T08:00:00",
                        "R/P1D/2026-12-31T00:00:00",
                        "R3/PT1H/PT1H",
                        "R3/PT1H/2026-01-01T08:00:00/PT1H",
                        "R3",
                        "R",
                        "Rx/PT1H",
                        "R-1/PT1H",
                        "R3/2026-01-01T08:00:00",
                        "R3/P2W",
                        "0 0/5 * * * ?",
                        "0 0 12 * * ? 2027",
                        "0 0 12 * * ?",
                        "0 0 12 ? * MON-FRI",
                        "*/5 * * * *",
                        "0 0 25 * * ?",
                        "* * *",
                        "every day",
                        "PT10H")
                .map(Arguments::of);
    }

    @ParameterizedTest
    @MethodSource("dates")
    void timeDateAgreesWithTheEngine(String text) {
        assertThat(ruleAccepts("timeDate", text))
                .as("timeDate '%s'", text)
                .isEqualTo(!text.isEmpty() && engineAccepts(new DueDateBusinessCalendar()::resolveDuedate, text));
    }

    @ParameterizedTest
    @MethodSource("durations")
    void timeDurationAgreesWithTheEngine(String text) {
        assertThat(ruleAccepts("timeDuration", text))
                .as("timeDuration '%s'", text)
                .isEqualTo(engineAccepts(new DurationBusinessCalendar()::resolveDuedate, text));
    }

    @ParameterizedTest
    @MethodSource("cycles")
    void timeCycleAgreesWithTheEngine(String text) {
        assertThat(ruleAccepts("timeCycle", text))
                .as("timeCycle '%s'", text)
                .isEqualTo(engineAccepts(new CycleBusinessCalendar()::resolveDuedate, text));
    }

    @Test
    void theRuleUsesTheEngineParsersAndNotAnApproximation() {
        // Joda's lenient parser accepts partial dates that java.time rejects, and rejects zone ids that java.time
        // accepts
        // if one of these fails, a pinned Operaton minor changed its timer parser: the rule follows the engine
        assertThat(ruleAccepts("timeDate", "2026-12-31T23")).isTrue();
        assertThat(ruleAccepts("timeDate", "2026-12")).isTrue();
        assertThat(ruleAccepts("timeDate", "2026-12-31T23:59:00[Europe/Berlin]"))
                .isFalse();
        assertThat(ruleAccepts("timeDuration", "P2W")).isTrue();
        assertThat(ruleAccepts("timeCycle", "R/P1D")).isTrue();
        assertThat(ruleAccepts("timeCycle", "0 0/5 * * * ?")).isTrue();
        assertThat(ruleAccepts("timeCycle", "R3")).isFalse();
    }

    @Test
    void theTableCoversAcceptedAndRejectedInputsOfEveryKind() {
        assertThat(dates().map(a -> (String) a.get()[0])
                        .filter(t -> ruleAccepts("timeDate", t))
                        .count())
                .isBetween(3L, 20L);
        assertThat(dates().map(a -> (String) a.get()[0])
                        .filter(t -> !ruleAccepts("timeDate", t))
                        .count())
                .isGreaterThan(3);
        assertThat(durations()
                        .map(a -> (String) a.get()[0])
                        .filter(t -> ruleAccepts("timeDuration", t))
                        .count())
                .isGreaterThan(3);
        assertThat(durations()
                        .map(a -> (String) a.get()[0])
                        .filter(t -> !ruleAccepts("timeDuration", t))
                        .count())
                .isGreaterThan(3);
        assertThat(cycles().map(a -> (String) a.get()[0])
                        .filter(t -> ruleAccepts("timeCycle", t))
                        .count())
                .isGreaterThan(3);
        assertThat(cycles().map(a -> (String) a.get()[0])
                        .filter(t -> !ruleAccepts("timeCycle", t))
                        .count())
                .isGreaterThan(3);
    }
}
