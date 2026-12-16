/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class SlaBreachTest {

    private static SlaBreach breach(Instant deadline, Instant detectedAt) {
        return new SlaBreach(
                "default",
                SlaScope.PROCESS,
                "process",
                "PT1H",
                "p",
                "p:1:2",
                "3",
                null,
                null,
                null,
                null,
                null,
                null,
                deadline,
                detectedAt);
    }

    @Test
    void overdueIsTheTimeBetweenDeadlineAndDetection() {
        Instant deadline = Instant.parse("2026-03-06T10:00:00Z");

        assertThat(breach(deadline, deadline.plusSeconds(90)).overdue()).isEqualTo(Duration.ofSeconds(90));
        assertThat(breach(deadline, deadline).overdue()).isEqualTo(Duration.ZERO);
    }

    @Test
    void overdueIsNeverNegativeWhenTheClocksOfTwoNodesDiffer() {
        Instant deadline = Instant.parse("2026-03-06T10:00:00Z");

        assertThat(breach(deadline, deadline.minusMillis(5)).overdue()).isEqualTo(Duration.ZERO);
    }

    @Test
    void aBreachWithoutItsMandatoryFieldsCannotBeBuilt() {
        Instant now = Instant.now();

        assertThatThrownBy(() -> new SlaBreach(
                        null,
                        SlaScope.PROCESS,
                        "n",
                        "PT1H",
                        "p",
                        "d",
                        "i",
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        now,
                        now))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("engineName");
        assertThatThrownBy(() -> new SlaBreach(
                        "e",
                        SlaScope.PROCESS,
                        "n",
                        "PT1H",
                        "p",
                        "d",
                        "i",
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        now))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("deadline");
    }
}
