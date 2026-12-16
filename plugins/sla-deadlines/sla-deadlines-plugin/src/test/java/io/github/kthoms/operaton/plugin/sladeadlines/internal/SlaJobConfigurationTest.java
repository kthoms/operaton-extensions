/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.sladeadlines.SlaDeadlinesException;
import org.junit.jupiter.api.Test;

class SlaJobConfigurationTest {

    @Test
    void aConfigurationSurvivesTheRoundTrip() {
        SlaJobConfiguration configuration = new SlaJobConfiguration("resolution", "1504", "PT24H");

        assertThat(SlaJobConfiguration.parse(configuration.toCanonicalString())).isEqualTo(configuration);
        assertThat(configuration.toCanonicalString()).isEqualTo("v1|resolution|1504|PT24H");
    }

    /** The same inputs give the same text: the process end finds the job again by it. */
    @Test
    void theTextIsDeterministic() {
        assertThat(new SlaJobConfiguration("a", "1", "${x}").toCanonicalString())
                .isEqualTo(new SlaJobConfiguration("a", "1", "${x}").toCanonicalString());
    }

    /** Class guard: whatever characters a name or an expression holds, the separator never splits a field. */
    @Test
    void theSeparatorAndOtherSpecialCharactersInEveryFieldSurviveTheRoundTrip() {
        for (String text :
                new String[] {"a|b", "|", "100%", "ü ö ß", "a b+c", "line\nbreak", "=&?", "${a ? 'x|y' : 'z'}"}) {
            SlaJobConfiguration configuration = new SlaJobConfiguration(text, text, text);

            assertThat(SlaJobConfiguration.parse(configuration.toCanonicalString()))
                    .as(text)
                    .isEqualTo(configuration);
        }
    }

    @Test
    void aConfigurationTooLongForTheJobTableIsRefusedWithContext() {
        SlaJobConfiguration configuration = new SlaJobConfiguration("name", "1", "t".repeat(2100));

        assertThatThrownBy(configuration::toCanonicalString)
                .isInstanceOf(SlaDeadlinesException.class)
                .hasMessageContaining("the configuration of the breach job of SLA 'name'")
                .hasMessageContaining("the job table holds " + SlaJobConfiguration.MAX_LENGTH);
    }

    @Test
    void theLongestAcceptedConfigurationFitsAndOneCharacterMoreDoesNot() {
        String fixed = new SlaJobConfiguration("name", "1", "").toCanonicalString();
        int room = SlaJobConfiguration.MAX_LENGTH - fixed.length();

        assertThat(new SlaJobConfiguration("name", "1", "a".repeat(room)).toCanonicalString())
                .hasSize(SlaJobConfiguration.MAX_LENGTH);
        assertThatThrownBy(() -> new SlaJobConfiguration("name", "1", "a".repeat(room + 1)).toCanonicalString())
                .isInstanceOf(SlaDeadlinesException.class);
    }

    @Test
    void malformedTextIsRefusedNotGuessed() {
        for (String text : new String[] {"", "v2|a|b|c", "v1|a|b", "v1|a|b|c|d"}) {
            assertThatThrownBy(() -> SlaJobConfiguration.parse(text))
                    .as(text)
                    .isInstanceOf(SlaDeadlinesException.class)
                    .hasMessageContaining("malformed SLA job configuration '" + text + "'");
        }
    }
}
