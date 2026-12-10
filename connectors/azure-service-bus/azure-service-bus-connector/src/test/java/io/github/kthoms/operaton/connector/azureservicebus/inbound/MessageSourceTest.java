/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MessageSourceTest {

    private static InboundMessage message(String body) {
        return new InboundMessage(
                "orders",
                "m-1",
                body,
                Map.of("tenant", "acme"),
                "order.placed",
                "application/json",
                "c-1",
                "s-1",
                Instant.ofEpochMilli(1_700_000_000_123L),
                2);
    }

    private static Object extract(String expression, InboundMessage message) {
        return MessageSource.parse(expression).extract(message);
    }

    @Test
    void jsonPathsReturnScalarsAndCompactJson() {
        InboundMessage m = message(
                "{\"id\":\"o-1\",\"amount\":99,\"ok\":true,\"price\":1.5,\"c\":{\"n\":\"Ada\"},\"l\":[1,{\"a\":2}],\"a.b\":7}");
        assertThat(extract("$.id", m)).isEqualTo("o-1");
        assertThat(extract("$.amount", m)).isEqualTo(99L);
        assertThat(extract("$.ok", m)).isEqualTo(true);
        assertThat(extract("$.price", m)).isEqualTo(1.5);
        assertThat(extract("$.c.n", m)).isEqualTo("Ada");
        assertThat(extract("$.l[1].a", m)).isEqualTo(2L);
        assertThat(extract("$['a.b']", m)).isEqualTo(7L);
        assertThat(extract("$.c", m)).isEqualTo("{\"n\":\"Ada\"}");
    }

    @Test
    void metadataAndProperties() {
        InboundMessage m = message("x");
        assertThat(extract("body", m)).isEqualTo("x");
        assertThat(extract("messageId", m)).isEqualTo("m-1");
        assertThat(extract("subject", m)).isEqualTo("order.placed");
        assertThat(extract("contentType", m)).isEqualTo("application/json");
        assertThat(extract("correlationId", m)).isEqualTo("c-1");
        assertThat(extract("sessionId", m)).isEqualTo("s-1");
        assertThat(extract("entity", m)).isEqualTo("orders");
        assertThat(extract("enqueuedTime", m)).isEqualTo(1_700_000_000_123L);
        assertThat(extract("deliveryCount", m)).isEqualTo(2L);
        assertThat(extract("property:tenant", m)).isEqualTo("acme");
        assertThat(extract("const:fixed", m)).isEqualTo("fixed");
        assertThat(m.coordinates()).isEqualTo("orders/m-1");
    }

    @Test
    void missingRequiredValueFailsAndOptionalIsNull() {
        InboundMessage m = new InboundMessage("orders", "m-1", "{}", Map.of(), null, null, "", null, null, 1);
        assertThatThrownBy(() -> extract("$.id", m))
                .isInstanceOf(MappingException.class)
                .hasMessageContaining("yields no value");
        assertThatThrownBy(() -> extract("sessionId", m)).isInstanceOf(MappingException.class);
        assertThatThrownBy(() -> extract("subject", m)).isInstanceOf(MappingException.class);
        assertThat(extract("$.id?", m)).isNull();
        assertThat(extract("property:nope?", m)).isNull();
        assertThat(extract("correlationId?", m)).isNull();
        assertThat(extract("enqueuedTime?", m)).isNull();
    }

    @Test
    void nonJsonBodyIsAMappingException() {
        assertThatThrownBy(() -> extract("$.id", message("not json")))
                .isInstanceOf(MappingException.class)
                .hasMessageContaining("not valid JSON");
    }

    @Test
    void invalidJsonErrorNamesLineAndColumnButNeverThePayload() {
        String bad = "{\"secret\": hunter2}";
        assertParserWouldQuote(bad);
        assertThatThrownBy(() -> extract("$.id", message(bad)))
                .isInstanceOf(MappingException.class)
                .hasNoCause()
                .message()
                .matches(".*: the body is not valid JSON: JsonParseException at line 1, column \\d+")
                .doesNotContain("hunter2");
    }

    @Test
    void malformedExpressionsAreRejected() {
        for (String bad : new String[] {"", "foo", "$.", "$[", "$[x]", "header:x", "property:", "attribute:x"}) {
            assertThatThrownBy(() -> MessageSource.parse(bad)).as(bad).isInstanceOf(IllegalArgumentException.class);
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
