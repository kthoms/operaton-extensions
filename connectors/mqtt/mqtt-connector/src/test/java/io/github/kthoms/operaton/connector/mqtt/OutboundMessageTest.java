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
package io.github.kthoms.operaton.connector.mqtt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.mqtt.publisher.OutboundMessage;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class OutboundMessageTest {

    @Test
    void defaults() {
        OutboundMessage message = OutboundMessage.builder("a/b").build();

        assertThat(message.qos()).isEqualTo(QosLevel.AT_LEAST_ONCE);
        assertThat(message.retain()).isFalse();
        assertThat(message.payloadSize()).isZero();
        assertThat(message.hasProperties()).isFalse();
    }

    @Test
    void topicsMustBeConcreteNames() {
        assertThat(OutboundMessage.builder("a/b/c").build().topic()).isEqualTo("a/b/c");
        assertThat(OutboundMessage.builder("$SYS/x").build().topic()).isEqualTo("$SYS/x");
        for (String bad : new String[] {"", " ", "a/+", "#", "a/#", "a\u0000b"}) {
            assertThatThrownBy(() -> OutboundMessage.builder(bad).build())
                    .as(bad)
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> OutboundMessage.builder(null).build()).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> OutboundMessage.builder("a".repeat(65536)).build())
                .hasMessageContaining("longer than 65535");
    }

    @Test
    void payloadIsCopied() {
        byte[] payload = {1, 2, 3};
        OutboundMessage message = OutboundMessage.builder("t").payload(payload).build();
        payload[0] = 9;

        assertThat(message.payload()).containsExactly(1, 2, 3);
        message.payload()[1] = 9;
        assertThat(message.payload()).containsExactly(1, 2, 3);
    }

    @Test
    void propertiesAreValidated() {
        assertThat(OutboundMessage.builder("t")
                        .contentType("text/plain")
                        .build()
                        .hasProperties())
                .isTrue();
        assertThat(OutboundMessage.builder("t").userProperty("a", "b").build().hasProperties())
                .isTrue();
        assertThatThrownBy(
                        () -> OutboundMessage.builder("t").responseTopic("r/+").build())
                .hasMessageContaining("responseTopic");
        assertThatThrownBy(() -> OutboundMessage.builder("t")
                        .messageExpiry(Duration.ofSeconds(-1))
                        .build())
                .hasMessageContaining("message expiry");
        assertThatThrownBy(() ->
                        OutboundMessage.builder("t").userProperty("a", null).build())
                .hasMessageContaining("user property 'a'");
    }

    @Test
    void toStringNeverShowsThePayload() {
        OutboundMessage message = OutboundMessage.builder("t")
                .text("s3cr3t")
                .userProperty("k", "s3cr3t")
                .build();

        assertThat(message.toString()).doesNotContain("s3cr3t").contains("6 bytes");
    }
}
