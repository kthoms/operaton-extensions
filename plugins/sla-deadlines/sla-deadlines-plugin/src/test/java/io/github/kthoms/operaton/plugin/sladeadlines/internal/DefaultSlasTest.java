/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.sladeadlines.SlaDeadlinesException;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DefaultSlasTest {

    @Test
    void parsesOneKeyPerLineAndSkipsBlankLinesAndComments() {
        Map<String, String> parsed = DefaultSlas.parseLines("""
                # support
                support-ticket = PT4H

                  order.process=P2D
                """);

        assertThat(parsed).containsExactly(Map.entry("support-ticket", "PT4H"), Map.entry("order.process", "P2D"));
    }

    @Test
    void noTextMeansNoDefaults() {
        assertThat(DefaultSlas.parseLines(null)).isEmpty();
        assertThat(DefaultSlas.parseLines("")).isEmpty();
    }

    @Test
    void anEmptyKeyIsRefusedWithTheLineNumber() {
        assertThatThrownBy(() -> DefaultSlas.parseLines("a=PT1H\n=PT2H"))
                .isInstanceOf(SlaDeadlinesException.class)
                .hasMessageContaining("defaultSlasLines line 2");
    }

    @Test
    void aDuplicateKeyIsRefused() {
        assertThatThrownBy(() -> DefaultSlas.parseLines("a=PT1H\na=PT2H"))
                .isInstanceOf(SlaDeadlinesException.class)
                .hasMessageContaining("defaultSlasLines line 2: process definition key 'a' has two default SLAs");
    }
}
