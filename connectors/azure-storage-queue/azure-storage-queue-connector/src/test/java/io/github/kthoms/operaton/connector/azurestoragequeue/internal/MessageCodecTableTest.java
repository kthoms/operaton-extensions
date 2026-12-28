/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.azurestoragequeue.QueueConnectionConfig.MessageEncoding;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Malformed, empty and huge input of the Base64 codec: a clear reason, never the input. */
class MessageCodecTableTest {

    @Test
    void malformedBase64IsRefusedWithoutEchoingIt() {
        for (String bad : List.of(
                "SECRET=notbase64",
                "SECRET!!!!",
                "c2VjcmV0=",
                "c2Vjcm V0",
                "c2VjcmV0\n",
                "====",
                "c2VjcmV0c2VjcmV0c2VjcmV0=x",
                "SECRET-with-url-safe_chars")) {
            assertThatThrownBy(() -> MessageCodec.decode(bad, MessageEncoding.BASE64))
                    .as(bad)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageNotContaining("SECRET")
                    .hasMessageNotContaining("c2Vjcm");
        }
    }

    @Test
    void invalidUtf8AfterDecodingIsRefused() {
        for (byte[] bytes : List.of(
                new byte[] {(byte) 0xC3, 0x28}, new byte[] {(byte) 0xFF}, new byte[] {(byte) 0xE2, (byte) 0x82})) {
            String wire = Base64.getEncoder().encodeToString(bytes);
            assertThatThrownBy(() -> MessageCodec.decode(wire, MessageEncoding.BASE64))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("UTF-8");
        }
    }

    @Test
    void emptyAndHugeRoundTrip() {
        assertThat(MessageCodec.decode("", MessageEncoding.BASE64)).isEmpty();
        assertThat(MessageCodec.encode("", MessageEncoding.BASE64)).isEmpty();
        String huge = "ä€x".repeat(100_000);
        String wire = MessageCodec.encode(huge, MessageEncoding.BASE64);
        assertThat(MessageCodec.decode(wire, MessageEncoding.BASE64)).isEqualTo(huge);
        assertThat(MessageCodec.wireBytes(wire)).isEqualTo(wire.getBytes(StandardCharsets.UTF_8).length);
    }
}
