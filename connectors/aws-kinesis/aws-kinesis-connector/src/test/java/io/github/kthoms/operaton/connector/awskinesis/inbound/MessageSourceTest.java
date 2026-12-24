/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class MessageSourceTest {

    private static InboundMessage message(String body) {
        return new InboundMessage(
                "orders",
                "shardId-000000000000",
                "4959",
                "pk-1",
                body,
                body.length(),
                Instant.ofEpochMilli(1_700_000_000_000L),
                new ObjectMapper());
    }

    private static Object extract(String expression, String body) {
        return MessageSource.parse(expression).extract(message(body));
    }

    @Test
    void metadataSourcesReadTheRecord() {
        assertThat(extract("partitionKey", "{}")).isEqualTo("pk-1");
        assertThat(extract("stream", "{}")).isEqualTo("orders");
        assertThat(extract("shardId", "{}")).isEqualTo("shardId-000000000000");
        assertThat(extract("sequenceNumber", "{}")).isEqualTo("4959");
        assertThat(extract("arrivalTime", "{}")).isEqualTo(1_700_000_000_000L);
        assertThat(extract("body", "plain text")).isEqualTo("plain text");
        assertThat(extract("const:fixed", "{}")).isEqualTo("fixed");
    }

    @Test
    void jsonPathsReturnTypedScalars() {
        String body = "{\"a\":{\"b\":[10,\"x\"]},\"flag\":true,\"price\":1.5}";
        assertThat(extract("$.a.b[0]", body)).isEqualTo(10L);
        assertThat(extract("$.a.b[1]", body)).isEqualTo("x");
        assertThat(extract("$.flag", body)).isEqualTo(true);
        assertThat(extract("$.price", body)).isEqualTo(1.5);
    }

    @Test
    void aMissingRequiredValueFailsAndAnOptionalOneIsNull() {
        assertThatThrownBy(() -> extract("$.missing", "{\"a\":1}"))
                .isInstanceOf(MappingException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("\"a\""));
        assertThat(extract("$.missing?", "{\"a\":1}")).isNull();
    }

    @Test
    void aBodyThatIsNoJsonIsAMappingFailureWithoutTheBodyInTheMessage() {
        assertThatThrownBy(() -> extract("$.a", "secret-not-json-4711"))
                .isInstanceOf(MappingException.class)
                .satisfies(e -> {
                    for (Throwable t = e; t != null; t = t.getCause()) {
                        assertThat(String.valueOf(t.getMessage())).doesNotContain("secret-not-json-4711");
                    }
                });
    }

    @Test
    void malformedExpressionsAreRefused() {
        for (String bad : new String[] {"", " ", "nothing", "$.a[", "$.a[x]"}) {
            assertThatThrownBy(() -> MessageSource.parse(bad)).as(bad).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
