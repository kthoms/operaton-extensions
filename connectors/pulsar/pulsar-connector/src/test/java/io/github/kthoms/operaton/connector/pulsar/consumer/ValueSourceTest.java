/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ValueSourceTest {

    private static final InboundMessage MESSAGE = new InboundMessage(
            "orders",
            "12:34:-1",
            1000L,
            2000L,
            2,
            "k1",
            "{\"orderId\":\"A-1\",\"amount\":12.5,\"count\":3,\"paid\":true,\"customer\":{\"name\":\"Ada\"},"
                    + "\"items\":[{\"sku\":\"x\"},{\"sku\":\"y\"}],\"a.b\":\"dotted\",\"none\":null}",
            Map.of("h", "value"));

    private static Object extract(String expression) {
        return ValueSource.parse(expression).extract(MESSAGE);
    }

    @Test
    void metadataSources() {
        assertThat(extract("key")).isEqualTo("k1");
        assertThat(extract("topic")).isEqualTo("orders");
        assertThat(extract("messageId")).isEqualTo("12:34:-1");
        assertThat(extract("publishTime")).isEqualTo(1000L);
        assertThat(extract("eventTime")).isEqualTo(2000L);
        assertThat(extract("redeliveryCount")).isEqualTo(2L);
        assertThat(extract("property:h")).isEqualTo("value");
        assertThat(extract("const:fixed")).isEqualTo("fixed");
        assertThat((String) extract("value")).startsWith("{\"orderId\"");
    }

    @Test
    void jsonPaths() {
        assertThat(extract("$.orderId")).isEqualTo("A-1");
        assertThat(extract("$.amount")).isEqualTo(12.5);
        assertThat(extract("$.count")).isEqualTo(3L);
        assertThat(extract("$.paid")).isEqualTo(true);
        assertThat(extract("$.customer.name")).isEqualTo("Ada");
        assertThat(extract("$.customer")).isEqualTo("{\"name\":\"Ada\"}");
        assertThat(extract("$.items[1].sku")).isEqualTo("y");
        assertThat(extract("$['a.b']")).isEqualTo("dotted");
    }

    @Test
    void absentValuesFailUnlessOptional() {
        InboundMessage plain = new InboundMessage("t", "1:1:-1", 5, 0, 0, null, "{}", Map.of());

        assertThat(extract("$.missing?")).isNull();
        assertThat(extract("$.none?")).isNull();
        assertThat(extract("property:nope?")).isNull();
        assertThat(ValueSource.parse("key?").extract(plain)).isNull();
        assertThat(ValueSource.parse("eventTime?").extract(plain)).isNull();
        assertThatThrownBy(() -> extract("$.missing"))
                .isInstanceOf(MappingException.class)
                .hasMessageContaining("orders/12:34:-1");
        assertThatThrownBy(() -> extract("$.items[5].sku")).isInstanceOf(MappingException.class);
        assertThatThrownBy(() -> extract("property:nope")).isInstanceOf(MappingException.class);
        assertThatThrownBy(() -> ValueSource.parse("key").extract(plain)).isInstanceOf(MappingException.class);
        assertThatThrownBy(() -> ValueSource.parse("eventTime").extract(plain)).isInstanceOf(MappingException.class);
    }

    @Test
    void invalidJsonErrorNamesLineAndColumnButNeverThePayload() {
        String bad = "{\"secret\": hunter2}";
        assertParserWouldQuote(bad);
        InboundMessage message = new InboundMessage("t", "1:1:-1", 0, 0, 0, null, bad, Map.of());

        assertThatThrownBy(() -> ValueSource.parse("$.a").extract(message))
                .isInstanceOf(MappingException.class)
                .hasNoCause()
                .message()
                .endsWith(": the payload is not valid JSON: JsonParseException at line 1, column 12")
                .doesNotContain("hunter2");
    }

    @Test
    void nonJsonAndEmptyPayloadsFailJsonPaths() {
        InboundMessage text = new InboundMessage("t", "1:1:-1", 0, 0, 0, null, "plain text", Map.of());
        InboundMessage empty = new InboundMessage("t", "1:1:-1", 0, 0, 0, null, "", Map.of());

        assertThatThrownBy(() -> ValueSource.parse("$.a").extract(text))
                .isInstanceOf(MappingException.class)
                .hasMessageContaining("not valid JSON");
        assertThatThrownBy(() -> ValueSource.parse("$.a").extract(empty))
                .isInstanceOf(MappingException.class)
                .hasMessageContaining("no payload");
        assertThat(ValueSource.parse("value").extract(text)).isEqualTo("plain text");
    }

    @Test
    void malformedExpressionsAreRejected() {
        for (String bad : List.of("", "foo", "property:", "header:x", "partition", "$.", "$[x]", "$[1", "$a")) {
            assertThatThrownBy(() -> ValueSource.parse(bad)).as(bad).isInstanceOf(IllegalArgumentException.class);
        }
    }

    /** Proves the test can fail: Jackson itself quotes the unquoted token in its message. */
    private static void assertParserWouldQuote(String body) {
        try {
            new com.fasterxml.jackson.databind.ObjectMapper().readTree(body);
            throw new AssertionError("expected invalid JSON: " + body);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            assertThat(e.getOriginalMessage()).contains("hunter2");
        }
    }
}
