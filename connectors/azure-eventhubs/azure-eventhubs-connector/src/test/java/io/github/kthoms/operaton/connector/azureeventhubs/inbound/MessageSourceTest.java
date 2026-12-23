/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MessageSourceTest {

    static InboundMessage message(String body) {
        return new InboundMessage(
                "hub",
                "grp",
                "1",
                42,
                "4711",
                body,
                body.length(),
                Map.of("tenant", "acme"),
                "mid",
                "application/json",
                "cid",
                "pk",
                Instant.ofEpochMilli(1_700_000_000_000L));
    }

    private static Object extract(String expression, String body) {
        return MessageSource.parse(expression).extract(message(body));
    }

    @Test
    void readsTheEventsOwnFields() {
        assertThat(extract("body", "{}")).isEqualTo("{}");
        assertThat(extract("messageId", "{}")).isEqualTo("mid");
        assertThat(extract("contentType", "{}")).isEqualTo("application/json");
        assertThat(extract("correlationId", "{}")).isEqualTo("cid");
        assertThat(extract("partitionKey", "{}")).isEqualTo("pk");
        assertThat(extract("eventHub", "{}")).isEqualTo("hub");
        assertThat(extract("consumerGroup", "{}")).isEqualTo("grp");
        assertThat(extract("partitionId", "{}")).isEqualTo("1");
        assertThat(extract("sequenceNumber", "{}")).isEqualTo(42L);
        assertThat(extract("offset", "{}")).isEqualTo("4711");
        assertThat(extract("enqueuedTime", "{}")).isEqualTo(1_700_000_000_000L);
        assertThat(extract("property:tenant", "{}")).isEqualTo("acme");
        assertThat(extract("const:fixed", "{}")).isEqualTo("fixed");
    }

    @Test
    void readsJsonPaths() {
        String body =
                "{\"order\":{\"id\":\"o-1\",\"total\":12.5,\"lines\":[{\"sku\":\"a\"},{\"sku\":\"b\"}],\"paid\":true},"
                        + "\"a.b\":\"dotted\",\"big\":12345678901}";
        assertThat(extract("$.order.id", body)).isEqualTo("o-1");
        assertThat(extract("$.order.total", body)).isEqualTo(12.5);
        assertThat(extract("$.order.paid", body)).isEqualTo(true);
        assertThat(extract("$.order.lines[1].sku", body)).isEqualTo("b");
        assertThat(extract("$['a.b']", body)).isEqualTo("dotted");
        assertThat(extract("$.big", body)).isEqualTo(12345678901L);
        assertThat(extract("$.order.lines", body)).isEqualTo("[{\"sku\":\"a\"},{\"sku\":\"b\"}]");
    }

    @Test
    void aHugeExponentIsParsedInConstantTimeAndSmallOnesStillWork() {
        org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            extract("$.a", "{\"a\":1e500000000}");
            extract("$.a", "{\"a\":[1e500000000]}");
            extract("$", "{\"a\":1e500000000}");
        });
        assertThat(extract("$.a", "{\"a\":1e5}")).isEqualTo(100000.0);
    }

    @Test
    void aMissingRequiredValueIsAMappingFailureNamingTheEventButNotThePayload() {
        assertThatThrownBy(() -> extract("$.nope", "{\"secret\":\"PAYLOAD\"}"))
                .isInstanceOf(MappingException.class)
                .hasMessageContaining("hub/1/42")
                .hasMessageNotContaining("PAYLOAD");
        assertThatThrownBy(() -> extract("property:absent", "{}")).isInstanceOf(MappingException.class);
    }

    @Test
    void anOptionalSourceYieldsNullWhenAbsent() {
        assertThat(extract("$.nope?", "{}")).isNull();
        assertThat(extract("property:absent?", "{}")).isNull();
        assertThat(extract("$.x?", "{\"x\":null}")).isNull();
    }

    @Test
    void aBodyThatIsNotJsonFailsWithoutQuotingIt() {
        assertThatThrownBy(() -> extract("$.id", "not json PAYLOAD-SECRET"))
                .isInstanceOf(MappingException.class)
                .hasMessageContaining("not valid JSON")
                .hasMessageNotContaining("PAYLOAD-SECRET");
        assertThatThrownBy(() -> extract("$.id", "")).isInstanceOf(MappingException.class);
    }

    @Test
    void malformedExpressionsFailWhenParsed() {
        assertThatThrownBy(() -> MessageSource.parse(" ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MessageSource.parse("subject")).hasMessageContaining("is not valid");
        assertThatThrownBy(() -> MessageSource.parse("property:")).hasMessageContaining("property name");
        assertThatThrownBy(() -> MessageSource.parse("$.a[")).hasMessageContaining("missing ']'");
        assertThatThrownBy(() -> MessageSource.parse("$..a")).hasMessageContaining("empty name");
        assertThatThrownBy(() -> MessageSource.parse("$[x]")).hasMessageContaining("neither an index");
    }

    @Test
    void theEventIdIdentifiesTheEventPerConsumerGroup() {
        assertThat(message("{}").eventId("conn", "sub")).isEqualTo("conn/sub/hub/grp/1/42");
        assertThat(message("{}").coordinates()).isEqualTo("hub/1/42");
    }
}
