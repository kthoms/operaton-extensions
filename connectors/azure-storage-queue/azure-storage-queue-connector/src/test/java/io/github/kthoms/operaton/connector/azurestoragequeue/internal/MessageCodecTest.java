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
import org.junit.jupiter.api.Test;

class MessageCodecTest {

    @Test
    void textIsStoredAsIs() {
        assertThat(MessageCodec.encode("äö<&>", MessageEncoding.TEXT)).isEqualTo("äö<&>");
        assertThat(MessageCodec.decode("äö<&>", MessageEncoding.TEXT)).isEqualTo("äö<&>");
    }

    @Test
    void base64RoundTripsAndIsStrict() {
        String wire = MessageCodec.encode("äö", MessageEncoding.BASE64);
        assertThat(wire).isEqualTo(Base64.getEncoder().encodeToString("äö".getBytes(StandardCharsets.UTF_8)));
        assertThat(MessageCodec.decode(wire, MessageEncoding.BASE64)).isEqualTo("äö");
        assertThatThrownBy(() -> MessageCodec.decode("not base64 SECRET!", MessageEncoding.BASE64))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageNotContaining("SECRET");
        String notUtf8 = Base64.getEncoder().encodeToString(new byte[] {(byte) 0xC3, (byte) 0x28});
        assertThatThrownBy(() -> MessageCodec.decode(notUtf8, MessageEncoding.BASE64))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("UTF-8");
    }

    @Test
    void wireBytesCountsUtf8Bytes() {
        assertThat(MessageCodec.wireBytes("abc")).isEqualTo(3);
        assertThat(MessageCodec.wireBytes("ä")).isEqualTo(2);
    }
}
