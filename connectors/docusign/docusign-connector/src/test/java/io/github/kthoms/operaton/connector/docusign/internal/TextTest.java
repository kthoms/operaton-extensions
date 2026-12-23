/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class TextTest {

    @ParameterizedTest(name = "[{index}] {0}")
    @CsvSource(delimiter = '|', textBlock = """
                    plain text is kept | abc | 10 | abc
                    exactly the limit is kept | abcde | 5 | abcde
                    one over the limit is cut | abcdef | 5 | abcde
                    a single character | x | 1 | x
                    """)
    void lengthsAreExactAtTheBoundary(String name, String value, int max, String expected) {
        assertThat(Text.clean(value, max)).isEqualTo(expected);
    }

    @ParameterizedTest(name = "[{index}] control char {0}")
    @CsvSource({"0", "9", "10", "13", "27", "31", "127"})
    void everyControlCharacterIsReplaced(int codePoint) {
        String c = String.valueOf((char) codePoint);
        assertThat(Text.clean("a" + c + "b", 10)).isEqualTo("a_b");
    }

    @ParameterizedTest(name = "[{index}] kept char {0}")
    @CsvSource({"32", "65", "126", "160", "233"})
    void printableCharactersAreKept(int codePoint) {
        String c = String.valueOf((char) codePoint);
        assertThat(Text.clean("a" + c + "b", 10)).isEqualTo("a" + c + "b");
    }

    @org.junit.jupiter.api.Test
    void aForgedLogLineIsOneLine() {
        assertThat(Text.clean("x\r\nWARN forged\n", 100)).isEqualTo("x__WARN forged_");
    }

    @org.junit.jupiter.api.Test
    void replacementHappensBeforeTheCutSoNothingPastTheLimitSurvives() {
        assertThat(Text.clean("ab\ncd", 3)).isEqualTo("ab_");
    }

    @org.junit.jupiter.api.Test
    void nullAndAnEmptyLimitAreRefused() {
        assertThatThrownBy(() -> Text.clean(null, 5)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Text.clean("a", 0)).isInstanceOf(IllegalArgumentException.class);
    }
}
