/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.outbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The size and name bounds of an outbound call: the cap passes, cap+1 fails; messages never quote values. */
class OutboundMessageTest {

    private static final OutboundMessage.Limits LIMITS = new OutboundMessage.Limits(100, 500, 1000);

    private static OutboundRecord record(int dataBytes) {
        return new OutboundRecord("k", "x".repeat(dataBytes).getBytes(StandardCharsets.UTF_8), null);
    }

    private static OutboundMessage put(int dataBytes) {
        return new OutboundMessage(OutboundMessage.Operation.PUT_RECORD, "orders", List.of(record(dataBytes)), LIMITS);
    }

    @Test
    void aRecordPassesAtTheCapAndFailsOneAbove() {
        // the cap counts the data and the partition key (1 byte)
        assertThat(put(99).records()).hasSize(1);
        assertThatThrownBy(() -> put(100))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("max-record-bytes");
    }

    @Test
    void aBatchPassesAtFiveHundredRecordsAndFailsAtFiveHundredOne() {
        OutboundMessage.Limits wide = new OutboundMessage.Limits(100, 500, 1_000_000);
        List<OutboundRecord> ok = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            ok.add(record(1));
        }
        assertThat(new OutboundMessage(OutboundMessage.Operation.PUT_RECORDS, "orders", ok, wide).records())
                .hasSize(500);
        ok.add(record(1));
        assertThatThrownBy(() -> new OutboundMessage(OutboundMessage.Operation.PUT_RECORDS, "orders", ok, wide))
                .hasMessageContaining("max-batch-records");
    }

    @Test
    void aBatchPassesAtTheByteCapAndFailsOneAbove() {
        // two records of 10 + 1 byte = 22 bytes
        OutboundMessage.Limits limits = new OutboundMessage.Limits(100, 500, 22);
        List<OutboundRecord> two = List.of(record(10), record(10));
        assertThat(new OutboundMessage(OutboundMessage.Operation.PUT_RECORDS, "orders", two, limits).records())
                .hasSize(2);
        OutboundMessage.Limits tighter = new OutboundMessage.Limits(100, 500, 21);
        assertThatThrownBy(() -> new OutboundMessage(OutboundMessage.Operation.PUT_RECORDS, "orders", two, tighter))
                .hasMessageContaining("max-batch-bytes");
    }

    @Test
    void streamNamesAreBoundedToTheKinesisAlphabetAndLength() {
        String longest = "a".repeat(128);
        assertThat(new OutboundMessage(OutboundMessage.Operation.PUT_RECORD, longest, List.of(record(1)), LIMITS)
                        .stream())
                .isEqualTo(longest);
        assertThatThrownBy(() -> new OutboundMessage(
                        OutboundMessage.Operation.PUT_RECORD, "a".repeat(129), List.of(record(1)), LIMITS))
                .isInstanceOf(IllegalArgumentException.class);
        for (String bad : new String[] {"", "has space", "a/b", "evil\"; drop", "ümlaut"}) {
            assertThatThrownBy(() ->
                            new OutboundMessage(OutboundMessage.Operation.PUT_RECORD, bad, List.of(record(1)), LIMITS))
                    .as(bad)
                    .isInstanceOf(IllegalArgumentException.class)
                    .satisfies(e ->
                            assertThat(e.getMessage()).doesNotContain("drop").doesNotContain("ümlaut"));
        }
    }

    @Test
    void partitionKeyPassesAt256CharactersAndFailsAt257() {
        assertThat(new OutboundRecord("k".repeat(256), new byte[] {1}, null).partitionKey())
                .hasSize(256);
        assertThatThrownBy(() -> new OutboundRecord("secret-key-" + "k".repeat(246), new byte[] {1}, null))
                .isInstanceOf(IllegalArgumentException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("secret-key"));
        assertThatThrownBy(() -> new OutboundRecord("", new byte[] {1}, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void explicitHashKeyIsADecimalUpTo2Pow128Minus1() {
        String max = "340282366920938463463374607431768211455";
        assertThat(new OutboundRecord("k", new byte[] {1}, max).explicitHashKey())
                .isEqualTo(max);
        assertThat(new OutboundRecord("k", new byte[] {1}, "0").explicitHashKey())
                .isEqualTo("0");
        for (String bad :
                new String[] {"340282366920938463463374607431768211456", "-1", "1e5", "1".repeat(100), "0x10"}) {
            assertThatThrownBy(() -> new OutboundRecord("k", new byte[] {1}, bad))
                    .as(bad)
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void toStringNeverShowsTheData() {
        OutboundRecord record =
                new OutboundRecord("pk-secret", "payload-secret".getBytes(StandardCharsets.UTF_8), null);
        assertThat(record.toString()).doesNotContain("payload-secret").doesNotContain("pk-secret");
        assertThat(put(5).toString()).doesNotContain("xxxxx");
    }
}
