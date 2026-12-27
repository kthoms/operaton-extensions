/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripebilling.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class CallBudgetTest {

    @Test
    void aWaitThatTheSleeperSkipsStillCounts() throws InterruptedException {
        CallBudget budget = new CallBudget(Duration.ofSeconds(10));
        budget.sleep(d -> {}, Duration.ofSeconds(3));
        // lower bounds: they hold however slow the machine is
        assertThat(budget.elapsed()).isGreaterThanOrEqualTo(Duration.ofSeconds(3));
        assertThat(budget.remaining()).isLessThanOrEqualTo(Duration.ofSeconds(7));
        assertThat(budget.max()).isEqualTo(Duration.ofSeconds(10));
    }

    @Test
    void theRemainingTimeIsNeverNegative() throws InterruptedException {
        CallBudget budget = new CallBudget(Duration.ofSeconds(1));
        budget.sleep(d -> {}, Duration.ofSeconds(5));
        assertThat(budget.remaining()).isEqualTo(Duration.ZERO);
    }
}
