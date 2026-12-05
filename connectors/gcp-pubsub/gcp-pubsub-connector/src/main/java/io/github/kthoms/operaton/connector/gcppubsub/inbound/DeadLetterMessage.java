/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub.inbound;

import com.google.protobuf.ByteString;
import com.google.pubsub.v1.PubsubMessage;
import io.github.kthoms.operaton.connector.gcppubsub.outbound.OutboundMessage;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * Builds the dead-letter copy of a poison message so that it passes the limits Pub/Sub enforces on a publish (the
 * same constants as {@link OutboundMessage}): at most {@value OutboundMessage#MAX_ATTRIBUTES} attributes, key and
 * value sizes in bytes, and the size of the whole message.
 *
 * <p>The copy carries the original data and as many original attributes as fit next to the {@value #OWN_ATTRIBUTES}
 * {@code x-dlq-*} attributes (attributes the Google clients add themselves, {@code goog*}, are never copied). When
 * original attributes are dropped (too many, a key over the limit) or shortened (a value
 * longer than the limit), the attribute {@value #DLQ_TRUNCATED} states how many, so a consumer of the dead-letter
 * topic knows the copy is incomplete. Dropped attributes are chosen deterministically (by key order).
 */
final class DeadLetterMessage {

    /** Attribute that is present only when original attributes were dropped or shortened. */
    static final String DLQ_TRUNCATED = "x-dlq-truncated";

    private static final String RESERVED_PREFIX = "goog";

    /** The {@code x-dlq-*} attributes every copy carries. */
    static final int OWN_ATTRIBUTES = 3;

    /** The Pub/Sub limit for a whole message (data, attributes, ordering key). */
    static final int MAX_MESSAGE_BYTES = 10_000_000;

    private DeadLetterMessage() {}

    /**
     * The copy and what was lost.
     *
     * @param message the message to publish to the dead-letter topic
     * @param dropped original attributes that were not copied
     * @param shortened original attribute values that were cut to the size limit
     */
    record Built(PubsubMessage message, int dropped, int shortened) {}

    /**
     * Builds the copy.
     *
     * @throws IllegalArgumentException when the copy exceeds the message size limit, i.e. it can never be published
     */
    static Built build(PubsubMessage original, String reason, String subscription) {
        TreeMap<String, String> sorted = new TreeMap<>(original.getAttributesMap());
        sorted.keySet()
                .removeAll(java.util.List.of(
                        PubSubProcessConsumer.DLQ_REASON,
                        PubSubProcessConsumer.DLQ_SUBSCRIPTION,
                        PubSubProcessConsumer.DLQ_MESSAGE_ID,
                        DLQ_TRUNCATED));
        // goog* attributes are transport metadata of the Google clients (trace context): a publish may not carry
        // them, and they are not user data, so they are left out without a marker
        sorted.keySet().removeIf(key -> key.startsWith(RESERVED_PREFIX));
        boolean clean = sorted.size() <= OutboundMessage.MAX_ATTRIBUTES - OWN_ATTRIBUTES
                && sorted.entrySet().stream().allMatch(e -> isValid(e.getKey(), e.getValue()));
        int room = OutboundMessage.MAX_ATTRIBUTES - OWN_ATTRIBUTES - (clean ? 0 : 1);

        Map<String, String> attributes = new LinkedHashMap<>();
        int dropped = 0;
        int shortened = 0;
        for (Map.Entry<String, String> entry : sorted.entrySet()) {
            if (!validKey(entry.getKey()) || attributes.size() >= room) {
                dropped++;
                continue;
            }
            String value = truncateUtf8(entry.getValue(), OutboundMessage.MAX_ATTRIBUTE_VALUE_BYTES);
            if (!value.equals(entry.getValue())) {
                shortened++;
            }
            attributes.put(entry.getKey(), value);
        }
        attributes.put(
                PubSubProcessConsumer.DLQ_REASON, truncateUtf8(reason, OutboundMessage.MAX_ATTRIBUTE_VALUE_BYTES));
        attributes.put(
                PubSubProcessConsumer.DLQ_SUBSCRIPTION,
                truncateUtf8(subscription, OutboundMessage.MAX_ATTRIBUTE_VALUE_BYTES));
        attributes.put(
                PubSubProcessConsumer.DLQ_MESSAGE_ID,
                truncateUtf8(original.getMessageId(), OutboundMessage.MAX_ATTRIBUTE_VALUE_BYTES));
        if (!clean) {
            attributes.put(DLQ_TRUNCATED, "dropped=" + dropped + ",shortened=" + shortened);
        }

        long size = original.getData().size();
        for (Map.Entry<String, String> entry : attributes.entrySet()) {
            size += utf8Length(entry.getKey()) + utf8Length(entry.getValue());
        }
        if (size > MAX_MESSAGE_BYTES) {
            throw new IllegalArgumentException(
                    "the dead-letter copy has " + size + " bytes, the Pub/Sub limit is " + MAX_MESSAGE_BYTES);
        }
        PubsubMessage copy = PubsubMessage.newBuilder()
                .setData(ByteString.copyFrom(original.getData().toByteArray()))
                .putAllAttributes(attributes)
                .build();
        return new Built(copy, dropped, shortened);
    }

    private static boolean isValid(String key, String value) {
        return validKey(key) && utf8Length(value) <= OutboundMessage.MAX_ATTRIBUTE_VALUE_BYTES;
    }

    private static boolean validKey(String key) {
        return !key.isEmpty() && utf8Length(key) <= OutboundMessage.MAX_ATTRIBUTE_KEY_BYTES;
    }

    private static int utf8Length(String text) {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }

    /** The text cut at a character boundary so that its UTF-8 form has at most {@code maxBytes} bytes. */
    static String truncateUtf8(String text, int maxBytes) {
        if (utf8Length(text) <= maxBytes) {
            return text;
        }
        int bytes = 0;
        int end = 0;
        while (end < text.length()) {
            int codePoint = text.codePointAt(end);
            int size = codePoint < 0x80 ? 1 : codePoint < 0x800 ? 2 : codePoint < 0x10000 ? 3 : 4;
            if (bytes + size > maxBytes) {
                break;
            }
            bytes += size;
            end += Character.charCount(codePoint);
        }
        return text.substring(0, end);
    }
}
