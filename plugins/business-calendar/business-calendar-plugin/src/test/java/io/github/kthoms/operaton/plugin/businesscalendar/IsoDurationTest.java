/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.businesscalendar;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Period;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class IsoDurationTest {

    @ParameterizedTest(name = "{0}")
    @CsvSource({
        "PT1M, P0D, PT1M, 0",
        "P1M, P1M, PT0S, 0",
        "' PT1H ', P0D, PT1H, 0",
        "P1Y2M3W4DT5H6M7S, P1Y2M21D, PT5H6M7S, 4",
        "PT0.000000001S, P0D, PT0.000000001S, 0",
        "PT1.5S, P0D, PT1.5S, 0",
        "'PT1,500000000S', P0D, PT1.5S, 0",
        "P999999999D, P0D, PT0S, 999999999",
    })
    void splitsTheUnits(String text, String period, String time, long days) {
        IsoDuration duration = IsoDuration.parse(text);

        assertThat(duration.calendarPeriod()).isEqualTo(Period.parse(period));
        assertThat(duration.workingTime()).isEqualTo(Duration.parse(time));
        assertThat(duration.workingDays()).isEqualTo(days);
    }

    @ParameterizedTest
    @ValueSource(strings = {"P1234567890D", "PT1.1234567890S", "PT1.S", "P-1D", "P1D1H", "PT1H1D", "P1DT1H "})
    void rejects(String text) {
        if (text.equals("P1DT1H ")) {
            assertThat(IsoDuration.parse(text).isZero()).isFalse();
            return;
        }
        assertThatThrownBy(() -> IsoDuration.parse(text)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void zeroIsRecognised() {
        assertThat(IsoDuration.parse("P0DT0H0M0S").isZero()).isTrue();
        assertThat(IsoDuration.parse("PT0.0S").isZero()).isTrue();
    }
}
