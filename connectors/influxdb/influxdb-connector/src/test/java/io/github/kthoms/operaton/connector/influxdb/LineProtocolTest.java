/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.influxdb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The line protocol the connector writes, exactly, and every value it refuses. */
class LineProtocolTest {

    private static final Instant T = Instant.parse("2026-01-31T12:00:00.123Z");

    private static Map<String, Object> map(Object... keysAndValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }

    private static String line(Map<String, Object> point) {
        return new String(
                LineProtocol.build(List.of(point), LineProtocol.Precision.MS, 10, 10_000), StandardCharsets.UTF_8);
    }

    @Test
    void writesMeasurementSortedTagsTypedFieldsAndTimestamp() {
        String line = line(map(
                "measurement",
                "cpu",
                "tags",
                map("host", "a", "dc", "eu"),
                "fields",
                map("n", 5, "f", 1.5, "b", false, "s", "x"),
                "timestamp",
                T));

        assertThat(line).isEqualTo("cpu,dc=eu,host=a n=5i,f=1.5,b=false,s=\"x\" 1769860800123\n");
    }

    @Test
    void escapesEachPositionForItsDelimiters() {
        String line = line(map(
                "measurement", "my m,x=y",
                "tags", map("k e,y=", "v a,l=u\"e"),
                "fields", map("f k,=", "q\"uo\\te")));

        assertThat(line).isEqualTo("my\\ m\\,x=y,k\\ e\\,y\\==v\\ a\\,l\\=u\"e f\\ k\\,\\==" + "\"q\\\"uo\\\\te\"\n");
    }

    @Test
    void aStringFieldMayHoldANewline() {
        assertThat(line(map("measurement", "m", "fields", map("s", "a\nb")))).isEqualTo("m s=\"a\nb\"\n");
    }

    @Test
    void numberTypesMapToIntegerOrFloat() {
        String line = line(map(
                "measurement",
                "m",
                "fields",
                map(
                        "byte",
                        (byte) 1,
                        "short",
                        (short) 2,
                        "long",
                        3L,
                        "big",
                        BigInteger.TEN,
                        "double",
                        2.0,
                        "float",
                        1.5f,
                        "dec",
                        new BigDecimal("1.25"))));

        assertThat(line).isEqualTo("m byte=1i,short=2i,long=3i,big=10i,double=2.0,float=1.5,dec=1.25\n");
    }

    @Test
    void timestampsConvertToThePrecision() {
        assertThat(LineProtocol.timestamp(T, LineProtocol.Precision.MS)).isEqualTo("1769860800123");
        assertThat(LineProtocol.timestamp(T, LineProtocol.Precision.US)).isEqualTo("1769860800123000");
        assertThat(LineProtocol.timestamp(T, LineProtocol.Precision.NS)).isEqualTo("1769860800123000000");
        assertThat(LineProtocol.timestamp(Date.from(T), LineProtocol.Precision.MS))
                .isEqualTo("1769860800123");
        assertThat(LineProtocol.timestamp("2026-01-31T13:00:00+01:00", LineProtocol.Precision.S))
                .isEqualTo("1769860800");
        assertThat(LineProtocol.timestamp(42L, LineProtocol.Precision.S)).isEqualTo("42");
    }

    @Test
    void aTimestampFinerThanThePrecisionIsRefusedNotTruncated() {
        assertThatThrownBy(() -> LineProtocol.timestamp(T, LineProtocol.Precision.S))
                .isInstanceOf(InfluxdbException.class)
                .hasMessageContaining("truncated");
    }

    @Test
    void aZonelessOrNumericTextTimestampIsRefused() {
        assertThatThrownBy(() -> LineProtocol.timestamp("2026-01-31T12:00:00", LineProtocol.Precision.MS))
                .isInstanceOf(InfluxdbException.class);
        assertThatThrownBy(() -> LineProtocol.timestamp("1769860800", LineProtocol.Precision.MS))
                .isInstanceOf(InfluxdbException.class);
        assertThatThrownBy(() -> LineProtocol.timestamp(1.5, LineProtocol.Precision.MS))
                .isInstanceOf(InfluxdbException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"a\\b", "line\nbreak", "cr\rx", "tab\tx", "#comment", "\uD800lone"})
    void measurementsThatLineProtocolCannotCarryAreRefused(String name) {
        assertThatThrownBy(() -> line(map("measurement", name, "fields", map("v", 1))))
                .isInstanceOf(InfluxdbException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"a\\", "a\\,b", "new\nline", "x\ry", "\uDC00lone"})
    void tagsAndKeysThatLineProtocolCannotCarryAreRefused(String text) {
        assertThatThrownBy(() -> line(map("measurement", "m", "tags", map("k", text), "fields", map("v", 1))))
                .isInstanceOf(InfluxdbException.class);
        assertThatThrownBy(() -> line(map("measurement", "m", "tags", map(text, "v"), "fields", map("v", 1))))
                .isInstanceOf(InfluxdbException.class);
        assertThatThrownBy(() -> line(map("measurement", "m", "fields", map(text, 1))))
                .isInstanceOf(InfluxdbException.class);
    }

    @Test
    void aTrailingBackslashCannotEscapeTheNextDelimiter() {
        // "a\\" + ",x=1" would read as an escaped comma and smuggle a tag if it were written as given
        assertThatThrownBy(() -> line(map("measurement", "m", "tags", map("k", "a\\"), "fields", map("v", 1))))
                .isInstanceOf(InfluxdbException.class)
                .hasMessageContaining("backslash");
    }

    @Test
    void aStringFieldWithQuoteAndBackslashStaysInsideItsQuotes() {
        String line = line(map("measurement", "m", "fields", map("s", "\\\" x=1 \\")));
        assertThat(line).isEqualTo("m s=\"\\\\\\\" x=1 \\\\\"\n");
    }

    @Test
    void invalidPointsAreRefusedWithoutTheirValues() {
        Map<String, Object> noFields = map("measurement", "secretMeasurement");
        assertThatThrownBy(() -> line(noFields))
                .hasMessageContaining("point 0")
                .hasMessageContaining("fields")
                .hasMessageNotContaining("secretMeasurement");
        assertThatThrownBy(() -> line(map("measurement", "m", "fields", map("v", 1), "extra", 1)))
                .hasMessageContaining("unknown key");
        assertThatThrownBy(() -> line(map("measurement", "m", "tags", map("k", ""), "fields", map("v", 1))))
                .hasMessageContaining("empty");
        assertThatThrownBy(() -> line(map("measurement", "m", "fields", map("v", Double.NaN))))
                .hasMessageContaining("NaN");
        assertThatThrownBy(
                        () -> line(map("measurement", "m", "fields", map("v", new BigInteger("9223372036854775808")))))
                .hasMessageContaining("64-bit");
        assertThatThrownBy(() -> line(map("measurement", "m", "fields", map("v", List.of(1)))))
                .hasMessageContaining("boolean, a number or text");
        assertThatThrownBy(() -> line(map("measurement", "m", "fields", map("v", null))))
                .hasMessageContaining("boolean, a number or text");
        assertThatThrownBy(() -> line(map("measurement", "", "fields", map("v", 1))))
                .hasMessageContaining("measurement");
    }

    @Test
    void theLimitsOnPointsAndBytesHoldAtTheBoundary() {
        Map<String, Object> point = map("measurement", "m", "fields", map("v", 1));
        assertThat(LineProtocol.build(List.of(point, point), LineProtocol.Precision.MS, 2, 1000))
                .hasSize("m v=1i\n".length() * 2);
        assertThatThrownBy(() -> LineProtocol.build(List.of(point, point, point), LineProtocol.Precision.MS, 2, 1000))
                .hasMessageContaining("max-points");
        assertThatThrownBy(() -> LineProtocol.build(List.of(), LineProtocol.Precision.MS, 2, 1000))
                .hasMessageContaining("at least one");
        int exact = "m v=1i\n".length();
        assertThat(LineProtocol.build(List.of(point), LineProtocol.Precision.MS, 2, exact))
                .hasSize(exact);
        assertThatThrownBy(() -> LineProtocol.build(List.of(point), LineProtocol.Precision.MS, 2, exact - 1))
                .hasMessageContaining("max-write-bytes");
    }

    @Test
    void anOversizedPointIsRefusedAtItsIndexBeforeItIsAppended() {
        Map<String, Object> small = map("measurement", "m", "fields", map("v", 1));
        Map<String, Object> huge = map("measurement", "m", "fields", map("s", "x".repeat(5000)));
        assertThatThrownBy(() -> LineProtocol.build(List.of(small, huge, small), LineProtocol.Precision.MS, 10, 1000))
                .isInstanceOf(InfluxdbException.class)
                .hasMessageContaining("max-write-bytes (1000 bytes) at point 1");
    }

    @Test
    void precisionParsesTheFourUnits() {
        assertThat(LineProtocol.Precision.parse("NS").wire()).isEqualTo("ns");
        assertThat(LineProtocol.Precision.parse("us").wire()).isEqualTo("us");
        assertThatThrownBy(() -> LineProtocol.Precision.parse("h")).isInstanceOf(InfluxdbException.class);
    }
}
