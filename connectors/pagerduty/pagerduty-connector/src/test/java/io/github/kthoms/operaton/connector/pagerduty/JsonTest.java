/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pagerduty;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class JsonTest {

    @Test
    void writesNestedValues() {
        Map<String, Object> value = new java.util.LinkedHashMap<>();
        value.put("text", "a \"quoted\" line\nbreak");
        value.put("list", List.of(1, true));
        value.put("details", Map.of("count", 2));
        assertThat(Json.write(value))
                .isEqualTo("{\"text\":\"a \\\"quoted\\\" line\\nbreak\",\"list\":[1,true],\"details\":{\"count\":2}}");
    }

    @Test
    void readsTheEventsApiAnswer() {
        Map<String, Object> answer =
                Json.readObject("{\"status\":\"success\",\"message\":\"Event processed\",\"dedup_key\":\"k-1\"}");
        assertThat(answer).containsEntry("status", "success").containsEntry("dedup_key", "k-1");
    }

    @Test
    void readsArraysAndEscapes() {
        assertThat(Json.read("[\"a\\u00e4\",null,false,1.5]"))
                .isEqualTo(java.util.Arrays.asList("aä", null, false, new java.math.BigDecimal("1.5")));
    }

    @Test
    void rejectsTrailingCharacters() {
        assertThatThrownBy(() -> Json.read("{} x")).isInstanceOf(PagerDutyException.class);
    }

    @Test
    void rejectsTruncatedText() {
        assertThatThrownBy(() -> Json.read("{\"a\":")).isInstanceOf(PagerDutyException.class);
    }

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
                .isInstanceOf(PagerDutyException.class)
                .hasMessageContaining("nesting deeper than 64");
    }

    @Test
    void theReaderRejectsDeepObjectsToo() {
        String deep = "{\"a\":".repeat(Json.MAX_DEPTH + 1) + "1" + "}".repeat(Json.MAX_DEPTH + 1);
        assertThatThrownBy(() -> Json.read(deep))
                .isInstanceOf(PagerDutyException.class)
                .hasMessageContaining("nesting deeper than 64");
    }

    @Test
    void theWriterAcceptsTheMaximumNestingAndRejectsOneMore() {
        assertThat(Json.write(nestedLists(Json.MAX_DEPTH))).startsWith("[").endsWith("]");
        assertThatThrownBy(() -> Json.write(nestedLists(Json.MAX_DEPTH + 1)))
                .isInstanceOf(PagerDutyException.class)
                .hasMessageContaining("nesting deeper than 64");
    }

    @Test
    void aMapThatContainsItselfFailsInsteadOfOverflowingTheStack() {
        Map<String, Object> loop = new LinkedHashMap<>();
        loop.put("self", loop);
        assertThatThrownBy(() -> Json.write(loop))
                .isInstanceOf(PagerDutyException.class)
                .hasMessageContaining("nesting deeper than 64");
    }

    @Test
    void aListThatContainsItselfFails() {
        List<Object> loop = new ArrayList<>();
        loop.add(loop);
        assertThatThrownBy(() -> Json.write(loop)).isInstanceOf(PagerDutyException.class);
    }

    @ParameterizedTest
    @ValueSource(doubles = {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY})
    void nonFiniteDoublesAreRefused(double number) {
        assertThatThrownBy(() -> Json.write(Map.of("n", number)))
                .isInstanceOf(PagerDutyException.class)
                .hasMessageContaining("NaN or Infinity");
    }

    @ParameterizedTest
    @ValueSource(floats = {Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY})
    void nonFiniteFloatsAreRefused(float number) {
        assertThatThrownBy(() -> Json.write(List.of(number)))
                .isInstanceOf(PagerDutyException.class)
                .hasMessageContaining("NaN or Infinity");
    }

    @Test
    void finiteNumbersAreWritten() {
        assertThat(Json.write(List.of(1.5d, 2.5f, 3L))).isEqualTo("[1.5,2.5,3]");
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"\\u12\"", "\"\\u12", "\"\\uZZZZ\"", "\"\\u-123\"", "\"\\u+123\"", "\"\\u"})
    void aMalformedUnicodeEscapeIsAPagerDutyException(String text) {
        assertThatThrownBy(() -> Json.read(text)).isInstanceOf(PagerDutyException.class);
    }

    @Test
    void aLoneSurrogateEscapeIsReadAndWrittenEscapedNotAsAQuestionMark() {
        Object read = Json.read("\"\\ud800\"");
        assertThat(read).isEqualTo("\ud800");
        assertThat(Json.write(read)).isEqualTo("\"\\ud800\"");
    }

    @Test
    void aSurrogatePairIsWrittenAsIs() {
        String smile = "\uD83D\uDE00";
        assertThat(Json.write(smile)).isEqualTo("\"" + smile + "\"");
        assertThat(Json.read("\"\\ud83d\\ude00\"")).isEqualTo(smile);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void emptyInputIsAPagerDutyException(String text) {
        assertThatThrownBy(() -> Json.read(text)).isInstanceOf(PagerDutyException.class);
        assertThatThrownBy(() -> Json.readObject(text)).isInstanceOf(PagerDutyException.class);
    }

    @Test
    void aNonObjectIsRefusedByReadObject() {
        assertThatThrownBy(() -> Json.readObject("[1]"))
                .isInstanceOf(PagerDutyException.class)
                .hasMessageContaining("not an object");
    }

    @Test
    void aNonTextKeyIsRefusedByTheWriter() {
        assertThatThrownBy(() -> Json.write(Map.of(1, "x")))
                .isInstanceOf(PagerDutyException.class)
                .hasMessageContaining("text keys");
    }

    @Test
    void aNumberWithAHugeExponentFailsFastInsteadOfExpanding() {
        org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(
                java.time.Duration.ofSeconds(1),
                () -> assertThatThrownBy(() -> Json.read("{\"a\":1e500000000}"))
                        .isInstanceOf(PagerDutyException.class)
                        .hasMessageContaining("more than 1000 integer digits"));
    }

    @Test
    void integersUpToTheDigitLimitStayExactIntegers() {
        assertThat(Json.read("1e5")).isEqualTo(java.math.BigInteger.valueOf(100000));
        assertThat(Json.read("-12")).isEqualTo(java.math.BigInteger.valueOf(-12));
        assertThat(Json.read("1e999")).isEqualTo(java.math.BigInteger.TEN.pow(999));
        assertThat(Json.read("9".repeat(1000))).isEqualTo(new java.math.BigInteger("9".repeat(1000)));
        assertThatThrownBy(() -> Json.read("1e1000")).isInstanceOf(PagerDutyException.class);
        assertThat(Json.read("1.5")).isEqualTo(new java.math.BigDecimal("1.5"));
    }
}
