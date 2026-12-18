/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kubernetesjob.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

/** The failure reporting and backoff of an operation that can fail for a while, with a controlled clock. */
class OutageTest {

    private static final class TestClock extends Clock {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        void advance(Duration by) {
            now = now.plus(by);
        }
    }

    private final TestClock clock = new TestClock();
    private final Outage outage =
            new Outage(clock, Duration.ofSeconds(2), Duration.ofSeconds(60), Duration.ofSeconds(60));

    @Test
    void aWorkingOperationMayAlwaysBeAttemptedAndHasNothingToReport() {
        assertThat(outage.mayAttempt()).isTrue();
        assertThat(outage.succeeded()).isZero();
        assertThat(outage.failures()).isZero();
    }

    @Test
    void theFirstFailureIsReportedInFullAndTheFollowingOnesAreQuietUntilTheReportInterval() {
        assertThat(outage.failed()).isEqualTo(Outage.Report.FIRST);
        for (int i = 0; i < 20; i++) {
            clock.advance(Duration.ofSeconds(2));
            assertThat(outage.failed()).as("failure %d", i + 2).isEqualTo(Outage.Report.QUIET);
        }
        clock.advance(Duration.ofSeconds(60));
        assertThat(outage.failed()).isEqualTo(Outage.Report.AGAIN);
        clock.advance(Duration.ofSeconds(1));
        assertThat(outage.failed()).isEqualTo(Outage.Report.QUIET);
        assertThat(outage.failures()).isEqualTo(23);
    }

    @Test
    void theWaitBeforeTheNextAttemptDoublesUpToTheMaximum() {
        long[] expectedSeconds = {2, 4, 8, 16, 32, 60, 60};
        for (long expected : expectedSeconds) {
            outage.failed();
            clock.advance(Duration.ofSeconds(expected).minusMillis(1));
            assertThat(outage.mayAttempt()).as("1 ms before %d s", expected).isFalse();
            clock.advance(Duration.ofMillis(1));
            assertThat(outage.mayAttempt()).as("after %d s", expected).isTrue();
        }
    }

    @Test
    void theFirstSuccessReportsTheFailuresItEndedAndStartsOver() {
        outage.failed();
        outage.failed();
        outage.failed();

        assertThat(outage.succeeded()).isEqualTo(3);
        assertThat(outage.succeeded()).isZero();
        assertThat(outage.mayAttempt()).isTrue();
        assertThat(outage.failed()).isEqualTo(Outage.Report.FIRST);
    }

    @Test
    void aVeryLongOutageDoesNotOverflowTheBackoff() {
        for (int i = 0; i < 200; i++) {
            outage.failed();
            clock.advance(Duration.ofSeconds(60));
        }
        assertThat(outage.mayAttempt()).isTrue();
    }

    @Test
    void anOutagePerUnitKeepsTheFailuresOfOneUnitFromHidingOrResettingAnother() {
        Outage a = new Outage(clock, Duration.ofSeconds(2), Duration.ofSeconds(60), Duration.ofSeconds(60));
        Outage b = new Outage(clock, Duration.ofSeconds(2), Duration.ofSeconds(60), Duration.ofSeconds(60));

        assertThat(a.failed()).isEqualTo(Outage.Report.FIRST);
        clock.advance(Duration.ofSeconds(1));
        assertThat(a.failed()).isEqualTo(Outage.Report.QUIET);
        // B's own first failure is reported in full although A failed a second ago
        assertThat(b.failed()).isEqualTo(Outage.Report.FIRST);
        // B working does not end A's outage
        assertThat(b.succeeded()).isEqualTo(1);
        assertThat(a.failures()).isEqualTo(2);
        assertThat(a.failed()).isEqualTo(Outage.Report.QUIET);
    }

    @Test
    void aReportingOnlyOutageNeverMakesTheOperationWait() {
        Outage housekeeping = Outage.reportingOnly(clock, Duration.ofSeconds(60));

        for (int i = 0; i < 30; i++) {
            housekeeping.failed();
            assertThat(housekeeping.mayAttempt()).as("after failure %d", i + 1).isTrue();
        }
        assertThat(housekeeping.failed()).isEqualTo(Outage.Report.QUIET);
        clock.advance(Duration.ofSeconds(60));
        assertThat(housekeeping.failed()).isEqualTo(Outage.Report.AGAIN);
    }
}
