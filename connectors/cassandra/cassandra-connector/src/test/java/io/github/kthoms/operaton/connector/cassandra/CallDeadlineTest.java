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
package io.github.kthoms.operaton.connector.cassandra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

/** One time limit per call: every step gets what the steps before it left, and nothing left means no further step. */
class CallDeadlineTest {

    private final AtomicLong now = new AtomicLong(1_000_000_000L);

    private CallDeadline deadline(Duration limit) {
        return new CallDeadline("cassandra-batch", "default", limit, now::get);
    }

    @Test
    void eachStepGetsWhatIsLeftOfTheOneLimit() {
        CallDeadline deadline = deadline(Duration.ofSeconds(1));

        assertThat(deadline.remaining("preparing the statement")).isEqualTo(Duration.ofSeconds(1));
        now.addAndGet(Duration.ofMillis(400).toNanos());
        assertThat(deadline.remaining("preparing the statement")).isEqualTo(Duration.ofMillis(600));
        now.addAndGet(Duration.ofMillis(599).toNanos());
        assertThat(deadline.remaining("executing the batch")).isEqualTo(Duration.ofMillis(1));
    }

    @Test
    void nothingLeftFailsTheStepAtTheExactBoundaryAndAfterIt() {
        CallDeadline deadline = deadline(Duration.ofSeconds(1));
        now.addAndGet(Duration.ofSeconds(1).toNanos() - 1);
        assertThat(deadline.remaining("executing the batch")).isEqualTo(Duration.ofNanos(1));

        now.addAndGet(1);
        assertThatThrownBy(() -> deadline.remaining("executing the batch"))
                .isExactlyInstanceOf(CassandraConnectorException.class)
                .hasMessage("cassandra-batch on connection 'default' ran out of its time limit of 1 s before"
                        + " executing the batch");
        now.addAndGet(Duration.ofSeconds(5).toNanos());
        assertThatThrownBy(() -> deadline.remaining("fetching the next page"))
                .hasMessageEndingWith("before fetching the next page");
    }

    @Test
    void aLimitOfMillisecondsIsDescribedInMilliseconds() {
        assertThat(CallDeadline.describe(Duration.ofSeconds(30))).isEqualTo("30 s");
        assertThat(CallDeadline.describe(Duration.ofMillis(1500))).isEqualTo("1500 ms");
    }
}
