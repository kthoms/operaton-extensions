/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.nats.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** The value source expressions over an inbound message; no server needed. */
class ValueSourceTest {

    private static InboundMessage message(String body) {
        return new InboundMessage(
                "orders.created",
                "ORDERS",
                "engine",
                42,
                7,
                2,
                1_700_000_000_000L,
                "m-1",
                Map.of("traceparent", "00-a-b-01", "X-Tenant", "t1"),
                body);
    }

    @Test
    void connectorOwnedHeadersAreDecodedAutomaticallyAndTheOtherFormsAreExplicit() {
        InboundMessage message = new InboundMessage(
                "s",
                "S",
                "c",
                1,
                1,
                1,
                0,
                null,
                Map.of(
                        "Operaton-Business-Key", "M%C3%BCller-1 100%25 a%2Bb",
                        "Dlt-Reason", "gr%C3%B6%C3%9Fe",
                        "X-Plain", "50%25",
                        "Operaton-Broken", "%zz"),
                "{}");

        assertThat(ValueSource.parse("header:Operaton-Business-Key").extract(message))
                .isEqualTo("Müller-1 100% a+b");
        assertThat(ValueSource.parse("header:Dlt-Reason").extract(message)).isEqualTo("größe");
        assertThat(ValueSource.parse("header:X-Plain").extract(message))
                .as("not connector-owned")
                .isEqualTo("50%25");
        assertThat(ValueSource.parse("header-decoded:X-Plain").extract(message)).isEqualTo("50%");
        assertThat(ValueSource.parse("header-raw:Operaton-Business-Key").extract(message))
                .isEqualTo("M%C3%BCller-1 100%25 a%2Bb");
        assertThat(ValueSource.parse("header-decoded:Absent?").extract(message)).isNull();
        // a malformed value is poison and never read as the raw text; header-raw: reads it
        assertThatThrownBy(() -> ValueSource.parse("header:Operaton-Broken").extract(message))
                .isInstanceOf(MappingException.class)
                .hasMessageContaining("header-raw:")
                .hasMessageNotContaining("%zz");
        assertThat(ValueSource.parse("header-raw:Operaton-Broken").extract(message))
                .isEqualTo("%zz");
        assertThatThrownBy(() -> ValueSource.parse("header-decoded:")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theJsonBodyIsParsedOnceHoweverManySourcesReadIt() {
        InboundMessage message = message("{\"a\":1,\"b\":{\"c\":\"x\"},\"d\":[true]}");

        assertThat(message.jsonParses()).isZero();
        assertThat(ValueSource.parse("$.a").extract(message)).isEqualTo(1L);
        assertThat(ValueSource.parse("$.b.c").extract(message)).isEqualTo("x");
        assertThat(ValueSource.parse("$.d[0]").extract(message)).isEqualTo(true);
        assertThat(ValueSource.parse("$.missing?").extract(message)).isNull();
        assertThat(ValueSource.parse("$").extract(message)).isNotNull();
        assertThat(message.jsonParses()).as("parses for five JSON sources").isEqualTo(1);
        assertThat(ValueSource.parse("body").extract(message)).isNotNull();
        assertThat(message("not json").jsonParses()).isZero();
    }

    @Test
    void messageAttributesAreAvailable() {
        InboundMessage message = message("{}");

        assertThat(ValueSource.parse("body").extract(message)).isEqualTo("{}");
        assertThat(ValueSource.parse("subject").extract(message)).isEqualTo("orders.created");
        assertThat(ValueSource.parse("stream").extract(message)).isEqualTo("ORDERS");
        assertThat(ValueSource.parse("streamSequence").extract(message)).isEqualTo(42L);
        assertThat(ValueSource.parse("consumerSequence").extract(message)).isEqualTo(7L);
        assertThat(ValueSource.parse("messageId").extract(message)).isEqualTo("m-1");
        assertThat(ValueSource.parse("deliveryCount").extract(message)).isEqualTo(2L);
        assertThat(ValueSource.parse("redelivered").extract(message)).isEqualTo(true);
        assertThat(ValueSource.parse("timestamp").extract(message)).isEqualTo(1_700_000_000_000L);
        assertThat(ValueSource.parse("header:X-Tenant").extract(message)).isEqualTo("t1");
        assertThat(ValueSource.parse("const:fixed").extract(message)).isEqualTo("fixed");
    }

    @Test
    void jsonPathsReachScalarsObjectsAndArrays() {
        InboundMessage message =
                message("{\"a\":{\"b\":[10,{\"c\":\"deep\"}]},\"n\":1.5,\"t\":true,\"big\":12345678901234567890}");

        assertThat(ValueSource.parse("$.a.b[0]").extract(message)).isEqualTo(10L);
        assertThat(ValueSource.parse("$.a.b[1].c").extract(message)).isEqualTo("deep");
        assertThat(ValueSource.parse("$.n").extract(message)).isEqualTo(1.5);
        assertThat(ValueSource.parse("$.t").extract(message)).isEqualTo(true);
        assertThat(ValueSource.parse("$.big").extract(message)).isEqualTo("12345678901234567890");
        assertThat(ValueSource.parse("$.a.b[1]").extract(message)).isEqualTo("{\"c\":\"deep\"}");
        assertThat(ValueSource.parse("$['a'].b[0]").extract(message)).isEqualTo(10L);
    }

    @Test
    void absentValuesFailUnlessTheSourceIsOptional() {
        InboundMessage message = message("{\"a\":null}");

        assertThatThrownBy(() -> ValueSource.parse("$.missing").extract(message))
                .isInstanceOf(MappingException.class)
                .hasMessageContaining("yields no value");
        assertThatThrownBy(() -> ValueSource.parse("$.a").extract(message)).isInstanceOf(MappingException.class);
        assertThatThrownBy(() -> ValueSource.parse("header:Absent").extract(message))
                .isInstanceOf(MappingException.class);
        assertThat(ValueSource.parse("$.missing?").extract(message)).isNull();
        assertThat(ValueSource.parse("header:Absent?").extract(message)).isNull();
    }

    @Test
    void aBodyThatIsNotJsonIsAMappingFailureThatNamesNoPayload() {
        InboundMessage message = message("secret-not-json");

        assertThatThrownBy(() -> ValueSource.parse("$.x").extract(message))
                .isInstanceOf(MappingException.class)
                .hasMessageContaining("not valid JSON")
                .hasMessageNotContaining("secret-not-json");
        assertThatThrownBy(() -> ValueSource.parse("$.x").extract(message("  ")))
                .isInstanceOf(MappingException.class)
                .hasMessageContaining("empty body");
    }

    @Test
    void malformedExpressionsAreRejectedWhenParsed() {
        assertThatThrownBy(() -> ValueSource.parse(" ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ValueSource.parse("nonsense")).hasMessageContaining("is not valid");
        assertThatThrownBy(() -> ValueSource.parse("header:")).hasMessageContaining("header name is missing");
        assertThatThrownBy(() -> ValueSource.parse("$.a[x]")).hasMessageContaining("neither an index");
        assertThatThrownBy(() -> ValueSource.parse("$.a[1")).hasMessageContaining("missing ']'");
        assertThatThrownBy(() -> ValueSource.parse("$..a")).hasMessageContaining("empty name");
    }
}
