/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.businesscalendar;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class CalendarSelectionTest {

    @ParameterizedTest
    @CsvSource({
        "@a:PT1H, a, PT1H",
        "@ a : PT1H , a, PT1H",
        "@none:P1D, none, P1D",
        "@a:b:PT1H, a, 'b:PT1H'",
    })
    void parsesTheSelector(String text, String name, String expression) {
        assertThat(CalendarSelection.parse(text)).isEqualTo(new CalendarSelection(name, expression));
    }

    @Test
    void leavesTextWithoutSelectorUntouched() {
        assertThat(CalendarSelection.parse(" PT1H ")).isEqualTo(new CalendarSelection(null, " PT1H "));
    }

    @ParameterizedTest
    @ValueSource(strings = {"@:PT1H", "@a", "@a:", "@a: ", "@"})
    void rejectsMalformedSelectors(String text) {
        assertThatThrownBy(() -> CalendarSelection.parse(text))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("'" + text + "'");
    }
}
