/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.protobuf.ByteString;
import com.google.pubsub.v1.PubsubMessage;
import com.google.pubsub.v1.SchemaSettings;
import com.google.pubsub.v1.Topic;
import com.google.pubsub.v1.TopicName;
import io.github.kthoms.operaton.connector.gcppubsub.outbound.OutboundMessage;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The dead-letter copy stays within the Pub/Sub publish limits for every attribute count and size. */
class DeadLetterMessageTest {

    private static final String SUBSCRIPTION = "projects/p/subscriptions/s";

    private static PubsubMessage message(int attributeCount, String value) {
        Map<String, String> attributes = new HashMap<>();
        for (int i = 0; i < attributeCount; i++) {
            attributes.put("a" + i, value);
        }
        return PubsubMessage.newBuilder()
                .setMessageId("42")
                .setData(ByteString.copyFromUtf8("body"))
                .putAllAttributes(attributes)
                .build();
    }

    /** What Pub/Sub accepts on publish, the same limits as {@link OutboundMessage}. */
    private static void assertPublishable(PubsubMessage copy) {
        assertThat(copy.getAttributesCount()).isLessThanOrEqualTo(OutboundMessage.MAX_ATTRIBUTES);
        copy.getAttributesMap().forEach((key, value) -> {
            assertThat(key.getBytes(StandardCharsets.UTF_8)).hasSizeLessThanOrEqualTo(256);
            assertThat(value.getBytes(StandardCharsets.UTF_8)).hasSizeLessThanOrEqualTo(1024);
        });
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 96, 97})
    void upToNinetySevenAttributesAreCopiedCompletelyWithoutAMarker(int count) {
        DeadLetterMessage.Built built = DeadLetterMessage.build(message(count, "v"), "reason", SUBSCRIPTION);

        assertPublishable(built.message());
        assertThat(built.dropped()).isZero();
        assertThat(built.shortened()).isZero();
        assertThat(built.message().getAttributesMap())
                .doesNotContainKey(DeadLetterMessage.DLQ_TRUNCATED)
                .containsEntry(PubSubProcessConsumer.DLQ_REASON, "reason")
                .containsEntry(PubSubProcessConsumer.DLQ_SUBSCRIPTION, SUBSCRIPTION)
                .containsEntry(PubSubProcessConsumer.DLQ_MESSAGE_ID, "42")
                .hasSize(count + 3);
    }

    @ParameterizedTest
    @ValueSource(ints = {98, 99, 100})
    void moreThanNinetySevenAttributesAreCutAndMarked(int count) {
        DeadLetterMessage.Built built = DeadLetterMessage.build(message(count, "v"), "reason", SUBSCRIPTION);

        assertPublishable(built.message());
        // 96 originals + 3 x-dlq-* + the marker = 100
        assertThat(built.message().getAttributesCount()).isEqualTo(100);
        assertThat(built.dropped()).isEqualTo(count - 96);
        assertThat(built.message().getAttributesMap())
                .containsEntry(DeadLetterMessage.DLQ_TRUNCATED, "dropped=" + (count - 96) + ",shortened=0")
                .containsKey(PubSubProcessConsumer.DLQ_REASON);
        assertThat(built.message().getData().toStringUtf8()).isEqualTo("body");
    }

    @Test
    void anAttributeValueOfExactlyTheLimitIsKeptAndALongerOneIsShortenedAndMarked() {
        String exact = "x".repeat(OutboundMessage.MAX_ATTRIBUTE_VALUE_BYTES);
        DeadLetterMessage.Built same = DeadLetterMessage.build(message(1, exact), "r", SUBSCRIPTION);
        assertThat(same.message().getAttributesMap()).containsEntry("a0", exact);
        assertThat(same.message().getAttributesMap()).doesNotContainKey(DeadLetterMessage.DLQ_TRUNCATED);

        // 2-byte characters: 1025 bytes cannot be cut in the middle of a character
        String tooLong = "é".repeat(512) + "x";
        assertThat(tooLong.getBytes(StandardCharsets.UTF_8)).hasSize(1025);
        DeadLetterMessage.Built cut = DeadLetterMessage.build(message(1, tooLong), "r", SUBSCRIPTION);
        assertPublishable(cut.message());
        assertThat(cut.shortened()).isEqualTo(1);
        assertThat(cut.message().getAttributesMap().get("a0")).isEqualTo("é".repeat(512));
        assertThat(cut.message().getAttributesMap())
                .containsEntry(DeadLetterMessage.DLQ_TRUNCATED, "dropped=0,shortened=1");
    }

    @Test
    void theReasonIsCutByBytesNotByCharacters() {
        // 600 three-byte characters are 1800 bytes: far above the limit although only 600 characters long
        String reason = "€".repeat(600);

        DeadLetterMessage.Built built = DeadLetterMessage.build(message(0, "v"), reason, SUBSCRIPTION);

        assertPublishable(built.message());
        String stored = built.message().getAttributesMap().get(PubSubProcessConsumer.DLQ_REASON);
        assertThat(stored.getBytes(StandardCharsets.UTF_8)).hasSize(1023);
        assertThat(stored).isEqualTo("€".repeat(341));
    }

    @Test
    void invalidOriginalKeysAreDroppedAndOldDeadLetterAttributesAreReplaced() {
        PubsubMessage original = PubsubMessage.newBuilder()
                .setMessageId("7")
                .setData(ByteString.copyFromUtf8("body"))
                .putAttributes("googclient_x", "reserved")
                .putAttributes("k".repeat(257), "too long key")
                .putAttributes("ok", "v")
                .putAttributes(PubSubProcessConsumer.DLQ_REASON, "from an earlier dead-lettering")
                .build();

        DeadLetterMessage.Built built = DeadLetterMessage.build(original, "now", SUBSCRIPTION);

        assertPublishable(built.message());
        // the oversized key is lost and marked; the goog* attribute is transport metadata and left out silently
        assertThat(built.dropped()).isEqualTo(1);
        assertThat(built.message().getAttributesMap())
                .containsEntry("ok", "v")
                .containsEntry(PubSubProcessConsumer.DLQ_REASON, "now")
                .containsEntry(DeadLetterMessage.DLQ_TRUNCATED, "dropped=1,shortened=0")
                .doesNotContainKey("googclient_x");
    }

    @Test
    void aCopyAboveTheMessageSizeLimitCannotBeBuiltAndFailsLoudly() {
        PubsubMessage huge = PubsubMessage.newBuilder()
                .setMessageId("1")
                .setData(ByteString.copyFrom(new byte[DeadLetterMessage.MAX_MESSAGE_BYTES - 100]))
                .putAttributes("a", "v".repeat(1000))
                .build();

        assertThatThrownBy(() -> DeadLetterMessage.build(huge, "r", SUBSCRIPTION))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Pub/Sub limit");
    }

    @Test
    void aDeadLetterTopicWithASchemaIsRefusedAndOneWithoutIsAccepted() {
        TopicName name = TopicName.of("p", "dlq");
        Topic plain = Topic.newBuilder().setName(name.toString()).build();
        Topic withSchema = plain.toBuilder()
                .setSchemaSettings(SchemaSettings.newBuilder().setSchema("projects/p/schemas/orders"))
                .build();

        PubSubProcessConsumer.checkNoSchema("orders", name, plain);
        assertThatThrownBy(() -> PubSubProcessConsumer.checkNoSchema("orders", name, withSchema))
                .isInstanceOf(io.github.kthoms.operaton.connector.gcppubsub.GcpPubSubException.class)
                .hasMessageContaining("projects/p/schemas/orders")
                .hasMessageContaining("dead-letter topic");
    }
}
