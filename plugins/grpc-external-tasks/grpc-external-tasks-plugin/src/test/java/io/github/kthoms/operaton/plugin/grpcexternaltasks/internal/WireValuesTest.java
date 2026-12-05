/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.protobuf.Any;
import com.google.protobuf.Int64Value;
import com.google.protobuf.Timestamp;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class WireValuesTest {

    @Test
    void everySupportedKindSurvivesTheRoundTrip() {
        Map<String, Object> nested = new LinkedHashMap<>();
        nested.put("list", List.of(1, "two", 3L));
        nested.put("none", null);
        List<Object> values = new ArrayList<>(List.of("text", true, 7, 8L, 0.25d, "".repeat(0)));
        values.add(nested);

        for (Object value : values) {
            assertThat(WireValues.unpack(WireValues.pack(value))).isEqualTo(value);
        }
        assertThat(WireValues.unpack(WireValues.pack(null))).isNull();
        assertThat((byte[]) WireValues.unpack(WireValues.pack(new byte[] {1, 2})))
                .containsExactly(1, 2);
        assertThat(WireValues.unpack(WireValues.pack((short) 5))).isEqualTo(5);
        assertThat(WireValues.unpack(WireValues.pack(1.5f))).isEqualTo(1.5f);
    }

    @Test
    void aDateIsAUtcStringWithMillisecondsAndSurvivesTheRoundTrip() {
        Date date = new Date(1_700_000_000_123L);

        String text = (String) WireValues.unpack(WireValues.pack(date));

        assertThat(text).isEqualTo("2023-11-14T22:13:20.123+0000");
        assertThat(WireValues.parseDate(text)).isEqualTo(date);
        assertThat(WireValues.parseDate("2023-11-15T00:13:20.123+0200")).isEqualTo(date);
    }

    @Test
    void timestampsKeepSecondsAndNanos() {
        Date date = new Date(-1500L);

        Timestamp timestamp = WireValues.timestamp(date);

        assertThat(WireValues.date(timestamp)).isEqualTo(date);
    }

    @Test
    void anUnsupportedJavaTypeIsRefusedWithoutItsValue() {
        assertThatThrownBy(() -> WireValues.pack(new StringBuilder("secret-value")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("java.lang.StringBuilder")
                .hasMessageNotContaining("secret-value");
    }

    @Test
    void anUnsupportedOrMalformedWrapperIsRefusedWithoutItsContent() {
        assertThatThrownBy(() -> WireValues.unpack(
                        Any.pack(Timestamp.newBuilder().setSeconds(123456).build())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageNotContaining("123456");
        Any broken = Any.newBuilder()
                .setTypeUrl("type.googleapis.com/" + Int64Value.getDescriptor().getFullName())
                .setValue(com.google.protobuf.ByteString.copyFrom(new byte[] {(byte) 0xff, (byte) 0xff}))
                .build();
        assertThatThrownBy(() -> WireValues.unpack(broken))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("a value is not a well-formed message of its declared type");
    }

    @Test
    void nestingIsBoundedInBothDirections() {
        Object deep = "leaf";
        for (int i = 0; i < WireValues.MAX_DEPTH + 2; i++) {
            deep = List.of(deep);
        }
        Object tooDeep = deep;
        assertThatThrownBy(() -> WireValues.pack(tooDeep)).hasMessageContaining("nested more than");

        // a message that is deeper than the limit is refused when it is read, whoever built it
        Any packed = WireValues.pack("leaf");
        for (int i = 0; i < WireValues.MAX_DEPTH + 2; i++) {
            packed = Any.pack(io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.ListValue.newBuilder()
                    .addValues(packed)
                    .build());
        }
        Any tooDeepMessage = packed;
        assertThatThrownBy(() -> WireValues.unpack(tooDeepMessage)).hasMessageContaining("nested more than");
    }
}
