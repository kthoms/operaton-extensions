/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.awseventbridge.StubEventbridge.Reply;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.AwsDeliveryException;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.EventBatch;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.EventEntry;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.Limits;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/** CFG-10 and SEC-10: every call has a deadline that covers the answer, and an answer is read only up to a cap. */
class TimeoutAndSizeTest {

    private static EventBatch batch() {
        return EventBatch.of(List.of(new EventEntry(null, "s", "t", "{}", List.of(), null, null)), Limits.defaults());
    }

    @Test
    void aServerThatNeverAnswersFailsTheCallWithinTheBound() throws Exception {
        try (HangingEndpoint hanging = new HangingEndpoint()) {
            AwsEventbridgeConfig config = new AwsEventbridgeConfig();
            config.setEndpoint(hanging.url());
            config.setRegion("us-east-1");
            config.setAccessKey("a");
            config.setSecretKey("b");
            config.setRequestTimeout(Duration.ofMillis(500));
            config.setApiCallTimeout(Duration.ofSeconds(2));
            config.setMaxCallDuration(Duration.ofSeconds(3));
            try (AwsEventbridgeRegistry registry = new AwsEventbridgeRegistry(config)) {
                long start = System.nanoTime();

                assertThatThrownBy(() -> registry.sender().putEventsNow(batch()))
                        .isInstanceOf(AwsDeliveryException.class)
                        .hasMessageContaining("PutEvents failed: no usable answer from AWS");

                assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(10));
                assertThat(hanging.accepted()).isPositive();
            }
        }
    }

    @Test
    void anAnswerOverTheCapFailsTheCallAndOneByteUnderPasses() {
        String ok = "{\"FailedEntryCount\":0,\"Entries\":[{\"EventId\":\"id-0\"}]}";
        try (StubEventbridge stub = new StubEventbridge()) {
            AwsEventbridgeConfig config = stub.config();
            config.setMaxResponseBytes(ok.length());
            stub.reply(new Reply(200, null, ok));
            for (int i = 0; i < 5; i++) {
                // the SDK retries a failed read, so every attempt gets the oversize answer
                stub.reply(new Reply(200, null, ok + " "));
            }
            try (AwsEventbridgeRegistry registry = new AwsEventbridgeRegistry(config)) {

                assertThat(registry.sender().putEventsNow(batch()).eventIds()).containsExactly("id-0");
                assertThatThrownBy(() -> registry.sender().putEventsNow(batch()))
                        .isInstanceOf(AwsDeliveryException.class)
                        .hasMessageContaining("PutEvents failed: no usable answer from AWS");
            }
        }
    }
}
