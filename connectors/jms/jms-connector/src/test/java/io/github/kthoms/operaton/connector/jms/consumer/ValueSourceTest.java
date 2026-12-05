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
package io.github.kthoms.operaton.connector.jms.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;

class ValueSourceTest {

    private static InboundMessage message(String body) {
        return new InboundMessage(
                "orders",
                true,
                3,
                "ID:1",
                "corr-1",
                "order",
                1_700_000_000_000L,
                Map.of("traceparent", "00-abc"),
                body);
    }

    private static Object extract(String expression, String body) {
        return ValueSource.parse(expression).extract(message(body));
    }

    @Test
    void metadataSources() {
        assertThat(extract("destination", "{}")).isEqualTo("orders");
        assertThat(extract("messageId", "{}")).isEqualTo("ID:1");
        assertThat(extract("correlationId", "{}")).isEqualTo("corr-1");
        assertThat(extract("type", "{}")).isEqualTo("order");
        assertThat(extract("redelivered", "{}")).isEqualTo(true);
        assertThat(extract("deliveryCount", "{}")).isEqualTo(3L);
        assertThat(extract("timestamp", "{}")).isEqualTo(1_700_000_000_000L);
        assertThat(extract("property:traceparent", "{}")).isEqualTo("00-abc");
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
    void requiredSourcesFailAndOptionalOnesDoNot() {
        assertThat(extract("$.missing?", "{}")).isNull();
        assertThat(extract("property:absent?", "{}")).isNull();
        assertThatThrownBy(() -> extract("$.missing", "{}")).isInstanceOf(MappingException.class);
        assertThatThrownBy(() -> extract("property:absent", "{}")).isInstanceOf(MappingException.class);
        assertThatThrownBy(() -> extract("$.a", "not json"))
                .isInstanceOf(MappingException.class)
                .hasMessageContaining("not valid JSON");
        assertThatThrownBy(() -> extract("$.a", "")).isInstanceOf(MappingException.class);
    }

    @Test
    void malformedExpressionsAreRejected() {
        assertThatThrownBy(() -> ValueSource.parse("nonsense")).hasMessageContaining("not valid");
        assertThatThrownBy(() -> ValueSource.parse("header:x")).hasMessageContaining("not valid");
        assertThatThrownBy(() -> ValueSource.parse("$.")).hasMessageContaining("empty name");
        assertThatThrownBy(() -> ValueSource.parse("$[x]")).hasMessageContaining("neither an index");
        assertThatThrownBy(() -> ValueSource.parse("property:")).hasMessageContaining("property name");
        assertThatThrownBy(() -> ValueSource.parse(" ")).hasMessageContaining("blank");
    }
}
