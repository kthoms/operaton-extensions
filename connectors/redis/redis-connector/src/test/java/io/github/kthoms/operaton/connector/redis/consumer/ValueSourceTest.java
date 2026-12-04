/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;

class ValueSourceTest {

    static final InboundEntry ENTRY = new InboundEntry(
            "orders",
            "1700000000123-5",
            Map.of(
                    "orderId", "o-1",
                    "n", "42",
                    "payload",
                            "{\"amount\":250,\"ratio\":1.5,\"ok\":true,\"customer\":{\"name\":\"alice\"},\"items\":[{\"sku\":\"a\"},{\"sku\":\"b\"}],\"none\":null}",
                    "text", "plain"));

    static Object extract(String expression) {
        return ValueSource.parse(expression).extract(ENTRY);
    }

    @Test
    void metadata() {
        assertThat(extract("id")).isEqualTo("1700000000123-5");
        assertThat(extract("stream")).isEqualTo("orders");
        assertThat(extract("timestamp")).isEqualTo(1700000000123L);
    }

    @Test
    void fieldsAndShorthand() {
        assertThat(extract("field:orderId")).isEqualTo("o-1");
        assertThat(extract("$.orderId")).isEqualTo("o-1");
        assertThat(extract("$.n")).isEqualTo("42");
        assertThat(extract("fields").toString()).contains("\"orderId\":\"o-1\"").contains("\"text\":\"plain\"");
    }

    @Test
    void jsonPathIntoAField() {
        assertThat(extract("field:payload#$.amount")).isEqualTo(250L);
        assertThat(extract("field:payload#$.ratio")).isEqualTo(1.5d);
        assertThat(extract("field:payload#$.ok")).isEqualTo(true);
        assertThat(extract("field:payload#$.customer.name")).isEqualTo("alice");
        assertThat(extract("field:payload#$.items[1].sku")).isEqualTo("b");
        assertThat(extract("field:payload#$.customer")).isEqualTo("{\"name\":\"alice\"}");
        assertThat(extract("$.payload.customer.name")).isEqualTo("alice");
    }

    @Test
    void constants() {
        assertThat(extract("const:eu-west")).isEqualTo("eu-west");
    }

    @Test
    void requiredAbsentValuesFailAndOptionalOnesAreNull() {
        assertThatThrownBy(() -> extract("field:missing"))
                .isInstanceOf(MappingException.class)
                .hasMessageContaining("source 'field:missing' yields no value");
        assertThat(extract("field:missing?")).isNull();
        assertThat(extract("field:missing#$.a?")).isNull();
        assertThatThrownBy(() -> extract("field:payload#$.none")).isInstanceOf(MappingException.class);
        assertThat(extract("field:payload#$.none?")).isNull();
        assertThatThrownBy(() -> extract("field:payload#$.nothing.deeper")).isInstanceOf(MappingException.class);
    }

    @Test
    void aFieldThatIsNotJsonIsAMappingError() {
        assertThatThrownBy(() -> extract("field:text#$.a"))
                .isInstanceOf(MappingException.class)
                .hasMessageContaining("field 'text' is not valid JSON");
        assertThatThrownBy(() -> extract("field:missing#$.a"))
                .isInstanceOf(MappingException.class)
                .hasMessageContaining("field 'missing' is absent");
    }

    @Test
    void malformedExpressionsAreRejectedAtParseTime() {
        assertThatThrownBy(() -> ValueSource.parse("")).hasMessageContaining("must not be blank");
        assertThatThrownBy(() -> ValueSource.parse("body")).hasMessageContaining("is not valid");
        assertThatThrownBy(() -> ValueSource.parse("field:")).hasMessageContaining("field name is missing");
        assertThatThrownBy(() -> ValueSource.parse("field:a#b")).hasMessageContaining("JSON path starting with '$'");
        assertThatThrownBy(() -> ValueSource.parse("$")).hasMessageContaining("must start with a field name");
        assertThatThrownBy(() -> ValueSource.parse("$[0]")).hasMessageContaining("must start with a field name");
        assertThatThrownBy(() -> ValueSource.parse("$.a[x]"))
                .hasMessageContaining("neither an index nor a quoted name");
    }
}
