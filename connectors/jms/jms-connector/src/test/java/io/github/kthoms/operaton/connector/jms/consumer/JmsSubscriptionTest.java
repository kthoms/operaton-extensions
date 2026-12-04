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

import io.github.kthoms.operaton.connector.jms.DestinationType;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class JmsSubscriptionTest {

    private static JmsSubscription.Builder valid() {
        return JmsSubscription.builder("s").queue("q").startProcess("p");
    }

    @Test
    void defaults() {
        JmsSubscription subscription = valid().build();

        assertThat(subscription.destinationType()).isEqualTo(DestinationType.QUEUE);
        assertThat(subscription.concurrency()).isEqualTo(1);
        assertThat(subscription.onPoison()).isEqualTo(PoisonHandling.DEAD_LETTER);
        assertThat(subscription.deadLetterQueue()).isEqualTo("q.dlq");
        assertThat(subscription.maxAttempts()).isEqualTo(5);
        assertThat(subscription.maxBodyBytes()).isEqualTo(10L * 1024 * 1024);
        assertThat(subscription.variables()).containsOnlyKeys("payload");
        assertThat(subscription.durable()).isTrue();
    }

    @Test
    void topicNeedsASubscriptionName() {
        assertThatThrownBy(() -> JmsSubscription.builder("s")
                        .destination("t")
                        .destinationType(DestinationType.TOPIC)
                        .startProcess("p")
                        .build())
                .hasMessageContaining("needs a subscriptionName");
        assertThat(JmsSubscription.builder("s")
                        .topic("t", "sub")
                        .startProcess("p")
                        .build()
                        .subscriptionName())
                .isEqualTo("sub");
        assertThatThrownBy(() -> valid().subscriptionName("x").build()).hasMessageContaining("only applies to a TOPIC");
    }

    @Test
    void invalidCombinationsAreRejected() {
        assertThatThrownBy(() -> JmsSubscription.builder("s").startProcess("p").build())
                .hasMessageContaining("destination is required");
        assertThatThrownBy(() -> JmsSubscription.builder("s")
                        .queue("q")
                        .correlateMessage("m")
                        .correlationKey("a", "$.a")
                        .startProcess("p")
                        .build())
                .hasMessageContaining("does not take");
        assertThatThrownBy(() -> JmsSubscription.builder("s")
                        .queue("q")
                        .correlateMessage(" ")
                        .build())
                .hasMessageContaining("requires messageName");
        assertThatThrownBy(() -> valid().concurrency(0).build()).hasMessageContaining("concurrency");
        assertThatThrownBy(() -> valid().maxAttempts(0).build()).hasMessageContaining("maxAttempts");
        assertThatThrownBy(() -> valid().maxBodyBytes(0).build()).hasMessageContaining("maxBodyBytes");
        assertThatThrownBy(() ->
                        valid().valueFormat(ValueFormat.TEXT).businessKey("$.a").build())
                .hasMessageContaining("needs JSON");
        assertThatThrownBy(() -> valid().variable("a", "bogus").build()).hasMessageContaining("not valid");
        assertThatThrownBy(() -> valid().onPoison(PoisonHandling.REJECT)
                        .deadLetterQueue("x")
                        .build())
                .hasMessageContaining("only applies with onPoison DEAD_LETTER");
        assertThatThrownBy(() -> valid().initialBackoff(Duration.ofSeconds(5))
                        .maxBackoff(Duration.ofSeconds(1))
                        .build())
                .hasMessageContaining("maxBackoff");
    }

    @Test
    void backoffGrowsAndIsCapped() {
        JmsSubscription subscription = valid().initialBackoff(Duration.ofMillis(100))
                .backoffMultiplier(2)
                .maxBackoff(Duration.ofMillis(350))
                .build();

        assertThat(subscription.backoffAfter(1)).isEqualTo(Duration.ofMillis(100));
        assertThat(subscription.backoffAfter(2)).isEqualTo(Duration.ofMillis(200));
        assertThat(subscription.backoffAfter(3)).isEqualTo(Duration.ofMillis(350));
        assertThat(subscription.backoffAfter(10)).isEqualTo(Duration.ofMillis(350));
    }
}
