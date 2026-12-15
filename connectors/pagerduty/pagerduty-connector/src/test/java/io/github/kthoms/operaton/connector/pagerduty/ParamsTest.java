/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pagerduty;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Field;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** The parameter checks: a table over every forbidden name, the type checks and the precedence. */
class ParamsTest {

    private static final String SECRET_VALUE = "THE-SECRET-VALUE-0123456789";
    private static final Set<String> KNOWN = Set.of("operation", "summary");

    @SuppressWarnings("unchecked")
    private static Set<String> forbiddenNames() throws ReflectiveOperationException {
        Field field = Params.class.getDeclaredField("FORBIDDEN");
        field.setAccessible(true);
        return (Set<String>) field.get(null);
    }

    static Stream<String> everyForbiddenNameInEveryCase() throws ReflectiveOperationException {
        Set<String> names = new TreeSet<>(forbiddenNames());
        assertThat(names).isNotEmpty();
        return names.stream().flatMap(name -> Stream.of(name, name.toUpperCase(Locale.ROOT), capitalised(name)));
    }

    private static void assertNoSecret(Throwable failure) {
        assertThat(failure.getMessage()).doesNotContain(SECRET_VALUE);
    }

    private static String capitalised(String name) {
        return Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    private static Map<String, Object> single(String name, Object value) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put(name, value);
        return map;
    }

    @ParameterizedTest
    @MethodSource("everyForbiddenNameInEveryCase")
    void everyForbiddenNameIsRejectedNamingTheParameterButNeverTheValue(String name) {
        assertThatThrownBy(() -> new Params(single(name, SECRET_VALUE), "trigger").requireKnown(KNOWN))
                .isInstanceOf(PagerDutyException.class)
                .hasMessageContaining("'" + name + "'")
                .hasMessageContaining("configuration")
                .satisfies(ParamsTest::assertNoSecret);
    }

    @ParameterizedTest
    @MethodSource("everyForbiddenNameInEveryCase")
    void theSharedCheckOfTheDelegateRejectsTheSameNames(String name) {
        assertThatThrownBy(() -> Params.rejectForbidden(Set.of(name), "resolve"))
                .isInstanceOf(PagerDutyException.class)
                .hasMessageContaining("resolve: parameter '" + name + "' is not accepted");
    }

    @Test
    void theSharedCheckIgnoresEveryOtherName() {
        assertThatCode(() -> Params.rejectForbidden(Set.of("operation", "myVariable", "customerName"), "trigger"))
                .doesNotThrowAnyException();
    }

    @Test
    void aForbiddenNameWinsOverTheUnknownParameterError() {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("zzz", "x");
        values.put("routingKey", SECRET_VALUE);
        assertThatThrownBy(() -> new Params(values, "trigger").requireKnown(KNOWN))
                .hasMessageContaining("'routingKey'")
                .hasMessageContaining("not accepted");
    }

    @Test
    void anUnknownNameIsRejectedWithTheKnownOnes() {
        assertThatThrownBy(() -> new Params(single("zzz", "x"), "trigger").requireKnown(KNOWN))
                .isInstanceOf(PagerDutyException.class)
                .hasMessageContaining("unknown parameter 'zzz'")
                .hasMessageContaining("[operation, summary]");
    }

    @Test
    void knownNamesPass() {
        assertThatCode(() -> new Params(Map.of("operation", "trigger", "summary", "s"), "trigger").requireKnown(KNOWN))
                .doesNotThrowAnyException();
    }

    static Stream<Object> nonTextValues() {
        return Stream.of(Map.of("a", 1), List.of("a"), new byte[] {1, 2});
    }

    @ParameterizedTest
    @MethodSource("nonTextValues")
    void stringRejectsAMapAListAndBytes(Object value) {
        assertThatThrownBy(() -> new Params(single("summary", value), "trigger").string("summary"))
                .isInstanceOf(PagerDutyException.class)
                .hasMessageContaining("parameter 'summary' must be text");
    }

    @Test
    void stringTrimsAndOtherScalarsAreTheirText() {
        assertThat(new Params(single("summary", "  hi  "), "trigger").string("summary"))
                .isEqualTo("hi");
        assertThat(new Params(single("summary", 42), "trigger").string("summary"))
                .isEqualTo("42");
        assertThat(new Params(Map.of(), "trigger").string("summary")).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "\t\n"})
    void aBlankTextIsNullSoRequiredFails(String blank) {
        Params params = new Params(single("summary", blank), "trigger");
        assertThat(params.string("summary")).isNull();
        assertThatThrownBy(() -> params.required("summary"))
                .isInstanceOf(PagerDutyException.class)
                .hasMessageContaining("parameter 'summary' is required");
    }

    @Test
    void requiredFailsForAnAbsentParameter() {
        assertThatThrownBy(() -> new Params(Map.of(), "resolve").required("dedupKey"))
                .hasMessageContaining("resolve: parameter 'dedupKey' is required");
    }

    @Test
    void mapReadsAMapAndAJsonObjectText() {
        assertThat(new Params(single("customDetails", Map.of("a", 1)), "trigger").map("customDetails"))
                .containsEntry("a", 1);
        assertThat(new Params(single("customDetails", "{\"a\":\"b\"}"), "trigger").map("customDetails"))
                .containsEntry("a", "b");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  "})
    void mapIsNullForAbsentOrBlank(String blank) {
        assertThat(new Params(single("customDetails", blank), "trigger").map("customDetails"))
                .isNull();
        assertThat(new Params(Map.of(), "trigger").map("customDetails")).isNull();
    }

    @ParameterizedTest
    @MethodSource("badMaps")
    void mapRejectsWhatIsNotAMapOrAJsonObject(Object value) {
        assertThatThrownBy(() -> new Params(single("customDetails", value), "change").map("customDetails"))
                .isInstanceOf(PagerDutyException.class)
                .hasMessageContaining("change: parameter 'customDetails' must be a map");
    }

    static Stream<Object> badMaps() {
        Map<Object, Object> nonTextKey = new LinkedHashMap<>();
        nonTextKey.put(1, "x");
        return Stream.of(List.of(1), new byte[] {1}, nonTextKey, "[1]", "{not json", "plain text");
    }
}
