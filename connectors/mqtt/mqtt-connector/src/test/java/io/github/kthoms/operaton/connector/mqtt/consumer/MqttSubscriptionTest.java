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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.mqtt.QosLevel;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class MqttSubscriptionTest {

    private static MqttSubscription.Builder valid() {
        return MqttSubscription.builder("s").topicFilter("a/b").startProcess("p");
    }

    @Test
    void defaults() {
        MqttSubscription subscription = valid().build();

        assertThat(subscription.qos()).isEqualTo(QosLevel.AT_LEAST_ONCE);
        assertThat(subscription.cleanStart()).isFalse();
        assertThat(subscription.onPoison()).isEqualTo(PoisonHandling.DEAD_LETTER);
        assertThat(subscription.deadLetterTopic()).isEqualTo("deadletter/s");
        assertThat(subscription.retainedMessages()).isEqualTo(RetainedHandling.IGNORE);
        assertThat(subscription.maxAttempts()).isEqualTo(5);
        assertThat(subscription.maxBodyBytes()).isEqualTo(10L * 1024 * 1024);
        assertThat(subscription.prefetch()).isEqualTo(100);
        assertThat(subscription.variables()).containsOnlyKeys("payload");
    }

    @Test
    void topicFiltersAreValidated() {
        for (String ok :
                new String[] {"a", "a/b", "a/+/c", "#", "a/#", "+", "+/+", "/", "a//b", "$share/g/a/+", "$SYS/#"}) {
            // DISCARD: a catch-all filter like "#" would match the default dead-letter topic, which is checked
            // separately
            assertThat(valid().topicFilter(ok)
                            .onPoison(PoisonHandling.DISCARD)
                            .build()
                            .topicFilter())
                    .isEqualTo(ok);
        }
        for (String bad :
                new String[] {"a/#/b", "a#", "a/b#", "a+/b", "a/+b", "$share/g", "$share//a", "$share/+/a", "$share/g/"
                }) {
            assertThatThrownBy(() -> valid().topicFilter(bad).build())
                    .as(bad)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("MQTT subscription 's'");
        }
        assertThatThrownBy(() -> MqttSubscription.builder("s").startProcess("p").build())
                .hasMessageContaining("topicFilter is required");
    }

    @Test
    void invalidCombinationsAreRejected() {
        assertThatThrownBy(() -> MqttSubscription.builder("s").topicFilter("a").build())
                .hasMessageContaining("action is required");
        assertThatThrownBy(() -> MqttSubscription.builder("s")
                        .topicFilter("a")
                        .correlateMessage("m")
                        .correlationKey("a", "$.a")
                        .startProcess("p")
                        .build())
                .hasMessageContaining("does not take");
        assertThatThrownBy(() -> MqttSubscription.builder("s")
                        .topicFilter("a")
                        .correlateMessage(" ")
                        .build())
                .hasMessageContaining("requires messageName");
        assertThatThrownBy(() -> valid().correlationKey("k", "$.k").build())
                .hasMessageContaining("does not take correlation keys");
        assertThatThrownBy(() -> MqttSubscription.builder("s")
                        .topicFilter("a")
                        .startProcess(" ")
                        .build())
                .hasMessageContaining("requires processDefinitionKey");
        assertThatThrownBy(() -> valid().variable("x", "$.[").build()).hasMessageContaining("variable 'x'");
        assertThatThrownBy(() -> valid().valueFormat(ValueFormat.TEXT)
                        .variable("x", "$.x")
                        .build())
                .hasMessageContaining("needs JSON, but valueFormat is TEXT");
        assertThatThrownBy(() -> valid().maxAttempts(0).build()).hasMessageContaining("maxAttempts");
        assertThatThrownBy(() -> valid().maxBodyBytes(0).build()).hasMessageContaining("maxBodyBytes");
        assertThatThrownBy(() -> valid().prefetch(0).build()).hasMessageContaining("prefetch");
        assertThatThrownBy(() -> valid().backoffMultiplier(0.5).build()).hasMessageContaining("backoffMultiplier");
        assertThatThrownBy(() -> valid().initialBackoff(Duration.ofSeconds(5))
                        .maxBackoff(Duration.ofSeconds(1))
                        .build())
                .hasMessageContaining("maxBackoff must not be shorter");
        assertThatThrownBy(() -> valid().initialBackoff(Duration.ZERO).build())
                .hasMessageContaining("initialBackoff must be positive");
    }

    @Test
    void deadLetterTopicRules() {
        assertThatThrownBy(() -> valid().deadLetterTopic("a/b").build()).hasMessageContaining("must differ");
        assertThatThrownBy(() -> valid().deadLetterTopic("dead/+").build()).hasMessageContaining("wildcard");
        assertThatThrownBy(() -> valid().onPoison(PoisonHandling.DISCARD)
                        .deadLetterTopic("x")
                        .build())
                .hasMessageContaining("only applies with onPoison DEAD_LETTER");
        assertThat(valid().onPoison(PoisonHandling.DISCARD).build().deadLetterTopic())
                .isNull();
    }

    @Test
    void aDeadLetterTopicMatchedByTheFilterIsRefusedAtConfigurationTime() {
        // explicit dead-letter topic under a wildcard filter, and the default deadletter/<name> under a filter that
        // matches it: each would make the subscription consume its own dead letters forever
        String[][] cases = {
            {"x/#", "x/dlt"},
            {"x/+", "x/dlt"},
            {"#", "x/dlt"},
            {"+/dlt", "x/dlt"},
            {"$share/g/x/#", "x/dlt"},
            {"deadletter/#", null},
            {"#", null},
            {"+/s", null},
        };
        for (String[] c : cases) {
            MqttSubscription.Builder builder = valid().topicFilter(c[0]);
            if (c[1] != null) {
                builder.deadLetterTopic(c[1]);
            }
            assertThatThrownBy(builder::build)
                    .as("filter %s, dead-letter topic %s", c[0], c[1] == null ? "deadletter/s (default)" : c[1])
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("not be matched by it");
        }
        // outside the filter, or DISCARD (no dead-letter topic at all): accepted
        assertThat(valid().topicFilter("x/#").deadLetterTopic("dlt/x").build().deadLetterTopic())
                .isEqualTo("dlt/x");
        assertThat(valid().topicFilter("sensors/+/reading").build().deadLetterTopic())
                .isEqualTo("deadletter/s");
        assertThat(valid().topicFilter("#").onPoison(PoisonHandling.DISCARD).build())
                .isNotNull();
    }

    @Test
    void backoffGrowsAndIsCapped() {
        MqttSubscription subscription = valid().initialBackoff(Duration.ofSeconds(1))
                .backoffMultiplier(2)
                .maxBackoff(Duration.ofSeconds(5))
                .build();

        assertThat(subscription.backoffAfter(1)).isEqualTo(Duration.ofSeconds(1));
        assertThat(subscription.backoffAfter(2)).isEqualTo(Duration.ofSeconds(2));
        assertThat(subscription.backoffAfter(3)).isEqualTo(Duration.ofSeconds(4));
        assertThat(subscription.backoffAfter(4)).isEqualTo(Duration.ofSeconds(5));
        assertThat(subscription.backoffAfter(50)).isEqualTo(Duration.ofSeconds(5));
    }
}
