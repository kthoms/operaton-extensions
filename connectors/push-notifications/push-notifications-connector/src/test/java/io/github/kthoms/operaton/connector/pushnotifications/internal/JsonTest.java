/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.pushnotifications.PushNotificationsException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The JSON reader and writer take provider answers and process data: depth, escapes and malformed text (SEC-10). */
class JsonTest {

    private static String nestedArrays(int depth) {
        return "[".repeat(depth) + "]".repeat(depth);
    }

    private static Object nestedLists(int depth) {
        Object value = "leaf";
        for (int i = 0; i < depth; i++) {
            value = List.of(value);
        }
        return value;
    }

    @Test
    void theReaderAcceptsTheMaximumNestingAndRejectsOneMore() {
        assertThat(Json.read(nestedArrays(Json.MAX_DEPTH))).isInstanceOf(List.class);
        assertThatThrownBy(() -> Json.read(nestedArrays(Json.MAX_DEPTH + 1)))
                .isInstanceOf(PushNotificationsException.class)
                .hasMessageContaining("nesting deeper than 64");
    }

    @Test
    void theReaderRejectsDeepObjectsToo() {
        String deep = "{\"a\":".repeat(Json.MAX_DEPTH + 1) + "1" + "}".repeat(Json.MAX_DEPTH + 1);
        assertThatThrownBy(() -> Json.read(deep))
                .isInstanceOf(PushNotificationsException.class)
                .hasMessageContaining("nesting deeper than 64");
    }

    @Test
    void aVeryDeepDocumentFailsWithAnExceptionOfTheConnectorNotAStackOverflow() {
        String deep = nestedArrays(100_000);
        assertThatThrownBy(() -> Json.read(deep)).isInstanceOf(PushNotificationsException.class);
    }

    @Test
    void theWriterAcceptsTheMaximumNestingAndRejectsOneMore() {
        assertThat(Json.write(nestedLists(Json.MAX_DEPTH))).startsWith("[").endsWith("]");
        assertThatThrownBy(() -> Json.write(nestedLists(Json.MAX_DEPTH + 1)))
                .isInstanceOf(PushNotificationsException.class)
                .hasMessageContaining("nesting deeper than 64");
    }

    @Test
    void aMapOrListThatContainsItselfFailsInsteadOfOverflowingTheStack() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("self", map);
        assertThatThrownBy(() -> Json.write(map)).isInstanceOf(PushNotificationsException.class);
        List<Object> list = new ArrayList<>();
        list.add(list);
        assertThatThrownBy(() -> Json.write(list)).isInstanceOf(PushNotificationsException.class);
    }

    @Test
    void writesEscapesAndNestedValues() {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("text", "a \"quoted\" line\nbreak\t\\ \u0001 \u2028");
        value.put("list", List.of(1, true));
        assertThat(Json.write(value))
                .isEqualTo("{\"text\":\"a \\\"quoted\\\" line\\nbreak\\t\\\\ \\u0001 \\u2028\",\"list\":[1,true]}");
    }

    @Test
    void readsEscapesAndArrays() {
        assertThat(Json.read("[\"a\\u00e4\\n\\/\",null,false,1.5,7]"))
                .isEqualTo(java.util.Arrays.asList("a\u00e4\n/", null, false, 1.5, 7L));
    }

    @Test
    void aSurrogatePairIsWrittenAsIsAndReadFromItsEscapes() {
        String smile = "\uD83D\uDE00";
        assertThat(Json.write(smile)).isEqualTo("\"" + smile + "\"");
        assertThat(Json.read("\"\\ud83d\\ude00\"")).isEqualTo(smile);
    }

    @Test
    void aLoneSurrogateEscapeIsReadAsItIs() {
        assertThat(Json.read("\"\\ud800\"")).isEqualTo("\ud800");
    }

    @ParameterizedTest
    @ValueSource(strings = {"{} x", "[1]]", "1 2", "\"a\"\"b\""})
    void rejectsTrailingGarbage(String text) {
        assertThatThrownBy(() -> Json.read(text))
                .isInstanceOf(PushNotificationsException.class)
                .hasMessageContaining("unexpected content after the JSON document");
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"a\":", "\"abc", "\"\\u12\"", "\"\\uZZZZ\"", "\"\\q\"", "[1,", "tru", ""})
    void rejectsTruncatedOrMalformedText(String text) {
        assertThatThrownBy(() -> Json.read(text)).isInstanceOf(PushNotificationsException.class);
    }

    @Test
    void aNonObjectIsRefusedByReadObject() {
        assertThatThrownBy(() -> Json.readObject("[1]"))
                .isInstanceOf(PushNotificationsException.class)
                .hasMessageContaining("Expected a JSON object");
    }
}
