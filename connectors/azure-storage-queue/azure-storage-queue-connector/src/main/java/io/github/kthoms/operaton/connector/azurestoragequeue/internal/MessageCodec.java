/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.internal;

import io.github.kthoms.operaton.connector.azurestoragequeue.QueueConnectionConfig.MessageEncoding;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * The text a message carries on the wire. Queue Storage holds text; Azure Functions and some other clients expect it
 * Base64 encoded. The connector does the encoding itself, so a message that cannot be decoded is seen by the consumer
 * (and handled as poison) instead of failing inside the client library. Stateless; not API.
 */
public final class MessageCodec {

    private MessageCodec() {}

    /** The text to put into the queue for {@code body}. */
    public static String encode(String body, MessageEncoding encoding) {
        return encoding == MessageEncoding.BASE64
                ? Base64.getEncoder().encodeToString(body.getBytes(StandardCharsets.UTF_8))
                : body;
    }

    /** The number of bytes {@code encoded} takes on the wire (UTF-8). */
    public static int wireBytes(String encoded) {
        return encoded.getBytes(StandardCharsets.UTF_8).length;
    }

    /**
     * The body a queue text stands for.
     *
     * @throws IllegalArgumentException when the text is not valid Base64 or not valid UTF-8 after decoding; the message
     *     never quotes the text
     */
    public static String decode(String wire, MessageEncoding encoding) {
        if (encoding != MessageEncoding.BASE64) {
            return wire;
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(wire);
        } catch (IllegalArgumentException e) {
            // not chained: the message of the decoder names the offending position and character
            throw new IllegalArgumentException("the message is not valid Base64");
        }
        try {
            return StandardCharsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (CharacterCodingException e) {
            throw new IllegalArgumentException("the message is not valid UTF-8 after Base64 decoding");
        }
    }
}
