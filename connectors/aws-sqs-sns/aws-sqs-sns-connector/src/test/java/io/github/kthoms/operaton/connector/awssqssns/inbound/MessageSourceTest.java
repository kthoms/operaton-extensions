/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.awssqssns.outbound.MessageAttribute;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MessageSourceTest {

    private static final String Q = "http://localhost:4566/000000000000/orders";

    private static InboundMessage message(String body) {
        return new InboundMessage(
                Q,
                "m-1",
                body,
                Map.of("tenant", MessageAttribute.string("acme"), "retries", MessageAttribute.number(3)),
                Map.of("ApproximateReceiveCount", "2", "SentTimestamp", "1700000000000", "SenderId", "AIDA"),
                null);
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
        assertThat(extract("queue", m)).isEqualTo(Q);
        assertThat(extract("receiveCount", m)).isEqualTo(2L);
        assertThat(extract("sentTimestamp", m)).isEqualTo(1700000000000L);
        assertThat(extract("attribute:tenant", m)).isEqualTo("acme");
        assertThat(extract("attribute:retries", m)).isEqualTo(3L);
        assertThat(extract("system:SenderId", m)).isEqualTo("AIDA");
        assertThat(extract("const:fixed", m)).isEqualTo("fixed");
    }

    @Test
    void missingRequiredValueFailsAndOptionalIsNull() {
        InboundMessage m = message("{}");
        assertThatThrownBy(() -> extract("$.id", m))
                .isInstanceOf(MappingException.class)
                .hasMessageContaining("yields no value");
        assertThat(extract("$.id?", m)).isNull();
        assertThat(extract("attribute:nope?", m)).isNull();
    }

    @Test
    void nonJsonBodyIsAMappingException() {
        assertThatThrownBy(() -> extract("$.id", message("not json")))
                .isInstanceOf(MappingException.class)
                .hasMessageContaining("not valid JSON");
    }

    @Test
    void snsSourcesNeedAnEnvelope() {
        assertThatThrownBy(() -> extract("sns:topicArn", message("{}"))).isInstanceOf(MappingException.class);
        SnsEnvelope envelope = new SnsEnvelope("arn:t", "id", "subj", "ts", "{}", Map.of());
        InboundMessage m = new InboundMessage(Q, "m", "{}", Map.of(), Map.of(), envelope);
        assertThat(extract("sns:topicArn", m)).isEqualTo("arn:t");
        assertThat(extract("sns:subject", m)).isEqualTo("subj");
    }

    @Test
    void malformedExpressionsAreRejected() {
        for (String bad : new String[] {"", "foo", "$.", "$[", "$[x]", "header:x", "attribute:", "sns:nope"}) {
            assertThatThrownBy(() -> MessageSource.parse(bad)).as(bad).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
