/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.payments.internal.Json;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The nesting bound of the JSON reader (SEC-10): 64 levels parse, one more is refused, never a StackOverflowError. */
class JsonTest {

    private static String arrays(int levels) {
        return "[".repeat(levels) + "]".repeat(levels);
    }

    private static String objects(int levels) {
        return "{\"a\":".repeat(levels - 1) + "{}" + "}".repeat(levels - 1);
    }

    @Test
    void sixtyFourLevelsOfArraysParseAndSixtyFiveAreRefused() {
        Object parsed = Json.read(arrays(64));
        int depth = 0;
        Object cursor = parsed;
        while (cursor instanceof List<?> list && !list.isEmpty()) {
            cursor = list.get(0);
            depth++;
        }
        assertThat(depth).as("the 64th array is the empty innermost one").isEqualTo(63);

        assertThatThrownBy(() -> Json.read(arrays(65)))
                .isInstanceOf(PaymentsException.class)
                .hasMessageContaining("nesting deeper than 64");
    }

    @Test
    void sixtyFourLevelsOfObjectsParseAndSixtyFiveAreRefused() {
        assertThat(Json.readObject(objects(64))).containsKey("a");

        assertThatThrownBy(() -> Json.readObject(objects(65)))
                .isInstanceOf(PaymentsException.class)
                .hasMessageContaining("nesting deeper than 64");
    }

    @Test
    void aScalarInsideTheDeepestAllowedLevelParses() {
        // 62 arrays, an object and an array with scalars: 64 levels
        String text = "[".repeat(62) + "{\"k\":[1,\"x\"]}" + "]".repeat(62);

        assertThat(Json.read(text)).isInstanceOf(List.class);
        assertThat(Json.readObject("{\"k\":" + arrays(63) + "}")).isInstanceOf(Map.class);
    }

    @Test
    void aVeryDeepTextIsRefusedWithAPaymentsExceptionNotAStackOverflowError() {
        String deepArrays = "[".repeat(500_000);
        String deepObjects = "{\"a\":".repeat(500_000);

        assertThatCode(() -> Json.read(deepArrays)).isInstanceOf(PaymentsException.class);
        assertThatCode(() -> Json.read(deepObjects)).isInstanceOf(PaymentsException.class);
        assertThatCode(() -> Json.read(arrays(100_000))).isInstanceOf(PaymentsException.class);
    }

    @Test
    void aNumberOfExactlyThe1000CharacterCapParsesAndOneMoreIsRefused() {
        String atCap = "1".repeat(1000);
        String over = "1".repeat(1001);

        assertThat(Json.readObject("{\"n\":" + atCap + "}")).containsKey("n");
        assertThatThrownBy(() -> Json.readObject("{\"n\":" + over + "}"))
                .isInstanceOf(PaymentsException.class)
                .hasMessageContaining("number longer than 1000 characters");
    }

    @Test
    void aDuplicateObjectKeyRefusesTheDocumentAtAnyDepth() {
        assertThatThrownBy(() -> Json.read("{\"a\":1,\"a\":2}"))
                .isInstanceOf(PaymentsException.class)
                .hasMessageContaining("duplicate object key");
        assertThatThrownBy(() -> Json.read("{\"x\":[{\"a\":null,\"a\":2}]}"))
                .isInstanceOf(PaymentsException.class)
                .hasMessageContaining("duplicate object key");
        assertThat(Json.readObject("{\"a\":1,\"b\":{\"a\":2}}")).containsKeys("a", "b");
    }
}
