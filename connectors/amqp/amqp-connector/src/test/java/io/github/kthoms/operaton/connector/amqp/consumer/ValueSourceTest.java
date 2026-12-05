/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;

class ValueSourceTest {

    private static InboundMessage message(String body) {
        return new InboundMessage(
                "q",
                "ex",
                "rk",
                true,
                "id-1",
                "corr-1",
                "application/json",
                1_700_000_000_000L,
                Map.of("traceparent", "00-abc"),
                body);
    }

    private static Object extract(String expression, String body) {
        return ValueSource.parse(expression).extract(message(body));
    }

    @Test
    void metadataSources() {
        assertThat(extract("routingKey", "{}")).isEqualTo("rk");
        assertThat(extract("exchange", "{}")).isEqualTo("ex");
        assertThat(extract("queue", "{}")).isEqualTo("q");
        assertThat(extract("messageId", "{}")).isEqualTo("id-1");
        assertThat(extract("correlationId", "{}")).isEqualTo("corr-1");
        assertThat(extract("contentType", "{}")).isEqualTo("application/json");
        assertThat(extract("redelivered", "{}")).isEqualTo(true);
        assertThat(extract("timestamp", "{}")).isEqualTo(1_700_000_000_000L);
        assertThat(extract("header:traceparent", "{}")).isEqualTo("00-abc");
        assertThat(extract("const:hello", "{}")).isEqualTo("hello");
        assertThat(extract("body", "plain text")).isEqualTo("plain text");
    }

    @Test
    void jsonPaths() {
        String body =
                "{\"a\":{\"b\":[1,{\"c\":\"x\"}]},\"n\":1.5,\"t\":true,\"o\":{\"k\":1},\"big\":12345678901234567890,"
                        + "\"a.b\":\"dotted\",\"nil\":null}";
        assertThat(extract("$.a.b[1].c", body)).isEqualTo("x");
        assertThat(extract("$.a.b[0]", body)).isEqualTo(1L);
        assertThat(extract("$.n", body)).isEqualTo(1.5);
        assertThat(extract("$.t", body)).isEqualTo(true);
        assertThat(extract("$.o", body)).isEqualTo("{\"k\":1}");
        assertThat(extract("$.big", body)).isEqualTo("12345678901234567890");
        assertThat(extract("$['a.b']", body)).isEqualTo("dotted");
        assertThat(extract("$.nil?", body)).isNull();
    }

    @Test
    void invalidJsonErrorNamesLineAndColumnButNeverThePayload() {
        String bad = "{\"secret\": hunter2}";
        assertParserWouldQuote(bad);
        assertThatThrownBy(() -> extract("$.a", bad))
                .isInstanceOf(MappingException.class)
                .hasNoCause()
                .message()
                .endsWith(": the body is not valid JSON: JsonParseException at line 1, column 12")
                .doesNotContain("hunter2");
    }

    @Test
    void requiredSourcesFailAndOptionalOnesDoNot() {
        assertThat(extract("$.missing?", "{}")).isNull();
        assertThat(extract("header:absent?", "{}")).isNull();
        assertThatThrownBy(() -> extract("$.missing", "{}")).isInstanceOf(MappingException.class);
        assertThatThrownBy(() -> extract("header:absent", "{}")).isInstanceOf(MappingException.class);
        assertThatThrownBy(() -> extract("$.a", "not json"))
                .isInstanceOf(MappingException.class)
                .hasMessageContaining("not valid JSON");
        assertThatThrownBy(() -> extract("$.a", "")).isInstanceOf(MappingException.class);
    }

    @Test
    void malformedExpressionsAreRejected() {
        assertThatThrownBy(() -> ValueSource.parse("nonsense")).hasMessageContaining("not valid");
        assertThatThrownBy(() -> ValueSource.parse("$.")).hasMessageContaining("empty name");
        assertThatThrownBy(() -> ValueSource.parse("$[x]")).hasMessageContaining("neither an index");
        assertThatThrownBy(() -> ValueSource.parse("header:")).hasMessageContaining("header name");
        assertThatThrownBy(() -> ValueSource.parse(" ")).hasMessageContaining("blank");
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
