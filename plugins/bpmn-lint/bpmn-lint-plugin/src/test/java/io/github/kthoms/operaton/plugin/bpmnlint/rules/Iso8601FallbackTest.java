/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.bpmnlint.rules;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The approximation used for standalone linting without an engine on the classpath. The engine is on this test
 * classpath, so the rule itself always takes the engine path; these tests call the fallback directly, including the
 * deviations from the engine that the README documents.
 */
class Iso8601FallbackTest {

    @Test
    void theEnginePathIsActiveWhenTheEngineIsOnTheClasspath() {
        assertThat(Iso8601.engineAvailable()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"PT30M", "P1DT12H", "P2W", "P1Y2M3DT4H5M6S", "PT0.5S"})
    void acceptsDurations(String text) {
        assertThat(Iso8601.durationFallback(text)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"30 minutes", "PT", "P", "pt30m", "P1.5D", "PT-5M", "R3/PT10H"})
    void rejectsDurations(String text) {
        assertThat(Iso8601.durationFallback(text)).isPresent();
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-12-31T23:59:00", "2026-12-31T23:59:00Z", "2026-12-31T23:59:00+01:00", "2026-12-31"})
    void acceptsDates(String text) {
        assertThat(Iso8601.dateTimeFallback(text)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"31.12.2026", "2026-13-01T00:00:00", "tomorrow", "2026-12-31 23:59:00", "2026-12-31T25:00:00"})
    void rejectsDates(String text) {
        assertThat(Iso8601.dateTimeFallback(text)).isPresent();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "R3/PT10H",
                "R/P1D",
                "R5/2026-01-01T08:00:00/P1D",
                "R/P1D/2026-12-31T00:00:00",
                "0 0/5 * * * ?",
                "0 0 12 * * ?"
            })
    void acceptsCycles(String text) {
        assertThat(Iso8601.cycleFallback(text)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"every day", "R3", "Rx/PT1H", "R3/10 minutes", "R3/2026-01-01T08:00:00", "R3/PT1H/PT1H", "* * *"
            })
    void rejectsCycles(String text) {
        assertThat(Iso8601.cycleFallback(text)).isPresent();
    }

    /** The documented deviations from the engine (README, Usage): the engine decides inside an engine. */
    @Test
    void isStricterThanTheEngineForPartialDatesAndMoreLenientForOffsetWithZoneId() {
        assertThat(Iso8601.dateTimeFallback("2026-12-31T23")).isPresent();
        assertThat(Iso8601.dateTimeFallback("2026-12")).isPresent();
        assertThat(Iso8601.dateTimeFallback("2026-12-31T23:59:00+01:00[Europe/Berlin]"))
                .isEmpty();
        // and the cron check is by field count only
        assertThat(Iso8601.cycleFallback("0 0 12 * * ? 2027")).isEmpty();
        assertThat(Iso8601.cycleFallback("a b c d e f")).isEmpty();
    }
}
