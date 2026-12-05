/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.camel;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.camel.externaltask.RetryPolicy;
import io.github.kthoms.operaton.connector.camel.externaltask.SetExternalTaskRetries;
import org.junit.jupiter.api.Test;

/** The retry arithmetic of failed external tasks, at the boundaries (no retries, first failure, last retry). */
class RetryPolicyTest {

    @SetExternalTaskRetries(retries = 0)
    static class Fatal extends RuntimeException {}

    @SetExternalTaskRetries(retries = 0, relative = true)
    static class Keep extends RuntimeException {}

    @SetExternalTaskRetries(retries = -1, relative = true)
    static class Default extends RuntimeException {}

    private static SetExternalTaskRetries annotation(Class<?> type) {
        return type.getAnnotation(SetExternalTaskRetries.class);
    }

    @Test
    void withoutRetriesTheFirstFailureLeavesNoneAndHasNoPause() {
        RetryPolicy policy = new RetryPolicy(0, 500, new long[] {10});

        assertThat(policy.retriesLeft(null, null)).isZero();
        assertThat(policy.timeout(null, null)).isZero();
    }

    @Test
    void theFirstFailureSetsTheConfiguredRetriesAndEachFurtherFailureTakesOneAway() {
        RetryPolicy policy = new RetryPolicy(2, 500, new long[0]);

        assertThat(policy.retriesLeft(null, null)).isEqualTo(2);
        assertThat(policy.retriesLeft(2, null)).isEqualTo(1);
        assertThat(policy.retriesLeft(1, null)).isZero();
        assertThat(policy.attemptsStarted(null, null)).isZero();
        assertThat(policy.attemptsStarted(2, null)).isEqualTo(1);
        assertThat(policy.attemptsStarted(1, null)).isEqualTo(2);
    }

    @Test
    void theListedPausesApplyToTheFirstRetriesAndTheSinglePauseAfterwards() {
        RetryPolicy policy = new RetryPolicy(3, 500, new long[] {10, 20});

        assertThat(policy.timeout(null, null)).isEqualTo(10);
        assertThat(policy.timeout(3, null)).isEqualTo(20);
        assertThat(policy.timeout(2, null)).isEqualTo(500);
    }

    @Test
    void theAnnotationOfTheExceptionOverridesTheCounter() {
        RetryPolicy policy = new RetryPolicy(5, 100, new long[0]);

        assertThat(policy.retriesLeft(null, annotation(Fatal.class))).isZero();
        assertThat(policy.retriesLeft(3, annotation(Fatal.class))).isZero();
        assertThat(policy.retriesLeft(3, annotation(Keep.class))).isEqualTo(3);
        assertThat(policy.retriesLeft(null, annotation(Keep.class))).isEqualTo(5);
        assertThat(policy.retriesLeft(3, annotation(Default.class))).isEqualTo(2);
    }

    @SetExternalTaskRetries(retries = -3)
    static class Negative extends RuntimeException {}

    @Test
    void theRetriesLeftAreNeverNegativeAtTheBoundaries() {
        RetryPolicy none = new RetryPolicy(0, 500, new long[0]);
        RetryPolicy two = new RetryPolicy(2, 500, new long[0]);

        // relative -1 on the first failure with no retries configured: 0 + -1 would be refused by the engine
        assertThat(none.retriesLeft(null, annotation(Default.class))).isZero();
        assertThat(none.retriesLeft(0, annotation(Default.class))).isZero();
        // exact boundary: one retry left, minus one is 0 (an incident), not -1
        assertThat(two.retriesLeft(1, annotation(Default.class))).isZero();
        assertThat(two.retriesLeft(2, annotation(Default.class))).isEqualTo(1);
        // the plain counter at its end
        assertThat(two.retriesLeft(0, null)).isZero();
        assertThat(none.retriesLeft(0, null)).isZero();
        // an absolute negative value
        assertThat(two.retriesLeft(2, annotation(Negative.class))).isZero();
        assertThat(two.retriesLeft(null, annotation(Negative.class))).isZero();
    }
}
