/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.confluence.ConfluenceException;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The nesting bound of the JSON reader: 64 levels parse, the 65th is a {@link ConfluenceException}. */
class JsonDepthTest {

    private static String nestedArrays(int levels, String inner) {
        return "[".repeat(levels) + inner + "]".repeat(levels);
    }

    @Test
    void sixtyFourNestedArraysParseAndSixtyFiveAreRefused() {
        Object parsed = Json.read(nestedArrays(64, ""));
        for (int level = 1; level < 64; level++) {
            parsed = ((List<?>) parsed).get(0);
        }
        assertThat(parsed).isEqualTo(List.of());
        assertThat(Json.read(nestedArrays(64, "1"))).isNotNull();

        assertThatThrownBy(() -> Json.read(nestedArrays(65, "")))
                .isInstanceOf(ConfluenceException.class)
                .hasMessageContaining("nesting deeper than 64");
        assertThatThrownBy(() -> Json.read(nestedArrays(65, "1")))
                .isInstanceOf(ConfluenceException.class)
                .hasMessageContaining("nesting deeper than 64");
    }

    @Test
    void sixtyFourNestedObjectsParseAndSixtyFiveAreRefused() {
        String ok = "{\"a\":".repeat(63) + "{}" + "}".repeat(63);
        String tooDeep = "{\"a\":".repeat(64) + "{}" + "}".repeat(64);

        assertThat(Json.read(ok)).isNotNull();
        assertThatThrownBy(() -> Json.read(tooDeep))
                .isInstanceOf(ConfluenceException.class)
                .hasMessageContaining("nesting deeper than 64");
    }

    @Test
    void aHugeNestingIsAConfluenceExceptionNeverAStackOverflow() {
        assertThatThrownBy(() -> Json.read(nestedArrays(200_000, "")))
                .isInstanceOf(ConfluenceException.class)
                .hasMessageContaining("nesting deeper than 64");
    }
}
