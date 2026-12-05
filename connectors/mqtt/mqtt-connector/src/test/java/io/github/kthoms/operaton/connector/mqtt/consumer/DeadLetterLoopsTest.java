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
package io.github.kthoms.operaton.connector.mqtt.consumer;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class DeadLetterLoopsTest {

    private static MqttSubscription sub(String name, String broker, String filter, String dlt) {
        MqttSubscription.Builder b = MqttSubscription.builder(name)
                .broker(broker)
                .topicFilter(filter)
                .startProcess("p");
        if (dlt == null) {
            b.onPoison(PoisonHandling.DISCARD);
        } else {
            b.deadLetterTopic(dlt);
        }
        return b.build();
    }

    private static void check(MqttSubscription... subscriptions) {
        DeadLetterLoops.check(List.of(subscriptions), name -> name == null ? "main" : name);
    }

    @Test
    void twoSubscriptionsThatDeadLetterIntoEachOthersFiltersAreRefused() {
        assertThatThrownBy(() -> check(sub("a", null, "x/#", "y/dl"), sub("b", null, "y/#", "x/dl")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("[a, b]")
                .hasMessageContaining("dead-letter into each other");
    }

    @Test
    void aLongerCycleIsRefused() {
        assertThatThrownBy(() -> check(
                        sub("a", null, "a/#", "b/dl"), sub("b", null, "b/#", "c/dl"), sub("c", null, "c/#", "a/dl")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("a -> b -> c -> a");
    }

    @Test
    void sharedAndQueueFiltersCountToo() {
        assertThatThrownBy(() -> check(sub("a", null, "$share/g/x/#", "y/dl"), sub("b", null, "$queue/y/#", "x/dl")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void noCycleIsAccepted() {
        // a chain, not a cycle
        assertThatCode(() -> check(sub("a", null, "x/#", "y/dl"), sub("b", null, "y/#", "z/dl")))
                .doesNotThrowAnyException();
        // the second one discards: poison messages stop there
        assertThatCode(() -> check(sub("a", null, "x/#", "y/dl"), sub("b", null, "y/#", null)))
                .doesNotThrowAnyException();
        // different brokers
        assertThatCode(() -> check(sub("a", "one", "x/#", "y/dl"), sub("b", "two", "y/#", "x/dl")))
                .doesNotThrowAnyException();
        // unrelated filters
        assertThatCode(() -> check(sub("a", null, "x/#", "dlt/a"), sub("b", null, "y/#", "dlt/b")))
                .doesNotThrowAnyException();
        assertThatCode(() -> check()).doesNotThrowAnyException();
    }
}
