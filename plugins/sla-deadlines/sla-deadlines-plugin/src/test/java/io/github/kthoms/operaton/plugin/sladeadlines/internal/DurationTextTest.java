/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.sladeadlines.SlaDeadlinesException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class DurationTextTest {

    @ParameterizedTest
    @ValueSource(
            strings = {"PT4H", "P2D", "P1DT12H", "PT30M", "PT45S", "P1W", "P1Y2M3DT4H5M6S", "@support:PT8H", "PT0S"})
    void acceptsIsoDurationsWithWholeNumbersAndACalendarSelector(String text) {
        assertThat(DurationText.require(text, "test")).isEqualTo(text);
    }

    @Test
    void stripsSurroundingBlanks() {
        assertThat(DurationText.require("  PT4H\n", "test")).isEqualTo("PT4H");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                " ",
                "4h",
                "PT",
                "P",
                "P1DT",
                "PT1.5H",
                "-PT1H",
                "R3/PT1H",
                "2026-01-01T10:00:00",
                "PT1H extra",
                "@:PT1H",
                "@a b:PT1H",
                "pt4h",
                "PT1234567H"
            })
    void rejectsEverythingElse(String text) {
        assertThatThrownBy(() -> DurationText.require(text, "where"))
                .isInstanceOf(SlaDeadlinesException.class)
                .hasMessageStartingWith("where: ");
    }

    @Test
    void rejectsATextLongerThanTheBound() {
        String text = "@" + "c".repeat(40) + ":P1Y1M1W1DT1H1M1S" + "0".repeat(20);

        assertThatThrownBy(() -> DurationText.require(text, "where"))
                .isInstanceOf(SlaDeadlinesException.class)
                .hasMessageContaining("longer than " + DurationText.MAX_LENGTH + " characters");
    }

    @Test
    void rejectsNull() {
        assertThatThrownBy(() -> DurationText.require(null, "where"))
                .isInstanceOf(SlaDeadlinesException.class)
                .hasMessage("where: the duration is empty, expected for example PT4H");
    }

    @ParameterizedTest
    @ValueSource(strings = {"${slaDuration}", "#{sla.duration}", "  ${x}  "})
    void recognisesExpressions(String text) {
        assertThat(DurationText.isExpression(text)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"PT4H", "${unclosed", "x${x}", ""})
    void doesNotTakeOtherTextForAnExpression(String text) {
        assertThat(DurationText.isExpression(text)).isFalse();
    }
}
