/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.influxdb;

import static io.github.kthoms.operaton.connector.influxdb.InfluxdbSupport.BUCKET;
import static io.github.kthoms.operaton.connector.influxdb.InfluxdbSupport.in;
import static io.github.kthoms.operaton.connector.influxdb.InfluxdbSupport.point;
import static io.github.kthoms.operaton.connector.influxdb.InfluxdbSupport.rows;
import static io.github.kthoms.operaton.connector.influxdb.InfluxdbSupport.uniqueMeasurement;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Every operation against a real InfluxDB 2.7: what is written is what a query reads back. */
class InfluxdbOperationsIT {

    private static final Instant T0 = Instant.parse("2026-01-31T12:00:00.123Z");

    private final InfluxdbRegistry registry = InfluxdbSupport.registry();

    private Map<String, Object> write(Object points, Object... more) {
        Map<String, Object> input = in("points", points);
        for (int i = 0; i < more.length; i += 2) {
            input.put((String) more[i], more[i + 1]);
        }
        return registry.execute(InfluxdbOperation.WRITE, input);
    }

    @Test
    void writtenTypedFieldsAreReadBackWithTheirTypes() {
        String m = uniqueMeasurement();
        Map<String, Object> result = write(
                List.of(point(m, in("host", "a"), in("count", 42L, "ratio", 3.5, "on", true, "label", "ok"), T0)));

        assertThat(result).containsEntry("pointCount", 1);
        List<Map<String, Object>> rows = rows(registry, m);
        assertThat(rows).hasSize(4);
        Map<String, Map<String, Object>> byField = new java.util.HashMap<>();
        rows.forEach(row -> byField.put((String) row.get("_field"), row));
        assertThat(byField.get("count").get("_value")).isEqualTo(42L);
        assertThat(byField.get("ratio").get("_value")).isEqualTo(3.5);
        assertThat(byField.get("on").get("_value")).isEqualTo(true);
        assertThat(byField.get("label").get("_value")).isEqualTo("ok");
        assertThat(byField.get("count")).containsEntry("host", "a").containsEntry("_measurement", m);
        assertThat(byField.get("count").get("_time")).isEqualTo(T0);
    }

    @Test
    void namesTagsAndStringsWithDelimitersAndQuotesRoundTrip() {
        String m = uniqueMeasurement() + ",with space";
        String tag = "a b,c=d \"q\" é€😀";
        String text = "he said \"hi\" \\ and\nnew line, with = and ,";
        write(List.of(point(m, in("my key", tag), in("my field", text), T0)));

        List<Map<String, Object>> rows = rows(registry, m);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0)).containsEntry("my key", tag).containsEntry("_field", "my field");
        assertThat(rows.get(0).get("_value")).isEqualTo(text);
    }

    @Test
    void aStringFieldWithRawLineFeedsIsStoredUnescapedAndReadBackUnchanged() {
        String m = uniqueMeasurement();
        String text = "first\nsecond\n\nthird\n";
        write(List.of(point(m, in(), in("s", text), T0)));

        List<Map<String, Object>> rows = rows(registry, m);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).get("_value")).isEqualTo(text);
    }

    @Test
    void floatsInExponentFormAndExtremesRoundTrip() {
        String m = uniqueMeasurement();
        write(List.of(point(
                m,
                in(),
                in("big", 1.0E10, "tiny", 1.0E-7, "max", Double.MAX_VALUE, "dec", new java.math.BigDecimal("12.50")),
                T0)));

        Map<String, Object> values = new java.util.HashMap<>();
        rows(registry, m).forEach(row -> values.put((String) row.get("_field"), row.get("_value")));
        assertThat(values)
                .containsEntry("big", 1.0E10)
                .containsEntry("tiny", 1.0E-7)
                .containsEntry("max", Double.MAX_VALUE)
                .containsEntry("dec", 12.5);
    }

    @Test
    void aPointWithoutTimestampGetsTheServerTime() {
        String m = uniqueMeasurement();
        Instant before = Instant.now().minusSeconds(60);
        write(List.of(point(m, in(), in("v", 1L), null)));

        List<Map<String, Object>> rows = rows(registry, m);
        assertThat(rows).hasSize(1);
        assertThat((Instant) rows.get(0).get("_time")).isAfter(before);
    }

    @Test
    void precisionDecidesTheUnitOfNumericTimestamps() {
        String m = uniqueMeasurement();
        write(List.of(point(m, in(), in("v", 1L), 1_700_000_000L)), "precision", "s");
        assertThat(rows(registry, m).get(0).get("_time")).isEqualTo(Instant.ofEpochSecond(1_700_000_000L));

        String ns = uniqueMeasurement();
        write(
                List.of(point(ns, in(), in("v", 1L), Instant.parse("2026-01-31T12:00:00.123456789Z"))),
                "precision",
                "ns");
        assertThat(rows(registry, ns).get(0).get("_time")).isEqualTo(Instant.parse("2026-01-31T12:00:00.123456789Z"));
    }

    @Test
    void aWriteOfTheSameSeriesAndTimestampTwiceStoresOnePoint() {
        String m = uniqueMeasurement();
        List<Map<String, Object>> points = List.of(point(m, in("h", "a"), in("v", 1L), T0));
        write(points);
        write(points);

        assertThat(rows(registry, m)).hasSize(1);
    }

    @Test
    void aHostileQueryValueIsDataNotFlux() {
        String m = uniqueMeasurement();
        String hostile = "x\") |> yield(name: \"hacked\") //";
        write(List.of(point(m, in("host", hostile), in("v", 1L), T0), point(m, in("host", "plain"), in("v", 2L), T0)));

        String flux = "from(bucket: params.bucket) |> range(start: 1970-01-01T00:00:00Z)"
                + " |> filter(fn: (r) => r._measurement == params.m and r.host == params.host)";
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> found = (List<Map<String, Object>>) registry.execute(
                        InfluxdbOperation.QUERY,
                        in("query", flux, "params", in("bucket", BUCKET, "m", m, "host", hostile)))
                .get("rows");

        assertThat(found).hasSize(1);
        assertThat(found.get(0)).containsEntry("host", hostile);
    }

    @Test
    void aQueryReturnsEveryTableOfTheAnswer() {
        String m = uniqueMeasurement();
        write(List.of(
                point(m, in("host", "a"), in("v", 1L), T0),
                point(m, in("host", "b"), in("v", 2L), T0),
                point(m, in("host", "c"), in("w", 2.5), T0)));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> found = (List<Map<String, Object>>) registry.execute(
                        InfluxdbOperation.QUERY,
                        in(
                                "query",
                                "from(bucket: params.bucket) |> range(start: 1970-01-01T00:00:00Z)"
                                        + " |> filter(fn: (r) => r._measurement == params.m)",
                                "params",
                                in("bucket", BUCKET, "m", m)))
                .get("rows");

        assertThat(found).hasSize(3);
        assertThat(found).extracting(row -> row.get("host")).containsExactlyInAnyOrder("a", "b", "c");
        assertThat(found).extracting(row -> row.get("table")).doesNotHaveDuplicates();
    }

    @Test
    void theRowLimitFailsOrTruncatesAtTheBoundary() {
        String m = uniqueMeasurement();
        List<Map<String, Object>> points = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            points.add(point(m, in(), in("v", (long) i), T0.plusSeconds(i)));
        }
        write(points);
        String flux = "from(bucket: params.bucket) |> range(start: 1970-01-01T00:00:00Z)"
                + " |> filter(fn: (r) => r._measurement == params.m)";
        Map<String, Object> params = in("bucket", BUCKET, "m", m);

        Map<String, Object> exact =
                registry.execute(InfluxdbOperation.QUERY, in("query", flux, "params", params, "maxRows", 5));
        assertThat(exact).containsEntry("rowCount", 5).containsEntry("truncated", false);

        assertThatThrownBy(() ->
                        registry.execute(InfluxdbOperation.QUERY, in("query", flux, "params", params, "maxRows", 4)))
                .isInstanceOf(InfluxdbException.class)
                .hasMessageContaining("more than 4 rows");

        Map<String, Object> cut = registry.execute(
                InfluxdbOperation.QUERY, in("query", flux, "params", params, "maxRows", 4, "truncate", true));
        assertThat(cut).containsEntry("rowCount", 4).containsEntry("truncated", true);
    }

    @Test
    void anEmptyResultIsAnEmptyList() {
        assertThat(rows(registry, uniqueMeasurement())).isEmpty();
    }

    @Test
    void deleteByMeasurementAndTagsRemovesOnlyTheMatchingSeriesInTheRange() {
        String m = uniqueMeasurement();
        Instant day = Instant.parse("2001-03-04T10:00:00Z");
        write(List.of(
                point(m, in("host", "a b,c"), in("v", 1L), day),
                point(m, in("host", "b"), in("v", 2L), day),
                point(m, in("host", "a b,c"), in("v", 3L), day.plusSeconds(86_400 * 3))));

        Map<String, Object> result = registry.execute(
                InfluxdbOperation.DELETE,
                in(
                        "start",
                        "2001-03-04T00:00:00Z",
                        "stop",
                        "2001-03-05T00:00:00Z",
                        "measurement",
                        m,
                        "tags",
                        in("host", "a b,c")));

        assertThat(result).doesNotContainKey("rows");
        assertThat(rows(registry, m))
                .extracting(row -> row.get("host") + ":" + row.get("_value"))
                .containsExactlyInAnyOrder("b:2", "a b,c:3");
    }

    @Test
    void deleteByRawPredicate() {
        String m = uniqueMeasurement();
        Instant day = Instant.parse("2002-03-04T10:00:00Z");
        write(List.of(point(m, in("host", "a"), in("v", 1L), day), point(m, in("host", "b"), in("v", 2L), day)));

        registry.execute(
                InfluxdbOperation.DELETE,
                in(
                        "start", day.minusSeconds(1),
                        "stop", day.plusSeconds(1),
                        "predicate", "_measurement=\"" + m + "\" AND host=\"b\""));

        assertThat(rows(registry, m)).extracting(row -> row.get("host")).containsExactly("a");
    }

    @Test
    void deleteAllInARangeNeedsTheExplicitFlag() {
        Instant day = Instant.parse("2003-03-04T10:00:00Z");
        String m = uniqueMeasurement();
        write(List.of(point(m, in("host", "a"), in("v", 1L), day)));
        Map<String, Object> range = in("start", "2003-03-04T00:00:00Z", "stop", "2003-03-05T00:00:00Z");

        assertThatThrownBy(() -> registry.execute(InfluxdbOperation.DELETE, new java.util.LinkedHashMap<>(range)))
                .isInstanceOf(InfluxdbException.class)
                .hasMessageContaining("deleteAll=true");
        assertThat(rows(registry, m)).hasSize(1);

        Map<String, Object> all = new java.util.LinkedHashMap<>(range);
        all.put("deleteAll", true);
        registry.execute(InfluxdbOperation.DELETE, all);
        assertThat(rows(registry, m)).isEmpty();
    }

    @Test
    void emptyTagsNeverWidenADeleteAndTheDataStays() {
        Instant day = Instant.parse("2003-03-04T10:00:00Z");
        String m = uniqueMeasurement();
        write(List.of(point(m, in("host", "a"), in("v", 1L), day)));

        for (Object tags : List.of(Map.of(), "{}", " ")) {
            for (boolean withMeasurement : List.of(false, true)) {
                Map<String, Object> call = in("start", "2003-03-04T00:00:00Z", "stop", "2003-03-05T00:00:00Z");
                call.put("tags", tags);
                if (withMeasurement) {
                    call.put("measurement", m);
                }
                assertThatThrownBy(() -> registry.execute(InfluxdbOperation.DELETE, call))
                        .isInstanceOf(InfluxdbException.class)
                        .hasMessageContaining("parameter 'tags'");
            }
        }
        assertThat(rows(registry, m)).hasSize(1);
    }

    @Test
    void aWrongTokenIsAnUnauthorizedErrorWithoutTheBody() {
        InfluxdbInstance wrong = InfluxdbSupport.instance();
        wrong.setToken("a-wrong-throwaway-token-0000");
        InfluxdbRegistry other = new InfluxdbRegistry(Map.of("default", wrong), 2000);

        assertThatThrownBy(() -> other.execute(
                        InfluxdbOperation.WRITE, in("points", List.of(point("m", in(), in("v", 1L), T0)))))
                .isInstanceOfSatisfying(InfluxdbApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(401);
                    assertThat(e.getCode()).isEqualTo("unauthorized");
                    assertThat(e.isRetryable()).isFalse();
                    assertThat(e.getMessage()).contains("401", "unauthorized").doesNotContain("a-wrong-throwaway");
                });
    }

    @Test
    void anUnknownBucketIsANotFoundError() {
        assertThatThrownBy(() -> write(List.of(point("m", in(), in("v", 1L), T0)), "bucket", "no-such-bucket"))
                .isInstanceOfSatisfying(InfluxdbApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(404);
                    assertThat(e.getMessage()).doesNotContain("no-such-bucket");
                });
    }

    @Test
    void aFieldTypeConflictIsRejectedByInfluxdb() {
        String m = uniqueMeasurement();
        write(List.of(point(m, in(), in("v", 1L), T0)));

        assertThatThrownBy(() -> write(List.of(point(m, in(), in("v", "text"), T0.plusSeconds(1)))))
                .isInstanceOfSatisfying(
                        InfluxdbApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(422));
    }

    @Test
    void aFluxSyntaxErrorFailsWithoutQuotingTheQuery() {
        assertThatThrownBy(() ->
                        registry.execute(InfluxdbOperation.QUERY, in("query", "from(bucket: ) |> secretMarker(((")))
                .isInstanceOfSatisfying(InfluxdbApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(400);
                    assertThat(e.getCode()).isEqualTo("invalid");
                    assertThat(e.getMessage()).doesNotContain("secretMarker");
                });
    }

    @Test
    void anAnswerOverMaxResponseBytesFailsTheQuery() {
        String m = uniqueMeasurement();
        List<Map<String, Object>> points = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            points.add(point(m, in(), in("v", (long) i), T0.plusSeconds(i)));
        }
        write(points);
        InfluxdbInstance small = InfluxdbSupport.instance();
        small.setMaxResponseBytes(1024);
        InfluxdbRegistry limited = new InfluxdbRegistry(Map.of("default", small), 2000);

        assertThatThrownBy(() -> limited.execute(
                        InfluxdbOperation.QUERY,
                        in(
                                "query",
                                "from(bucket: params.bucket) |> range(start: 1970-01-01T00:00:00Z)"
                                        + " |> filter(fn: (r) => r._measurement == params.m)",
                                "params",
                                in("bucket", BUCKET, "m", m))))
                .isInstanceOf(InfluxdbException.class)
                .hasMessageContaining("max-response-bytes (1024");
    }
}
