/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.datatransform.transform;

import static io.github.kthoms.operaton.connector.datatransform.Fixtures.text;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** JSON Pointer (RFC 6901) on the vendor order fixture and on the examples of the RFC. */
class JsonPointerTest {

    private final DataTransformService service = DataTransformService.withDefaults();
    private final String order = text("fixtures/vendor-order.json");

    private Result run(String pointer, Object input) {
        return service.jsonPointer(pointer, input, ResultFormat.VALUE);
    }

    @Test
    void selectsScalarsObjectsAndArrayElements() {
        assertThat(run("/orderId", order).value()).isEqualTo("V-1001");
        assertThat(run("/customer/name", order).value()).isEqualTo("Ada Lovelace");
        assertThat(run("/lines/1/qty", order).value()).isEqualTo(1);
        assertThat(run("/lines/0/price", order).value()).isEqualTo(9.5);
        assertThat(run("/customer", order).value())
                .isEqualTo(Map.of("name", "Ada Lovelace", "email", "ada@example.org"));
    }

    @Test
    void theEmptyPointerIsTheWholeDocument() {
        Result result = service.jsonPointer("", "{\"a\":[1,2]}", ResultFormat.JSON);

        assertThat(result.value()).isEqualTo("{\"a\":[1,2]}");
        assertThat(result.size()).isEqualTo(11);
    }

    @Test
    void theExamplesOfRfc6901() {
        String json = "{\"foo\":[\"bar\",\"baz\"],\"\":0,\"a/b\":1,\"c%d\":2,\"e^f\":3,\"g|h\":4,\"i\\\\j\":5,"
                + "\"k\\\"l\":6,\" \":7,\"m~n\":8}";

        assertThat(run("/foo", json).value()).isEqualTo(List.of("bar", "baz"));
        assertThat(run("/foo/0", json).value()).isEqualTo("bar");
        assertThat(run("/", json).value()).isEqualTo(0);
        assertThat(run("/a~1b", json).value()).isEqualTo(1);
        assertThat(run("/c%d", json).value()).isEqualTo(2);
        assertThat(run("/e^f", json).value()).isEqualTo(3);
        assertThat(run("/g|h", json).value()).isEqualTo(4);
        assertThat(run("/ ", json).value()).isEqualTo(7);
        assertThat(run("/m~0n", json).value()).isEqualTo(8);
    }

    @Test
    void aPointerThatPointsNowhereIsNotFound() {
        assertThat(run("/customer/phone", order).found()).isFalse();
        assertThat(run("/lines/2", order).found()).isFalse();
        assertThat(run("/orderId/x", order).found()).isFalse();
    }

    @Test
    void aJsonNullIsFoundAndNull() {
        Result result = run("/lines/1/note", order);

        assertThat(result.found()).isTrue();
        assertThat(result.value()).isNull();
        assertThat(result.size()).isEqualTo(4);
    }

    @Test
    void aPointerThatDoesNotStartWithASlashIsRejected() {
        assertThatThrownBy(() -> run("customer/name", order))
                .isInstanceOf(DataTransformException.class)
                .hasMessage("The pointer is not a JSON Pointer (RFC 6901): it must be empty or start with '/'");
    }

    @Test
    void javaValuesAndBytesAreAcceptedAsInput() {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("a", List.of(10, 20));
        input.put("n", null);

        assertThat(run("/a/1", input).value()).isEqualTo(20);
        assertThat(run("/n", input).found()).isTrue();
        assertThat(run("/orderId", order.getBytes(StandardCharsets.UTF_8)).value())
                .isEqualTo("V-1001");
    }

    @Test
    void invalidJsonIsRejected() {
        assertThatThrownBy(() -> run("/a", "{\"a\": }"))
                .isInstanceOf(DataTransformException.class)
                .hasMessageStartingWith("The input is not valid JSON (line 1, column ");
        assertThatThrownBy(() -> run("/a", "")).isInstanceOf(DataTransformException.class);
    }

    @Test
    void theResultIsBoundedByTheOutputLimitAndTheInputByTheInputLimit() {
        Settings small = new Settings(100, 8, 100, 5000, 100, 2000, Settings.DEFAULT_EXPRESSION_SOURCES);
        DataTransformService limited = new DataTransformService(small);

        assertThat(limited.jsonPointer("/a", "{\"a\":\"123456\"}", ResultFormat.JSON)
                        .size())
                .isEqualTo(8);
        assertThatThrownBy(() -> limited.jsonPointer("/a", "{\"a\":\"1234567\"}", ResultFormat.JSON))
                .isInstanceOf(DataTransformException.class)
                .hasMessage("The result is larger than the limit of 8 bytes (maxOutputSize)");
        assertThatThrownBy(() -> limited.jsonPointer("/a", "{\"a\":\"" + "x".repeat(100) + "\"}", ResultFormat.JSON))
                .isInstanceOf(DataTransformException.class)
                .hasMessageContaining("(maxInputSize)");
        Map<String, Object> hugeValue = Map.of("a", "y".repeat(100));
        assertThatThrownBy(() -> limited.jsonPointer("/a", hugeValue, ResultFormat.JSON))
                .isInstanceOf(DataTransformException.class)
                .hasMessage("The input is larger than the limit of 100 bytes (maxInputSize)");
    }
}
