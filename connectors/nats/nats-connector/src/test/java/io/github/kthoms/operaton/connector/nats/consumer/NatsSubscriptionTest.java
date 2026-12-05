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
package io.github.kthoms.operaton.connector.nats.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

/** The validation of a subscription: an invalid one never starts; no server needed. */
class NatsSubscriptionTest {

    private static NatsSubscription.Builder valid() {
        return NatsSubscription.builder("orders").stream("ORDERS")
                .durable("engine")
                .filterSubject("orders.created")
                .startProcess("order-process")
                .deadLetterSubject("dlq.orders");
    }

    @Test
    void defaultsAreSafe() {
        NatsSubscription subscription = valid().build();

        assertThat(subscription.onPoison()).isEqualTo(PoisonHandling.DEAD_LETTER);
        assertThat(subscription.maxAttempts()).isEqualTo(5);
        assertThat(subscription.maxDeliver()).isEqualTo(-1);
        assertThat(subscription.deliverFrom()).isEqualTo(DeliverFrom.ALL);
        assertThat(subscription.ackWait()).isEqualTo(Duration.ofSeconds(30));
        assertThat(subscription.variables()).containsOnlyKeys("payload");
        assertThat(subscription.backoffAfter(1)).isEqualTo(Duration.ofSeconds(1));
        assertThat(subscription.backoffAfter(3)).isEqualTo(Duration.ofSeconds(4));
        assertThat(subscription.backoffAfter(20)).isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void deadLetterNeedsASubjectUnlessAnotherPoisonHandlingIsChosen() {
        assertThatThrownBy(() -> valid().deadLetterSubject(null).build())
                .hasMessageContaining("DEAD_LETTER needs a deadLetterSubject");
        assertThat(valid().deadLetterSubject(null)
                        .onPoison(PoisonHandling.TERMINATE)
                        .build()
                        .deadLetterSubject())
                .isNull();
        assertThatThrownBy(() -> valid().onPoison(PoisonHandling.REJECT).build())
                .hasMessageContaining("deadLetterSubject only applies with onPoison DEAD_LETTER");
        assertThatThrownBy(() -> valid().deadLetterSubject("dlq.*").build()).hasMessageContaining("deadLetterSubject");
    }

    @Test
    void streamDurableAndFilterAreChecked() {
        assertThatThrownBy(() -> valid().stream(null).build()).hasMessageContaining("stream is required");
        assertThatThrownBy(() -> valid().stream("a.b").build()).hasMessageContaining("stream 'a.b' is not valid");
        assertThatThrownBy(() -> valid().durable("has space").build()).hasMessageContaining("durable");
        assertThatThrownBy(() -> valid().filterSubject(null).build()).hasMessageContaining("filterSubject is required");
        assertThatThrownBy(() -> valid().filterSubject("a..b").build()).hasMessageContaining("valid subject filter");
        assertThatThrownBy(() -> valid().filterSubject("a.>.b").build()).hasMessageContaining("last token");
        assertThatThrownBy(() -> valid().filterSubject("a.b*").build()).hasMessageContaining("whole tokens");
        assertThat(valid().filterSubject("orders.*.created").build().filterSubject())
                .isEqualTo("orders.*.created");
        assertThat(valid().filterSubject("orders.>").build().filterSubject()).isEqualTo("orders.>");
    }

    @Test
    void bindUsesTheExistingConsumerAsItIs() {
        NatsSubscription bound = valid().filterSubject(null).bind(true).build();
        assertThat(bound.bind()).isTrue();

        assertThatThrownBy(() -> valid().bind(true).build()).hasMessageContaining("filterSubject does not apply");
        assertThatThrownBy(() -> valid().filterSubject(null)
                        .bind(true)
                        .deliverFrom(DeliverFrom.NEW)
                        .build())
                .hasMessageContaining("deliverFrom does not apply with bind");
    }

    @Test
    void actionsNeedTheirOwnSettings() {
        assertThatThrownBy(() -> NatsSubscription.builder("x").stream("S")
                        .durable("d")
                        .filterSubject("a")
                        .deadLetterSubject("dlq")
                        .build())
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> valid().startProcess(" ").build())
                .hasMessageContaining("requires processDefinitionKey");
        assertThatThrownBy(() -> valid().messageName("m").build()).hasMessageContaining("does not take a messageName");
        assertThatThrownBy(() -> valid().correlationKey("k", "$.k").build())
                .hasMessageContaining("does not take correlation keys");
        assertThatThrownBy(() -> valid().correlateMessage(" ").build()).hasMessageContaining("requires messageName");
        assertThatThrownBy(() ->
                        valid().correlateMessage("m").processDefinitionKey("p").build())
                .hasMessageContaining("does not take a processDefinitionKey");
    }

    @Test
    void sourcesAreParsedAtBuildTimeAndJsonIsRequiredForPaths() {
        assertThatThrownBy(() -> valid().businessKey("nonsense").build())
                .hasMessageContaining("businessKey")
                .hasMessageContaining("is not valid");
        assertThatThrownBy(() -> valid().variable("v", "$.x")
                        .valueFormat(ValueFormat.TEXT)
                        .build())
                .hasMessageContaining("needs JSON, but valueFormat is TEXT");
        assertThat(valid().variable("v", "body")
                        .valueFormat(ValueFormat.TEXT)
                        .build()
                        .valueFormat())
                .isEqualTo(ValueFormat.TEXT);
    }

    @Test
    void numbersMustBeInRange() {
        assertThatThrownBy(() -> valid().concurrency(0).build()).hasMessageContaining("concurrency");
        assertThatThrownBy(() -> valid().maxAttempts(0).build()).hasMessageContaining("maxAttempts");
        assertThatThrownBy(() -> valid().maxBodyBytes(0).build()).hasMessageContaining("maxBodyBytes");
        assertThatThrownBy(() -> valid().maxDeliver(0).build()).hasMessageContaining("maxDeliver");
        assertThatThrownBy(() -> valid().ackWait(Duration.ZERO).build()).hasMessageContaining("ackWait");
        assertThatThrownBy(() -> valid().backoffMultiplier(0.5).build()).hasMessageContaining("backoffMultiplier");
        assertThatThrownBy(() -> valid().initialBackoff(Duration.ofSeconds(5))
                        .maxBackoff(Duration.ofSeconds(1))
                        .build())
                .hasMessageContaining("maxBackoff must not be shorter");
    }

    /** A consumer that stops redelivering before maxAttempts strands the message: neither acknowledged nor dead-lettered. */
    @Test
    void maxDeliverBelowMaxAttemptsIsRejectedBecauseItStrandsMessages() {
        assertThatThrownBy(() -> valid().maxDeliver(3).maxAttempts(5).build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxDeliver (3)")
                .hasMessageContaining("maxAttempts (5)");
        assertThatThrownBy(() -> valid().maxDeliver(4)
                        .maxAttempts(5)
                        .onPoison(PoisonHandling.TERMINATE)
                        .deadLetterSubject(null)
                        .build())
                .hasMessageContaining("maxDeliver (4)");
        // the boundary and the intended cases stay valid
        assertThat(valid().maxDeliver(5).maxAttempts(5).build().maxDeliver()).isEqualTo(5);
        assertThat(valid().maxDeliver(-1).maxAttempts(5).build().maxDeliver()).isEqualTo(-1);
        assertThat(valid().maxDeliver(3)
                        .maxAttempts(5)
                        .onPoison(PoisonHandling.REJECT)
                        .deadLetterSubject(null)
                        .build()
                        .maxDeliver())
                .as("with REJECT the consumer's own limit is the intended end")
                .isEqualTo(3);
        assertThat(valid().filterSubject(null)
                        .bind(true)
                        .maxDeliver(3)
                        .maxAttempts(5)
                        .build()
                        .maxDeliver())
                .as("a bound consumer's limit is not ours")
                .isEqualTo(3);
    }

    @Test
    void aSystemSubjectIsRejectedAsTheDeadLetterSubject() {
        for (String subject : new String[] {"$JS.API.STREAM.DELETE.X", "$KV.b.k", "$SYS.x", "_INBOX.x"}) {
            assertThatThrownBy(() -> valid().deadLetterSubject(subject).build())
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("deadLetterSubject")
                    .hasMessageContaining("system subject");
        }
    }

    @Test
    void backoffMultiplierRejectsNotANumberAndInfinity() {
        for (double bad : new double[] {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, -1, 0.99}) {
            assertThatThrownBy(() -> valid().backoffMultiplier(bad).build()).hasMessageContaining("backoffMultiplier");
        }
    }

    @Test
    void aFilterThatMatchesTheDeadLetterSubjectIsRejected() {
        assertThatThrownBy(() -> valid().filterSubject("dlq.>").build()).hasMessageContaining("consumed again");
        assertThatThrownBy(() -> valid().filterSubject("dlq.*").build()).hasMessageContaining("consumed again");
        assertThatThrownBy(() -> valid().filterSubject("*.orders").build()).hasMessageContaining("consumed again");
        assertThat(valid().filterSubject("orders.>").build().filterSubject()).isEqualTo("orders.>");
    }

    @Test
    void subjectFiltersMatchLikeNats() {
        assertThat(NatsSubscription.matches("a.b", "a.b")).isTrue();
        assertThat(NatsSubscription.matches("a.*", "a.b")).isTrue();
        assertThat(NatsSubscription.matches("a.*", "a.b.c")).isFalse();
        assertThat(NatsSubscription.matches("a.>", "a.b.c")).isTrue();
        assertThat(NatsSubscription.matches("a.>", "a")).isFalse();
        assertThat(NatsSubscription.matches(">", "x.y")).isTrue();
        assertThat(NatsSubscription.matches("a.b", "a")).isFalse();
    }
}
