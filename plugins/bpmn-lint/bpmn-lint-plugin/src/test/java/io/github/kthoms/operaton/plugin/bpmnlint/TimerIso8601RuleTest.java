/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.bpmnlint;

import static io.github.kthoms.operaton.plugin.bpmnlint.Models.flagged;
import static io.github.kthoms.operaton.plugin.bpmnlint.Models.model;
import static io.github.kthoms.operaton.plugin.bpmnlint.Models.report;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.bpmnlint.rules.TimerIso8601Rule;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class TimerIso8601RuleTest {

    private static final String ID = TimerIso8601Rule.ID;

    private static String timer(String kind, String text) {
        return "<bpmn:intermediateCatchEvent id=\"wait\" name=\"Wait\"><bpmn:timerEventDefinition><bpmn:" + kind + ">"
                + text + "</bpmn:" + kind + "></bpmn:timerEventDefinition></bpmn:intermediateCatchEvent>";
    }

    @ParameterizedTest
    @ValueSource(strings = {"PT30M", "P1DT12H", "P2W", "P1Y2M3DT4H5M6S", "PT0.5S", "${delay}", "#{delay}"})
    void acceptsValidDurationsAndExpressions(String duration) {
        assertThat(flagged(ID, model(timer("timeDuration", duration)))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"30 minutes", "PT", "P", "pt30m", "1h", "P1.5D", "PT-5M"})
    void flagsInvalidDurations(String duration) {
        assertThat(flagged(ID, model(timer("timeDuration", duration)))).containsExactly("wait");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "2026-12-31T23:59:00",
                "2026-12-31T23:59:00Z",
                "2026-12-31T23:59:00+01:00",
                "2026-12-31",
                "${due}"
            })
    void acceptsValidDates(String date) {
        assertThat(flagged(ID, model(timer("timeDate", date)))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"31.12.2026", "2026-13-01T00:00:00", "tomorrow", "2026-12-31 23:59:00", "2026-12-31T25:00:00"})
    void flagsInvalidDates(String date) {
        assertThat(flagged(ID, model(timer("timeDate", date)))).containsExactly("wait");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "R3/PT10H",
                "R/P1D",
                "R5/2026-01-01T08:00:00/P1D",
                "R2/2026-01-01T08:00:00/2026-01-02T08:00:00",
                "R/P1D/2026-12-31T00:00:00",
                "0 0/5 * * * ?",
                "${cycle}"
            })
    void acceptsValidCycles(String cycle) {
        assertThat(flagged(ID, model(timer("timeCycle", cycle)))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "every day",
                "R3",
                "Rx/PT1H",
                "R3/10 minutes",
                "R3/2026-01-01T08:00:00",
                "R3/PT1H/PT1H",
                "R3/PT1H/2026-01-01T08:00:00/PT1H",
                "* * *"
            })
    void flagsInvalidCycles(String cycle) {
        assertThat(flagged(ID, model(timer("timeCycle", cycle)))).containsExactly("wait");
    }

    @Test
    void flagsAnEmptyTimerAndNamesTheKind() {
        LintReport report = report(ID, model(timer("timeDuration", "")));

        assertThat(report.findings()).singleElement().satisfies(finding -> {
            assertThat(finding.severity()).isEqualTo(Severity.ERROR);
            assertThat(finding.message()).isEqualTo("Timer timeDuration is empty.");
        });
    }

    @Test
    void reportsTheEventOfABoundaryAndOfAStartTimer() {
        String elements = """
                <bpmn:startEvent id="start" name="Nightly"><bpmn:timerEventDefinition id="startTimer"><bpmn:timeCycle>nightly</bpmn:timeCycle></bpmn:timerEventDefinition></bpmn:startEvent>
                <bpmn:userTask id="task" name="Review"/>
                <bpmn:boundaryEvent id="late" name="Late" attachedToRef="task"><bpmn:timerEventDefinition><bpmn:timeDuration>soon</bpmn:timeDuration></bpmn:timerEventDefinition></bpmn:boundaryEvent>
                """;

        assertThat(flagged(ID, model(elements))).containsExactly("start", "late");
    }
}
