/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * An inbound body is decoded strictly as UTF-8: the SDK's {@code getBodyAsString()} would replace bytes that are not
 * UTF-8 with U+FFFD and hand altered text to the process. A body that is not UTF-8 text is poison, named by partition
 * and byte offset, never by content.
 */
class BodyDecodingTest {

    @ParameterizedTest
    @ValueSource(strings = {"", "{\"a\":1}", "Grüße", "温度 8 °C", "\uD83D\uDE9A truck"})
    void utf8TextIsDecodedUnchanged(String text) {
        assertThat(EventHubsProcessConsumer.decodeBody(text.getBytes(StandardCharsets.UTF_8), "0"))
                .isEqualTo(text);
    }

    static Stream<Arguments> notUtf8() {
        return Stream.of(
                // a lead byte followed by a byte that is no continuation byte
                Arguments.of(new byte[] {'A', (byte) 0xC3, '(', 'B'}, 1),
                // a sequence cut off at the end
                Arguments.of(new byte[] {'{', '"', (byte) 0xE2, (byte) 0x82}, 2),
                // bytes never valid in UTF-8
                Arguments.of(new byte[] {(byte) 0xFF, 'x'}, 0),
                // Latin-1 text, not UTF-8
                Arguments.of("Gr\u00fc\u00dfe".getBytes(StandardCharsets.ISO_8859_1), 2));
    }

    @ParameterizedTest
    @MethodSource("notUtf8")
    void aBodyThatIsNotUtf8IsPoisonWithItsOffsetAndWithoutItsContent(byte[] body, int offset) {
        assertThatThrownBy(() -> EventHubsProcessConsumer.decodeBody(body, "3"))
                .isInstanceOf(MappingException.class)
                .hasMessage(("an event of partition 3: the body (%d bytes) is not UTF-8 text (invalid at byte %d); the"
                                + " connector reads text bodies only, send binary data as Base64 text")
                        .formatted(body.length, offset));
    }
}
