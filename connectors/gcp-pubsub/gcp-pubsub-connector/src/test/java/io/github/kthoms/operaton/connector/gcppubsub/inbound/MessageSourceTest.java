/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MessageSourceTest {

    private static final String S = "projects/p/subscriptions/orders";

    private static InboundMessage message(String body) {
        return new InboundMessage(
                S, "m-1", body, Map.of("tenant", "acme"), "k-1", Instant.ofEpochMilli(1_700_000_000_123L));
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
    void metadataAndAttributes() {
        InboundMessage m = message("x");
        assertThat(extract("body", m)).isEqualTo("x");
        assertThat(extract("messageId", m)).isEqualTo("m-1");
        assertThat(extract("subscription", m)).isEqualTo(S);
        assertThat(extract("publishTime", m)).isEqualTo(1_700_000_000_123L);
        assertThat(extract("orderingKey", m)).isEqualTo("k-1");
        assertThat(extract("attribute:tenant", m)).isEqualTo("acme");
        assertThat(extract("const:fixed", m)).isEqualTo("fixed");
        assertThat(m.coordinates()).isEqualTo("orders/m-1");
    }

    @Test
    void missingRequiredValueFailsAndOptionalIsNull() {
        InboundMessage m = new InboundMessage(S, "m-1", "{}", Map.of(), "", null);
        assertThatThrownBy(() -> extract("$.id", m))
                .isInstanceOf(MappingException.class)
                .hasMessageContaining("yields no value");
        assertThatThrownBy(() -> extract("orderingKey", m)).isInstanceOf(MappingException.class);
        assertThat(extract("$.id?", m)).isNull();
        assertThat(extract("attribute:nope?", m)).isNull();
        assertThat(extract("orderingKey?", m)).isNull();
        assertThat(extract("publishTime?", m)).isNull();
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
                .endsWith(": the body is not valid JSON: JsonParseException at line 1, column 12")
                .doesNotContain("hunter2");
    }

    @Test
    void malformedExpressionsAreRejected() {
        for (String bad : new String[] {"", "foo", "$.", "$[", "$[x]", "header:x", "attribute:", "sns:topicArn"}) {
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
