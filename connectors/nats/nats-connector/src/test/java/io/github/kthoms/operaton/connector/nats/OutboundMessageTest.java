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
package io.github.kthoms.operaton.connector.nats;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.nats.publisher.OutboundMessage;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The validation of what is published; no server needed. */
class OutboundMessageTest {

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "a b", "a.*", "a.>", "*", ">", "a..b", ".a", "a.", "a\tb"})
    void invalidSubjectsAreRejected(String subject) {
        assertThatThrownBy(() -> OutboundMessage.builder(subject).build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("NATS publish");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"a", "orders.created", "orders.eu-west.created", "A_B.c1", "orders.$x", "inbox", "_INBOXES.x"})
    void validSubjectsAreAccepted(String subject) {
        assertThat(OutboundMessage.builder(subject).build().subject()).isEqualTo(subject);
    }

    /** System subjects administer JetStream, write key-value buckets or spoof replies; there is no opt-in. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "$JS.API.STREAM.DELETE.ORDERS",
                "$JS.API.CONSUMER.CREATE.S",
                "$JS.ACK.S.C.1.1.1.1.0",
                "$KV.bucket.key",
                "$SYS.REQ.SERVER.PING",
                "$G.x",
                "$",
                "_INBOX.abc",
                "_INBOX"
            })
    void systemSubjectsAreRejected(String subject) {
        assertThatThrownBy(() -> OutboundMessage.builder(subject).build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("system subject");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Nats-Msg-Id", "nats-expected-stream", "Bad:Name", "has space", ""})
    void invalidOrReservedHeaderNamesAreRejected(String name) {
        assertThatThrownBy(
                        () -> OutboundMessage.builder("a.b").header(name, "v").build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("header");
    }

    @Test
    void headerValuesWithLineBreaksAreRejectedBecauseTheyCouldInjectHeaders() {
        assertThatThrownBy(() -> OutboundMessage.builder("a.b")
                        .header("X-Note", "ok\r\nNats-Msg-Id: forged")
                        .build())
                .hasMessageContaining("printable ASCII")
                .hasMessageNotContaining("forged");
    }

    /** The client library refuses everything above 0x7F: such a value fails as a parameter error, naming no value. */
    @ParameterizedTest
    @ValueSource(strings = {"Müller", "größe", "\u20ac", "x\u0000y", "a\u007fb"})
    void headerValuesThatTheLibraryWouldRefuseFailAsAParameterErrorWithoutTheValue(String value) {
        assertThatThrownBy(() ->
                        OutboundMessage.builder("a.b").header("X-Note", value).build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("header 'X-Note'")
                .hasMessageContaining("printable ASCII")
                .hasMessageNotContaining(value);
        assertThatThrownBy(() -> OutboundMessage.builder("a.b")
                        .jetStream(true)
                        .messageId(value)
                        .build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageNotContaining(value);
    }

    @Test
    void severalValuesOfAHeaderArePublishedAsOneHeaderWithManyValues() {
        OutboundMessage message = OutboundMessage.builder("a.b")
                .headers(Map.of("Tag", List.of("x", "y")))
                .build();

        assertThat(message.natsHeaders().get("Tag")).containsExactly("x", "y");
        assertThat(OutboundMessage.builder("a.b").build().natsHeaders()).isNull();
    }

    @Test
    void streamAndMessageIdNeedJetStream() {
        assertThatThrownBy(() -> OutboundMessage.builder("a.b").stream("S").build())
                .hasMessageContaining("only apply to a JetStream publish");
        assertThatThrownBy(() -> OutboundMessage.builder("a.b").messageId("m").build())
                .hasMessageContaining("only apply to a JetStream publish");
        assertThatThrownBy(() -> OutboundMessage.builder("a.b").jetStream(true).stream("bad.name")
                        .build())
                .hasMessageContaining("stream name");
        assertThatThrownBy(() -> OutboundMessage.builder("a.b")
                        .jetStream(true)
                        .messageId(" ")
                        .build())
                .hasMessageContaining("messageId must not be blank");
    }

    @Test
    void timeoutMustBePositive() {
        assertThatThrownBy(() ->
                        OutboundMessage.builder("a.b").timeout(Duration.ZERO).build())
                .hasMessageContaining("timeout must be positive");
    }
}
