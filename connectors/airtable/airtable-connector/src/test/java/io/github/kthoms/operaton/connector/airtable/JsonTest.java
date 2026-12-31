/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.airtable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The JSON reader and writer: numbers without loss, escapes, the depth limit and malformed input. */
class JsonTest {

    // --- numbers --------------------------------------------------------------------------------

    @Test
    void an18DigitCurrencyValueKeepsEveryDigit() {
        Object amount = Json.readObject("{\"Amount\":123456789012345.678}").get("Amount");

        assertThat(amount).isEqualTo(new BigDecimal("123456789012345.678"));
        // a double would have rounded it to 123456789012345.67
        assertThat(Json.write(Map.of("Amount", amount))).isEqualTo("{\"Amount\":123456789012345.678}");
    }

    @Test
    void exponentsAndNegativeZeroAreDecimalsOfTheSameValue() {
        assertThat(Json.read("1e2")).isInstanceOf(BigDecimal.class);
        assertThat((BigDecimal) Json.read("1e2")).isEqualByComparingTo("100");
        assertThat((BigDecimal) Json.read("1.5E-3")).isEqualByComparingTo("0.0015");
        assertThat((BigDecimal) Json.read("-0.0")).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(Json.read("-0")).isEqualTo(0L);
    }

    @Test
    void integersAreLongsAndBigIntegersBeyondTheLongRange() {
        assertThat(Json.read("42")).isEqualTo(42L);
        assertThat(Json.read("9223372036854775807")).isEqualTo(Long.MAX_VALUE);
        assertThat(Json.read("-9223372036854775808")).isEqualTo(Long.MIN_VALUE);
        assertThat(Json.read("9223372036854775808")).isEqualTo(new BigInteger("9223372036854775808"));
        assertThat(Json.read("-123456789012345678901234567890"))
                .isEqualTo(new BigInteger("-123456789012345678901234567890"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"01", "1.", ".5", "1e", "1e+", "--1", "1.2.3", "+1", "-", "1-2", "0x10", "1E99999999999"})
    void malformedNumbersFailLoudly(String number) {
        assertThatThrownBy(() -> Json.read(number))
                .isInstanceOf(AirtableException.class)
                .hasMessageContaining("Invalid JSON");
    }

    /** A short text can name a number that expands to gigabytes: refused when read, never expanded. */
    @ParameterizedTest
    @ValueSource(strings = {"1e999999999", "1e-999999999", "1E+1000", "1e-1001", "5.5e99999", "-1e999999999"})
    void aNumberWhoseExponentExpandsBeyondTheLimitIsRefusedWhenRead(String number) {
        assertThatThrownBy(() -> Json.read(number))
                .isInstanceOf(AirtableException.class)
                .hasMessageContaining("number out of range")
                .hasMessageContaining("1000 digits");
        assertThatThrownBy(() -> Json.read("{\"Amount\":" + number + "}")).hasMessageContaining("number out of range");
    }

    @Test
    void theExpansionLimitIsExactAndALargeValueStillRoundTrips() {
        // 1e999 has 1000 integer digits, 1e-1000 has 1000 decimal places: the last accepted values
        assertThat((BigDecimal) Json.read("1e999")).isEqualByComparingTo(BigDecimal.TEN.pow(999));
        assertThat(Json.write(Json.read("1e999")))
                .hasSize(1000)
                .startsWith("1000")
                .matches("10+");
        assertThat((BigDecimal) Json.read("1e-1000")).isEqualByComparingTo(new BigDecimal("1e-1000"));
        // 1e1000 has 1001 integer digits, 1e-1001 has 1001 decimal places
        assertThatThrownBy(() -> Json.read("1e1000")).hasMessageContaining("number out of range");
        assertThatThrownBy(() -> Json.read("1e-1001")).hasMessageContaining("number out of range");
        // a normal large value
        assertThat(Json.write(Json.read("9.99999999999999999e17"))).isEqualTo("999999999999999999");
    }

    @Test
    void aBigDecimalGivenAsAJavaValueIsRefusedWhenWritten() {
        assertThatThrownBy(() -> Json.write(new BigDecimal("1e999999999")))
                .isInstanceOf(AirtableException.class)
                .hasMessageContaining("expands to more than 1000 digits");
        assertThatThrownBy(() -> Json.write(Map.of("Amount", new BigDecimal("1e-999999999"))))
                .hasMessageContaining("expands to more than 1000 digits");
        assertThat(Json.write(new BigDecimal("1e999"))).hasSize(1000);
        assertThat(Json.write(new BigDecimal("12345678901234567.8"))).isEqualTo("12345678901234567.8");
    }

    @Test
    void anOverlongNumberFails() {
        assertThatThrownBy(() -> Json.read("1".repeat(1001))).hasMessageContaining("number longer than 1000");
    }

    // --- strings ---------------------------------------------------------------------------------

    @Test
    void escapesRoundTrip() {
        String text = "quote \" backslash \\ slash / nl \n cr \r tab \t bs \b ff \f nul \u0000 ls \u2028 é 😀";

        String json = Json.write(text);

        assertThat(json).doesNotContain("\n").contains("\\u0000").contains("\\u2028");
        assertThat(Json.read(json)).isEqualTo(text);
        assertThat(Json.read("\"\\/\"")).isEqualTo("/");
    }

    @Test
    void unicodeEscapesAreDecodedIncludingSurrogatePairs() {
        assertThat(Json.read("\"\\u00e9\\u00C9\"")).isEqualTo("éÉ");
        assertThat(Json.read("\"\\ud83d\\ude00\"")).isEqualTo("😀");
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"\\u-001\"", "\"\\u+fff\"", "\"\\u12\"", "\"\\u12g4\"", "\"\\u١٢٣٤\"", "\"\\x41\""})
    void malformedEscapesFail(String json) {
        assertThatThrownBy(() -> Json.read(json))
                .isInstanceOf(AirtableException.class)
                .hasMessageContaining("Invalid JSON");
    }

    @Test
    void rawControlCharactersAndUnterminatedStringsFail() {
        assertThatThrownBy(() -> Json.read("\"a\nb\"")).hasMessageContaining("control character");
        assertThatThrownBy(() -> Json.read("\"abc")).hasMessageContaining("unterminated string");
        assertThatThrownBy(() -> Json.read("\"abc\\")).hasMessageContaining("unterminated escape");
    }

    // --- structure -------------------------------------------------------------------------------

    @Test
    void writingNestsUpTo64LevelsAndRefusesDeeperValuesAndCycles() {
        Object nested = "leaf";
        for (int i = 0; i < 64; i++) {
            nested = List.of(nested);
        }
        assertThat(Json.write(nested)).isEqualTo("[".repeat(64) + "\"leaf\"" + "]".repeat(64));
        Object deeper = List.of(nested);
        assertThatThrownBy(() -> Json.write(deeper))
                .isInstanceOf(AirtableException.class)
                .hasMessage("Cannot write JSON nested deeper than 64 levels (does a map or list contain itself?)");
        java.util.Map<String, Object> cycle = new java.util.HashMap<>();
        cycle.put("self", cycle);
        assertThatThrownBy(() -> Json.write(cycle))
                .isInstanceOf(AirtableException.class)
                .hasMessageStartingWith("Cannot write JSON nested deeper than 64 levels");
    }

    @Test
    void nestingUpToTheLimitIsReadAndDeeperFails() {
        assertThat(Json.read("[".repeat(65) + "]".repeat(65))).isInstanceOf(List.class);
        assertThatThrownBy(() -> Json.read("[".repeat(66) + "]".repeat(66)))
                .hasMessageContaining("nesting deeper than 64");
        assertThatThrownBy(() -> Json.read("{\"a\":".repeat(70) + "1" + "}".repeat(70)))
                .hasMessageContaining("nesting deeper than 64");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                " ",
                "{",
                "{\"a\"}",
                "{\"a\":1,}",
                "{a:1}",
                "[1,]",
                "[1 2]",
                "tru",
                "nul",
                "{\"a\":1} x",
                "<html>maintenance</html>"
            })
    void malformedDocumentsFailLoudly(String json) {
        assertThatThrownBy(() -> Json.read(json))
                .isInstanceOf(AirtableException.class)
                .hasMessageStartingWith("Invalid JSON at position");
    }

    @Test
    void readObjectRefusesOtherDocumentsAndNull() {
        assertThatThrownBy(() -> Json.readObject("[1]"))
                .hasMessageContaining("Expected a JSON object but found an array");
        assertThatThrownBy(() -> Json.readObject("null")).hasMessageContaining("found null");
        assertThatThrownBy(() -> Json.read(null)).hasMessageContaining("No JSON document");
    }

    @Test
    void readsObjectsInOrderWithAllValueTypes() {
        Map<String, Object> object =
                Json.readObject(" {\"b\" : true, \"a\" : [null, false, \"x\", 1, 2.5, {}], \"c\":{\"d\":[]}} ");

        assertThat(object.keySet()).containsExactly("b", "a", "c");
        assertThat(object.get("a"))
                .isEqualTo(java.util.Arrays.asList(null, false, "x", 1L, new BigDecimal("2.5"), Map.of()));
    }

    // --- writer ----------------------------------------------------------------------------------

    @Test
    void writesDatesAsAirtableExpectsAndRefusesWhatJsonCannotHold() {
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("CloseDate", LocalDate.of(2026, 1, 15));
        record.put("When", Instant.parse("2026-01-15T10:00:00Z"));
        record.put("Big", new BigDecimal("1E+3"));
        record.put("None", null);

        assertThat(Json.write(record))
                .isEqualTo(
                        "{\"CloseDate\":\"2026-01-15\",\"When\":\"2026-01-15T10:00:00Z\",\"Big\":1000,\"None\":null}");
        assertThatThrownBy(() -> Json.write(Double.NaN)).hasMessageContaining("NaN or infinite");
        assertThatThrownBy(() -> Json.write(Float.POSITIVE_INFINITY)).hasMessageContaining("NaN or infinite");
        assertThatThrownBy(() -> Json.write(new Object())).hasMessageContaining("Cannot write java.lang.Object");
    }
}
