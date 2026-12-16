/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.datatransform.transform;

import static io.github.kthoms.operaton.connector.datatransform.Fixtures.text;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** JSONata on the real library: the mapping of a vendor order, the value model, and every failure and limit. */
class JsonataTest {

    private final DataTransformService service = DataTransformService.withDefaults();

    private Result run(String expression, Object input) {
        return service.jsonata(expression, input, Map.of(), ResultFormat.VALUE);
    }

    @Test
    void mapsAVendorOrderToTheInternalSchemaFromAResource() {
        Result result = run(text("mappings/order.jsonata"), text("fixtures/vendor-order.json"));

        Map<String, Object> item1 = new LinkedHashMap<>();
        item1.put("sku", "A-1");
        item1.put("quantity", 2);
        item1.put("amount", 19);
        Map<String, Object> item2 = new LinkedHashMap<>();
        item2.put("sku", "B-7");
        item2.put("quantity", 1);
        item2.put("amount", 24.5);
        Map<String, Object> expected = new LinkedHashMap<>();
        expected.put("id", "V-1001");
        expected.put("buyer", "Ada Lovelace");
        expected.put("items", List.of(item1, item2));
        expected.put("total", 43.5);
        expected.put("currency", "EUR");
        assertThat(result.found()).isTrue();
        assertThat(result.value()).isEqualTo(expected);
    }

    @Test
    void theJsonFormatReturnsCompactJsonTextAndItsSize() {
        Result result = service.jsonata(
                "{'a': 1, 'b': [1, 2.5, 'x', true, $not(true)], 'c': $count([1,2,3])}",
                "{}",
                Map.of(),
                ResultFormat.JSON);

        assertThat(result.value()).isEqualTo("{\"a\":1,\"b\":[1,2.5,\"x\",true,false],\"c\":3}");
        assertThat(result.size()).isEqualTo(((String) result.value()).length());
    }

    @Test
    void sizeCountsUtf8BytesNotCharacters() {
        Result result = service.jsonata("'äö€'", "{}", Map.of(), ResultFormat.JSON);

        assertThat(result.value()).isEqualTo("\"äö€\"");
        assertThat(result.size()).isEqualTo("\"äö€\"".getBytes(StandardCharsets.UTF_8).length);
    }

    @Test
    void numbersKeepIntegersAndDecimalsApart() {
        assertThat(run("1 + 2", "{}").value()).isEqualTo(3);
        assertThat(run("1 / 4", "{}").value()).isEqualTo(0.25);
        assertThat(run("$number('12.0')", "{}").value()).isEqualTo(12);
        assertThat(run("$sum(a)", "{\"a\": [1, 2, 3.5]}").value()).isEqualTo(6.5);
    }

    @Test
    void arithmeticRunsOnDoublesAsItDoesInJsonataEverywhere() {
        assertThat(run("0.1 + 0.2", "{}").value()).isEqualTo(0.30000000000000004);
        assertThat(run("$round(0.1 + 0.2, 2)", "{}").value()).isEqualTo(0.3);
    }

    @Test
    void javaValuesAreAcceptedAsInputAndAreNotChanged() {
        Map<String, Object> customer = new LinkedHashMap<>();
        customer.put("name", "Ada");
        customer.put("nickname", null);
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("customer", customer);
        input.put("tags", new ArrayList<>(List.of("x", "y")));
        input.put("price", new BigDecimal("9.5"));

        Result result = run("{'n': customer.name, 'count': $count(tags), 'price': price * 2}", input);

        assertThat(result.value()).isEqualTo(Map.of("n", "Ada", "count", 2, "price", 19));
        assertThat(customer).containsEntry("nickname", null).hasSize(2);
    }

    @Test
    void aJsonNullIsAResultAndMissingDataIsNot() {
        Result jsonNull = run("a", "{\"a\": null}");
        Result missing = run("b", "{\"a\": null}");

        assertThat(jsonNull.found()).isTrue();
        assertThat(jsonNull.value()).isNull();
        assertThat(jsonNull.size()).isEqualTo(4);
        assertThat(missing.found()).isFalse();
        assertThat(missing.value()).isNull();
    }

    @Test
    void nullsInsideAResultStayJsonNulls() {
        Result result = run("{'a': a, 'l': [a, 1]}", "{\"a\": null}");

        Map<String, Object> expected = new LinkedHashMap<>();
        expected.put("a", null);
        expected.put("l", new ArrayList<>(java.util.Arrays.asList(null, 1)));
        assertThat(result.value()).isEqualTo(expected);
    }

    @Test
    void bindingsAreValuesNotExpressionText() {
        String hostile = "x' or '1'='1\"); $sum([1]) ({";
        Result result = service.jsonata(
                "{'sku': sku, 'min': $min}",
                "{\"sku\": \"A-1\"}",
                Map.of("min", 3, "hostile", hostile),
                ResultFormat.VALUE);
        Result echoed = service.jsonata("$hostile", "{}", Map.of("hostile", hostile), ResultFormat.VALUE);

        assertThat(result.value()).isEqualTo(Map.of("sku", "A-1", "min", 3));
        assertThat(echoed.value()).isEqualTo(hostile);
    }

    @Test
    void aBindingNameThatIsNotAVariableNameIsRejected() {
        assertThatThrownBy(() -> service.jsonata("1", "{}", Map.of("a b", 1), ResultFormat.VALUE))
                .isInstanceOf(DataTransformException.class)
                .hasMessageContaining("binding name 'a b'");
    }

    @Test
    void aSyntaxErrorNamesCodeAndPosition() {
        assertThatThrownBy(() -> run("a +", "{}"))
                .isInstanceOf(DataTransformException.class)
                .hasMessage("JSONata syntax error S0207 at position 3: Unexpected end of expression");
        assertThatThrownBy(() -> run("{'a': 1,, 'b': 2}", "{}"))
                .isInstanceOf(DataTransformException.class)
                .hasMessageStartingWith("JSONata syntax error S0")
                .hasMessageContaining("at position 9");
    }

    @Test
    void aRuntimeErrorNamesCodeAndPositionButNotTheData() {
        assertThatThrownBy(() -> run("a + 1", "{\"a\": \"secret-value\"}"))
                .isInstanceOf(DataTransformException.class)
                .hasMessageStartingWith("JSONata evaluation failed with error T2001")
                .hasMessageNotContaining("secret-value");
        assertThatThrownBy(() -> run("$number(a)", "{\"a\": \"secret-value\"}"))
                .isInstanceOf(DataTransformException.class)
                .hasMessage("JSONata evaluation failed (NumberFormatException)")
                .hasMessageNotContaining("secret-value")
                .cause()
                .hasMessage("java.lang.NumberFormatException");
    }

    @Test
    void invalidJsonInputNamesPositionButNotTheContent() {
        assertThatThrownBy(() -> run("a", "{\"a\": secret}"))
                .isInstanceOf(DataTransformException.class)
                .hasMessageMatching("The input is not valid JSON \\(line 1, column \\d+\\): syntax error")
                .hasMessageNotContaining("secret")
                .cause()
                .hasMessageNotContaining("secret");
        assertThatThrownBy(() -> run("a", "{\"a\": 1} {\"a\": 2}"))
                .isInstanceOf(DataTransformException.class)
                .hasMessageContaining("content after the document");
        assertThatThrownBy(() -> run("a", "{\"a\": 1, \"a\": 2}"))
                .isInstanceOf(DataTransformException.class)
                .hasMessageContaining("duplicate object key");
        assertThatThrownBy(() -> run("a", "{\"a\": 1"))
                .isInstanceOf(DataTransformException.class)
                .hasMessageContaining("unexpected end of input");
        assertThatThrownBy(() -> run("a", "")).isInstanceOf(DataTransformException.class);
        assertThatThrownBy(() -> run("a", "null"))
                .isInstanceOf(DataTransformException.class)
                .hasMessageContaining("JSON value null");
    }

    @Test
    void aBlankOrMissingExpressionIsRejected() {
        assertThatThrownBy(() -> run(" ", "{}")).isInstanceOf(DataTransformException.class);
        assertThatThrownBy(() -> run(null, "{}")).isInstanceOf(DataTransformException.class);
    }

    @Test
    void aFunctionIsNotAResult() {
        assertThatThrownBy(() -> run("function($x){$x}", "{}"))
                .isInstanceOf(DataTransformException.class)
                .hasMessageContaining("not a JSON value");
    }

    @Test
    void aUnsupportedJavaInputTypeIsRejected() {
        assertThatThrownBy(() -> run("a", Map.of("a", new Object())))
                .isInstanceOf(DataTransformException.class)
                .hasMessageContaining("unsupported type java.lang.Object");
    }

    // limits

    private static DataTransformService limited(long input, long output, int expression, long millis, int depth) {
        return new DataTransformService(
                new Settings(input, output, expression, millis, depth, 2000, Settings.DEFAULT_EXPRESSION_SOURCES));
    }

    @Test
    void anOutputAtTheLimitPassesAndOneByteMoreFails() {
        String expression = "'abcdefgh'"; // the JSON text "abcdefgh" is 10 bytes with the quotes

        assertThat(limited(1000, 10, 1000, 5000, 100)
                        .jsonata(expression, "{}", Map.of(), ResultFormat.JSON)
                        .size())
                .isEqualTo(10);
        assertThatThrownBy(
                        () -> limited(1000, 9, 1000, 5000, 100).jsonata(expression, "{}", Map.of(), ResultFormat.JSON))
                .isInstanceOf(DataTransformException.class)
                .hasMessage("The result is larger than the limit of 9 bytes (maxOutputSize)");
    }

    @Test
    void aGrowingResultStopsAtTheOutputLimit() {
        DataTransformService small = limited(1000, 1000, 1000, 5000, 100);

        assertThatThrownBy(() -> small.jsonata("[1..100000]", "{}", Map.of(), ResultFormat.VALUE))
                .isInstanceOf(DataTransformException.class)
                .hasMessageContaining("(maxOutputSize)");
    }

    @Test
    void anInputAtTheLimitPassesAndOneByteMoreFails() {
        String json = "{\"a\":1}"; // 7 bytes

        assertThat(limited(7, 100, 100, 5000, 100)
                        .jsonata("a", json, Map.of(), ResultFormat.VALUE)
                        .value())
                .isEqualTo(1);
        assertThatThrownBy(() -> limited(6, 100, 100, 5000, 100).jsonata("a", json, Map.of(), ResultFormat.VALUE))
                .isInstanceOf(DataTransformException.class)
                .hasMessage("The input is larger than the limit of 6 bytes (maxInputSize)");
        assertThatThrownBy(() -> limited(6, 100, 100, 5000, 100)
                        .jsonata("a", json.getBytes(StandardCharsets.UTF_8), Map.of(), ResultFormat.VALUE))
                .isInstanceOf(DataTransformException.class)
                .hasMessageContaining("(maxInputSize)");
    }

    @Test
    void anExpressionAtTheLimitPassesAndOneByteMoreFails() {
        assertThat(limited(100, 100, 3, 5000, 100)
                        .jsonata("1+2", "{}", Map.of(), ResultFormat.VALUE)
                        .value())
                .isEqualTo(3);
        assertThatThrownBy(() -> limited(100, 100, 3, 5000, 100).jsonata("1+22", "{}", Map.of(), ResultFormat.VALUE))
                .isInstanceOf(DataTransformException.class)
                .hasMessage("The expression is larger than the limit of 3 bytes (maxExpressionSize)");
    }

    @Test
    void aRunawayLoopStopsAtTheEvaluationTimeLimit() {
        DataTransformService quick = limited(1000, 1000, 1000, 300, 100);

        assertThatThrownBy(() ->
                        quick.jsonata("($f := function($n){ $f($n+1) }; $f(0))", "{}", Map.of(), ResultFormat.VALUE))
                .isInstanceOf(DataTransformException.class)
                .hasMessage("The evaluation took longer than the limit of 300 ms (maxEvaluationTime)");
    }

    @Test
    void theTimeLimitUsesTheClockOfTheService() {
        java.util.concurrent.atomic.AtomicLong clock = new java.util.concurrent.atomic.AtomicLong();
        DataTransformService slow = new DataTransformService(
                new Settings(1000, 1000, 1000, 1000, 100, 2000, Settings.DEFAULT_EXPRESSION_SOURCES),
                () -> clock.addAndGet(400_000_000L));

        assertThatThrownBy(() -> slow.jsonata("$sum([1..50])", "{}", Map.of(), ResultFormat.VALUE))
                .isInstanceOf(DataTransformException.class)
                .hasMessage("The evaluation took longer than the limit of 1000 ms (maxEvaluationTime)");
    }

    @Test
    void aStringThatDoublesIsStoppedAtTheOutputLimitNotAtTheHeap() {
        String doubling = "($f := function($s, $n){ $n = 0 ? $s : $f($s & $s, $n - 1) }; $length($f('x', 40)))";
        DataTransformService small = limited(1000, 5000, 1000, 5000, 250);

        assertThatThrownBy(() -> small.jsonata(doubling, "{}", Map.of(), ResultFormat.VALUE))
                .isInstanceOf(DataTransformException.class)
                .hasMessage("An intermediate value is larger than the limit of 5000 bytes (maxOutputSize)");
        assertThatThrownBy(() -> service.jsonata("$pad('', 1000000000)", "{}", Map.of(), ResultFormat.VALUE))
                .isInstanceOf(DataTransformException.class)
                .hasMessageStartingWith("JSONata evaluation failed with error D2016");
    }

    @Test
    void aRecursionDeeperThanTheLimitFails() {
        String recursion = "($f := function($n){ $n = 0 ? 0 : 1 + $f($n-1) }; $f(%d))";
        DataTransformService shallow = limited(1000, 1000, 1000, 5000, 60);

        assertThat(shallow.jsonata(recursion.formatted(5), "{}", Map.of(), ResultFormat.VALUE)
                        .value())
                .isEqualTo(5);
        assertThatThrownBy(() -> shallow.jsonata(recursion.formatted(10_000), "{}", Map.of(), ResultFormat.VALUE))
                .isInstanceOf(DataTransformException.class)
                .hasMessage("The expression nests deeper than the limit of 60 (maxRecursionDepth):"
                        + " check for a recursion that does not end");
    }

    @Test
    void theLargestDepthLimitDoesNotOverflowTheJavaStack() {
        DataTransformService deepest = limited(1000, 1000, 1000, 5000, Settings.MAX_RECURSION_DEPTH_LIMIT);

        assertThatThrownBy(() -> deepest.jsonata(
                        "($f := function($n){ $n = 0 ? 0 : 1 + $f($n-1) }; $f(100000))",
                        "{}",
                        Map.of(),
                        ResultFormat.VALUE))
                .isInstanceOf(DataTransformException.class)
                .hasMessageContaining("maxRecursionDepth");
    }
}
