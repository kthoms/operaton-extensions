/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.influxdb;

import static io.github.kthoms.operaton.connector.influxdb.InfluxdbSupport.in;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Class-level check of the rule that no exception message contains an input value: every invalid
 * call below carries the marker in the value (or the data key) that makes it invalid, and the message must not.
 */
class InfluxdbMessageHygieneTest {

    private static final String MARKER = "MARKER-7731";

    private final InfluxdbRegistry registry = unreachable();

    private static InfluxdbRegistry unreachable() {
        InfluxdbInstance instance = new InfluxdbInstance();
        instance.setUrl("http://127.0.0.1:1");
        instance.setToken("hygiene-throwaway-token-0123456789");
        instance.setOrg("plant");
        instance.setBucket("b");
        return new InfluxdbRegistry(Map.of("default", instance), 2000);
    }

    private static Arguments write(Map<String, Object> point) {
        return Arguments.of(InfluxdbOperation.WRITE, in("points", List.of(point)));
    }

    static Stream<Arguments> invalidCalls() {
        return Stream.of(
                write(in("measurement", MARKER + "\\", "fields", in("v", 1))),
                write(in("measurement", "m", "tags", in("k", MARKER + "\\"), "fields", in("v", 1))),
                write(in("measurement", "m", "tags", in(MARKER + "\\", "v"), "fields", in("v", 1))),
                write(in("measurement", "m", "tags", in(MARKER, ""), "fields", in("v", 1))),
                write(in("measurement", "m", "tags", in(MARKER, List.of(1)), "fields", in("v", 1))),
                write(in("measurement", "m", "fields", in(MARKER, new Object()))),
                write(in("measurement", "m", "fields", in(MARKER, Double.NaN))),
                write(in("measurement", "m", "fields", in(MARKER, new java.math.BigInteger("99999999999999999999")))),
                write(in("measurement", "m", "fields", in(MARKER + "\\", 1))),
                write(in("measurement", "m", "fields", in("v", 1), MARKER, 1)),
                write(in("measurement", "m", "fields", in("v", 1), "timestamp", MARKER)),
                write(in("measurement", "m", "fields", in("v", 1), "timestamp", "2026-01-01T00:00:00" + MARKER)),
                Arguments.of(
                        InfluxdbOperation.WRITE,
                        in("points", List.of(in("measurement", "m", "fields", in("v", 1))), "precision", MARKER)),
                Arguments.of(InfluxdbOperation.WRITE, in("points", MARKER)),
                Arguments.of(InfluxdbOperation.WRITE, in("points", "[" + MARKER + "]")),
                Arguments.of(InfluxdbOperation.WRITE, in("points", List.of(MARKER))),
                Arguments.of(InfluxdbOperation.WRITE, in("connection", MARKER, "points", List.of())),
                Arguments.of(InfluxdbOperation.QUERY, in("query", "x", "params", in(MARKER + " x", "v"))),
                Arguments.of(InfluxdbOperation.QUERY, in("query", "x", "params", in("k", new Object() {
                    @Override
                    public String toString() {
                        return MARKER;
                    }
                }))),
                Arguments.of(InfluxdbOperation.QUERY, in("query", "x", "params", in("k", Double.NaN))),
                Arguments.of(InfluxdbOperation.QUERY, in("query", "x", "params", MARKER)),
                Arguments.of(InfluxdbOperation.QUERY, in("query", "x", "maxRows", MARKER)),
                Arguments.of(InfluxdbOperation.QUERY, in("query", "x", "maxRows", 0, "note", MARKER)),
                Arguments.of(InfluxdbOperation.QUERY, in("query", "x", "truncate", MARKER)),
                Arguments.of(
                        InfluxdbOperation.DELETE,
                        in("start", MARKER, "stop", "2026-01-01T00:00:00Z", "deleteAll", true)),
                Arguments.of(
                        InfluxdbOperation.DELETE,
                        in("start", "2026-01-02T00:00:00Z", "stop", "2026-01-01T00:00:00Z", "predicate", MARKER)),
                Arguments.of(
                        InfluxdbOperation.DELETE,
                        in(
                                "start",
                                "2026-01-01T00:00:00Z",
                                "stop",
                                "2026-01-02T00:00:00Z",
                                "measurement",
                                MARKER + "\"")),
                Arguments.of(
                        InfluxdbOperation.DELETE,
                        in(
                                "start",
                                "2026-01-01T00:00:00Z",
                                "stop",
                                "2026-01-02T00:00:00Z",
                                "tags",
                                in(MARKER + " x", "v"))),
                Arguments.of(
                        InfluxdbOperation.DELETE,
                        in(
                                "start",
                                "2026-01-01T00:00:00Z",
                                "stop",
                                "2026-01-02T00:00:00Z",
                                "tags",
                                in("k", MARKER + "\""))),
                Arguments.of(
                        InfluxdbOperation.DELETE,
                        in(
                                "start",
                                "2026-01-01T00:00:00Z",
                                "stop",
                                "2026-01-02T00:00:00Z",
                                "tags",
                                in("k", List.of(MARKER)))),
                Arguments.of(
                        InfluxdbOperation.DELETE,
                        in(
                                "start",
                                "2026-01-01T00:00:00Z",
                                "stop",
                                "2026-01-02T00:00:00Z",
                                "predicate",
                                "x",
                                "measurement",
                                MARKER)),
                Arguments.of(
                        InfluxdbOperation.DELETE,
                        in("start", "2026-01-01T00:00:00Z", "stop", "2026-01-02T00:00:00Z", "deleteAll", MARKER)));
    }

    /** A parser message names the offset, never a character of the input: one character is a marker too. */
    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(
            strings = {"{\"a\"\u00a7 1}", "{\"a\\\u00a7\"}", "[\u00a7]", "\u00a7"})
    void aJsonParserMessageNeverEchoesACharacterOfTheInput(String json) {
        assertThatThrownBy(() -> Json.read(json))
                .isInstanceOf(InfluxdbException.class)
                .satisfies(e -> {
                    for (Throwable t = e; t != null; t = t.getCause()) {
                        assertThat(String.valueOf(t.getMessage())).doesNotContain("\u00a7");
                    }
                });
    }

    @ParameterizedTest
    @MethodSource("invalidCalls")
    void noMessageOfAnInvalidCallContainsTheInputValue(InfluxdbOperation operation, Map<String, Object> input) {
        assertThatThrownBy(() -> registry.execute(operation, input))
                .isInstanceOf(InfluxdbException.class)
                .satisfies(e -> {
                    for (Throwable t = e; t != null; t = t.getCause()) {
                        assertThat(String.valueOf(t.getMessage())).doesNotContain(MARKER);
                    }
                });
    }
}
