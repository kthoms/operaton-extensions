/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.datatransform.transform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The bounds of every limit: the boundary itself passes, one beyond fails with the property named. */
class SettingsTest {

    private static final Set<ExpressionSource> ALL = EnumSet.allOf(ExpressionSource.class);

    private static Settings with(long input, long output, int expression, long millis, int depth, int stringLimit) {
        return new Settings(input, output, expression, millis, depth, stringLimit, ALL);
    }

    @Test
    void defaultsAreValidAndDoNotAllowVariableExpressions() {
        Settings defaults = Settings.defaults();

        assertThat(defaults.maxInputBytes()).isEqualTo(5L * 1024 * 1024);
        assertThat(defaults.maxOutputBytes()).isEqualTo(5L * 1024 * 1024);
        assertThat(defaults.maxExpressionBytes()).isEqualTo(256 * 1024);
        assertThat(defaults.maxEvaluationMillis()).isEqualTo(10_000);
        assertThat(defaults.maxRecursionDepth()).isEqualTo(250);
        assertThat(defaults.stringVariableLimit()).isEqualTo(2000);
        assertThat(defaults.expressionSources())
                .containsExactlyInAnyOrder(ExpressionSource.INLINE, ExpressionSource.DEPLOYMENT);
    }

    @Test
    void theBoundariesPass() {
        assertThat(with(1, 1, 1, 1, 1, 1)).isNotNull();
        assertThat(with(Integer.MAX_VALUE - 8L, Integer.MAX_VALUE - 8L, 16 * 1024 * 1024, 3_600_000, 1000, 4000))
                .isNotNull();
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({
        "maxInputBytes,0,1,1,1,1,1",
        "maxInputBytes,2147483640,1,1,1,1,1",
        "maxOutputBytes,1,0,1,1,1,1",
        "maxOutputBytes,1,2147483640,1,1,1,1",
        "maxExpressionBytes,1,1,0,1,1,1",
        "maxExpressionBytes,1,1,16777217,1,1,1",
        "maxEvaluationMillis,1,1,1,0,1,1",
        "maxEvaluationMillis,1,1,1,3600001,1,1",
        "maxRecursionDepth,1,1,1,1,0,1",
        "maxRecursionDepth,1,1,1,1,1001,1",
        "stringVariableLimit,1,1,1,1,1,0",
        "stringVariableLimit,1,1,1,1,1,4001",
    })
    void oneBeyondTheBoundaryFailsNamingTheLimit(
            String name, long input, long output, int expression, long millis, int depth, int stringLimit) {
        assertThatThrownBy(() -> with(input, output, expression, millis, depth, stringLimit))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith(name + " must be between 1 and ");
    }

    @Test
    void atLeastOneExpressionSourceIsRequired() {
        assertThatThrownBy(() -> new Settings(1, 1, 1, 1, 1, 1, Set.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("expressionSources must name at least one");
        assertThatThrownBy(() -> new Settings(1, 1, 1, 1, 1, 1, null)).isInstanceOf(IllegalArgumentException.class);
    }
}
