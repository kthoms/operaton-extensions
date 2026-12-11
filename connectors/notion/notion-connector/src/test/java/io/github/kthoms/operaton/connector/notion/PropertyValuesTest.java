/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.notion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PropertyValuesTest {

    private static String json(String type, Object value) {
        return Json.write(PropertyValues.toNotion("op", "P", type, value));
    }

    @Test
    void convertsEveryWritableTypeAtItsBoundaries() {
        assertThat(json("title", "x")).isEqualTo("{\"title\":[{\"type\":\"text\",\"text\":{\"content\":\"x\"}}]}");
        assertThat(json("title", null)).isEqualTo("{\"title\":[]}");
        assertThat(json("rich_text", "")).isEqualTo("{\"rich_text\":[]}");
        assertThat(json("number", 0)).isEqualTo("{\"number\":0}");
        assertThat(json("number", -1.5)).isEqualTo("{\"number\":-1.5}");
        assertThat(json("number", " 12 ")).isEqualTo("{\"number\":12}");
        assertThat(json("number", new BigDecimal("1E+3"))).isEqualTo("{\"number\":1000}");
        assertThat(json("number", null)).isEqualTo("{\"number\":null}");
        assertThat(json("checkbox", true)).isEqualTo("{\"checkbox\":true}");
        assertThat(json("checkbox", "FALSE")).isEqualTo("{\"checkbox\":false}");
        assertThat(json("select", "A")).isEqualTo("{\"select\":{\"name\":\"A\"}}");
        assertThat(json("status", null)).isEqualTo("{\"status\":null}");
        assertThat(json("multi_select", List.of("a", " b ")))
                .isEqualTo("{\"multi_select\":[{\"name\":\"a\"},{\"name\":\"b\"}]}");
        assertThat(json("multi_select", null)).isEqualTo("{\"multi_select\":[]}");
        assertThat(json("date", "2026-03-01T10:00:00Z")).isEqualTo("{\"date\":{\"start\":\"2026-03-01T10:00:00Z\"}}");
        assertThat(json("date", java.util.Date.from(java.time.Instant.parse("2026-03-01T10:00:00Z"))))
                .isEqualTo("{\"date\":{\"start\":\"2026-03-01T10:00:00Z\"}}");
        // java.sql.Date (a JDBC result) has no time part and its toInstant() throws
        assertThat(json("date", java.sql.Date.valueOf("2026-03-01")))
                .isEqualTo("{\"date\":{\"start\":\"2026-03-01\"}}");
        assertThat(json(
                        "date",
                        new java.sql.Timestamp(
                                java.time.Instant.parse("2026-03-01T10:00:00Z").toEpochMilli())))
                .isEqualTo("{\"date\":{\"start\":\"2026-03-01T10:00:00Z\"}}");
        assertThatThrownBy(() -> json("date", java.sql.Time.valueOf("10:00:00")))
                .hasMessageContaining("not a java.sql.Time");
        assertThat(json("url", "https://x.example")).isEqualTo("{\"url\":\"https://x.example\"}");
        assertThat(json("email", "a@b.example")).isEqualTo("{\"email\":\"a@b.example\"}");
        assertThat(json("phone_number", null)).isEqualTo("{\"phone_number\":null}");
    }

    @Test
    void refusesValuesThatDoNotFitTheirType() {
        assertThatThrownBy(() -> json("number", Double.NaN)).hasMessageContaining("(number) needs a number");
        assertThatThrownBy(() -> json("number", "1,5")).hasMessageContaining("(number) needs a number");
        assertThatThrownBy(() -> json("checkbox", "yes")).hasMessageContaining("(checkbox) needs true or false");
        assertThatThrownBy(() -> json("checkbox", null)).hasMessageContaining("(checkbox) needs true or false");
        assertThatThrownBy(() -> json("select", " ")).hasMessageContaining("has a blank value");
        assertThatThrownBy(() -> json("select", List.of("a"))).hasMessageContaining("needs a single value");
        assertThat(json("multi_select", "a,,b,")).isEqualTo("{\"multi_select\":[{\"name\":\"a\"},{\"name\":\"b\"}]}");
        assertThatThrownBy(() -> json("multi_select", List.of("a,b"))).hasMessageContaining("must not contain a comma");
        assertThatThrownBy(() -> json("title", Map.of())).hasMessageContaining("plain value of type");
        assertThatThrownBy(() -> json("relation", "x")).hasMessageContaining("unsupported type 'relation'");
    }

    @Test
    void splitsRichTextAtTheLimitWithoutBreakingSurrogatePairs() {
        assertThat(PropertyValues.richText("op", "t", "a".repeat(2000))).hasSize(1);
        assertThat(PropertyValues.richText("op", "t", "a".repeat(2001))).hasSize(2);
        String emoji = "😀"; // one code point, two chars
        List<Object> parts = PropertyValues.richText("op", "t", "a".repeat(1999) + emoji + "z");
        assertThat(parts).hasSize(2);
        String first = (String) ((Map<?, ?>) ((Map<?, ?>) parts.get(0)).get("text")).get("content");
        assertThat(first).isEqualTo("a".repeat(1999));
        assertThat(PropertyValues.richText("op", "t", "a".repeat(200_000))).hasSize(100);
        assertThatThrownBy(() -> PropertyValues.richText("op", "t", "a".repeat(200_001)))
                .hasMessageContaining("longer than 200000 characters");
    }

    @Test
    void flattensEverySupportedAnswerType() {
        assertThat(flat("title", List.of(Map.of("plain_text", "a"), Map.of("plain_text", "b"))))
                .isEqualTo("ab");
        assertThat(flat("rich_text", List.of())).isEqualTo("");
        assertThat(flat("number", 3)).isEqualTo(3);
        assertThat(flat("number", null)).isNull();
        assertThat(flat("checkbox", true)).isEqualTo(true);
        assertThat(flat("select", Map.of("name", "A"))).isEqualTo("A");
        assertThat(flat("select", null)).isNull();
        assertThat(flat("multi_select", List.of(Map.of("name", "a"), Map.of("name", "b"))))
                .isEqualTo(List.of("a", "b"));
        assertThat(flat("date", Map.of("start", "2026-03-01", "end", "2026-03-02")))
                .isEqualTo("2026-03-01");
        assertThat(flat("url", "https://x.example")).isEqualTo("https://x.example");
        assertThat(flat("formula", Map.of("type", "number", "number", 4))).isEqualTo(4);
        assertThat(flat("formula", Map.of("type", "string", "string", "s"))).isEqualTo("s");
        assertThatThrownBy(() -> flat("rollup", Map.of())).hasMessageContaining("has the type 'rollup'");
        assertThatThrownBy(() -> flat("formula", Map.of("type", "weird")))
                .hasMessageContaining("formula result type 'weird'");
        assertThatThrownBy(() -> PropertyValues.fromNotion("op", "P", "text")).hasMessageContaining("has no type");
    }

    private static Object flat(String type, Object value) {
        Map<String, Object> property = new java.util.HashMap<>();
        property.put("type", type);
        property.put(type, value);
        return PropertyValues.fromNotion("op", "P", property);
    }
}
