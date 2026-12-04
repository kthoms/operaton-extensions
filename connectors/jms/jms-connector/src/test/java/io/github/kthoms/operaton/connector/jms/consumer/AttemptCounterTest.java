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
package io.github.kthoms.operaton.connector.jms.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class AttemptCounterTest {

    @Test
    void countsPerMessageAndForgets() {
        AttemptCounter counter = new AttemptCounter(10);

        assertThat(counter.failed("a")).isEqualTo(1);
        assertThat(counter.failed("a")).isEqualTo(2);
        assertThat(counter.failed("b")).isEqualTo(1);
        counter.forget("a");
        assertThat(counter.failed("a")).isEqualTo(1);
        assertThat(counter.tracked()).isEqualTo(2);
    }

    @Test
    void forgetsTheOldestIdWhenFull() {
        AttemptCounter counter = new AttemptCounter(2);
        counter.failed("a");
        counter.failed("b");
        counter.failed("c");

        assertThat(counter.tracked()).isEqualTo(2);
        assertThat(counter.failed("a")).as("a was evicted and starts again").isEqualTo(1);
    }

    @Test
    void rejectsANonPositiveCapacity() {
        assertThatThrownBy(() -> new AttemptCounter(0)).isInstanceOf(IllegalArgumentException.class);
    }
}
