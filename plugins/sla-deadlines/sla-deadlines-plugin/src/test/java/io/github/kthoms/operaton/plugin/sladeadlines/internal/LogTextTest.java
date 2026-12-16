/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class LogTextTest {

    @Test
    void plainValuesAreWrittenAsTheyAre() {
        assertThat(LogText.value("T-1001")).isEqualTo("T-1001");
        assertThat(LogText.value("support-ticket")).isEqualTo("support-ticket");
        assertThat(LogText.value("a.b:c/d@e+f")).isEqualTo("a.b:c/d@e+f");
    }

    @Test
    void aMissingValueIsADash() {
        assertThat(LogText.value(null)).isEqualTo("-");
    }

    @Test
    void anEmptyValueIsQuotedSoItIsNotMistakenForAMissingOne() {
        assertThat(LogText.value("")).isEqualTo("\"\"");
    }

    @Test
    void blanksAreQuoted() {
        assertThat(LogText.value("Triage ticket")).isEqualTo("\"Triage ticket\"");
    }

    /** Class guard: no value can end the line or inject a key=value pair. */
    @Test
    void controlCharactersQuotesAndBackslashesAreEscaped() {
        String forged = "x\nA \"q\" \\ \r\t\u0000\u007f";

        String text = LogText.value(forged);

        assertThat(text).isEqualTo("\"x\\u000aA \\\"q\\\" \\\\ \\u000d\\u0009\\u0000\\u007f\"");
        assertThat(text.chars()).noneMatch(c -> c < 0x20 || c == 0x7f);
    }
}
