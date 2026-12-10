/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awslambda.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.awslambda.LambdaConnectorException;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.variable.Variables;

class LambdaInvokeActionTest {

    @Test
    void textAndBytesAreSentAsTheyAre() {
        assertThat(LambdaInvokeAction.payloadBytes("{\"a\": 1}"))
                .isEqualTo("{\"a\": 1}".getBytes(StandardCharsets.UTF_8));
        assertThat(LambdaInvokeAction.payloadBytes(new byte[] {1, 2})).containsExactly(1, 2);
        assertThat(LambdaInvokeAction.payloadBytes("äö€")).isEqualTo("äö€".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void noPayloadMeansNoBody() {
        assertThat(LambdaInvokeAction.payloadBytes(null)).isNull();
    }

    @Test
    void aFileVariableIsSentAsItsContent() {
        var file = Variables.fileValue("in.json")
                .file(new ByteArrayInputStream("{\"f\":true}".getBytes(StandardCharsets.UTF_8)))
                .create();

        assertThat(new String(LambdaInvokeAction.payloadBytes(file), StandardCharsets.UTF_8))
                .isEqualTo("{\"f\":true}");
    }

    @Test
    void mapsListsNumbersAndBooleansAreSerialisedAsJson() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("text", "a \"quoted\"\nline\\");
        map.put("n", 1.5);
        map.put("list", List.of(1, "two", Map.of("k", true)));
        map.put("none", null);

        assertThat(new String(LambdaInvokeAction.payloadBytes(map), StandardCharsets.UTF_8))
                .isEqualTo(
                        "{\"text\":\"a \\\"quoted\\\"\\nline\\\\\",\"n\":1.5,\"list\":[1,\"two\",{\"k\":true}],\"none\":null}");
        assertThat(new String(LambdaInvokeAction.payloadBytes(42), StandardCharsets.UTF_8))
                .isEqualTo("42");
        assertThat(new String(LambdaInvokeAction.payloadBytes(false), StandardCharsets.UTF_8))
                .isEqualTo("false");
    }

    @Test
    void arraysAreSerialisedAsJsonArraysButBytesAreSentRaw() {
        assertThat(new String(LambdaInvokeAction.payloadBytes(new int[] {1, 2}), StandardCharsets.UTF_8))
                .isEqualTo("[1,2]");
        assertThat(new String(LambdaInvokeAction.payloadBytes(new String[] {"a", null}), StandardCharsets.UTF_8))
                .isEqualTo("[\"a\",null]");
        assertThat(LambdaInvokeAction.payloadBytes(new byte[] {1, 2})).containsExactly(1, 2);
    }

    @Test
    void unsupportedNestedValuesAreRefusedAtAnyDepth() {
        assertThatThrownBy(() ->
                        LambdaInvokeAction.payloadBytes(Map.of("a", List.of(Map.of("b", new java.util.Date())))))
                .isInstanceOf(LambdaConnectorException.class)
                .hasMessageContaining("java.util.Date at $.a[0].b");
        assertThatThrownBy(() -> LambdaInvokeAction.payloadBytes(Map.of("n", Double.NaN)))
                .hasMessageContaining("number NaN at $.n");
        assertThatThrownBy(() -> LambdaInvokeAction.payloadBytes(Double.POSITIVE_INFINITY))
                .hasMessageContaining("number Infinity at $");
    }

    @Test
    void aReferenceCycleIsRefusedWithTheTypeAndThePath() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("self", map);
        List<Object> list = new java.util.ArrayList<>();
        list.add(Map.of("k", 1));
        list.add(list);
        Object[] array = new Object[1];
        array[0] = java.util.Arrays.asList((Object) array);

        assertThatThrownBy(() -> Json.write(map))
                .isInstanceOf(LambdaConnectorException.class)
                .hasMessageContaining("reference cycle")
                .hasMessageContaining("java.util.LinkedHashMap at $.self");
        assertThatThrownBy(() -> Json.write(list))
                .hasMessageContaining("reference cycle")
                .hasMessageContaining("java.util.ArrayList at $[1]");
        assertThatThrownBy(() -> Json.write(array)).hasMessageContaining("reference cycle");
    }

    @Test
    void sharedObjectsThatAreNoCycleAreWrittenEveryTime() {
        List<Object> shared = List.of(1, 2);

        assertThat(Json.write(List.of(shared, shared, Map.of("again", shared))))
                .isEqualTo("[[1,2],[1,2],{\"again\":[1,2]}]");
    }

    @Test
    void aBranchingStructureThatRepeatsObjectsFailsLoudlyInsteadOfDoingExponentialWork() {
        Object node = "x";
        for (int level = 0; level < 40; level++) {
            node = List.of(node, node); // 2^40 values when written, 40 objects in memory
        }
        Object diamond = node;

        long start = System.nanoTime();
        assertThatThrownBy(() -> Json.write(diamond))
                .isInstanceOf(LambdaConnectorException.class)
                .hasMessageContaining("larger than Lambda accepts")
                .hasMessageContaining("at $[")
                .hasMessageContaining("java.util.ImmutableCollections")
                .hasMessageContaining("repeats the same objects");
        assertThat(java.time.Duration.ofNanos(System.nanoTime() - start)).isLessThan(java.time.Duration.ofSeconds(20));
    }

    @Test
    void aStructureOfManyTinyValuesIsStoppedByTheValueCount() {
        List<Object> zeros = new java.util.ArrayList<>();
        for (int i = 0; i < Json.MAX_NODES; i++) {
            zeros.add(0); // two characters each with the comma: below the character cap when the count trips
        }

        assertThatThrownBy(() -> Json.write(zeros)).hasMessageContaining("more than " + Json.MAX_NODES + " values");
        assertThat(Json.MAX_NODES * 2L).isLessThan(Json.MAX_CHARS);

        List<Object> text = List.of("x".repeat(Json.MAX_CHARS));
        assertThatThrownBy(() -> Json.write(List.of(text, text)))
                .hasMessageContaining("more than " + Json.MAX_CHARS + " characters");
    }

    @Test
    void controlCharactersAreEscaped() {
        assertThat(new String(LambdaInvokeAction.payloadBytes(Map.of("c", "\u0001")), StandardCharsets.UTF_8))
                .isEqualTo("{\"c\":\"\\u0001\"}");
    }

    @Test
    void otherTypesAreRefused() {
        assertThatThrownBy(() -> LambdaInvokeAction.payloadBytes(new java.util.Date()))
                .isInstanceOf(LambdaConnectorException.class)
                .hasMessageContaining("parameter 'payload' must be text, bytes, a file, a map, a list");
    }

    @Test
    void aMapWithANullKeyIsRefused() {
        Map<String, Object> map = new java.util.HashMap<>();
        map.put(null, 1);

        assertThatThrownBy(() -> LambdaInvokeAction.payloadBytes(map)).hasMessageContaining("null key");
    }

    @Test
    void errorDocumentFieldsAreRead() {
        String document =
                "{\"errorMessage\":\"boom\",\"errorType\":\"java.lang.IllegalStateException\",\"stackTrace\":[\"a\"]}";

        assertThat(Json.stringField(document, "errorType")).isEqualTo("java.lang.IllegalStateException");
        assertThat(Json.stringField(document, "errorMessage")).isEqualTo("boom");
        assertThat(Json.stringField(document, "missing")).isNull();
        assertThat(Json.stringField("{\"errorType\":5}", "errorType")).isNull();
    }

    @Test
    void textThatIsNoJsonObjectHasNoFields() {
        assertThat(Json.stringField("Task timed out after 3.00 seconds", "errorType"))
                .isNull();
        assertThat(Json.stringField("\"just a string\"", "errorType")).isNull();
        assertThat(Json.stringField("[1,2]", "errorType")).isNull();
    }

    @Test
    void textIsCutWithAnEllipsisAtTheLimit() {
        assertThat(Text.cut("abcdef", 6)).isEqualTo("abcdef");
        assertThat(Text.cut("abcdefg", 6)).isEqualTo("abc...");
        assertThat(Text.cut("abcdefg", 2)).isEqualTo("ab");
        assertThat(Text.cut(null, 6)).isNull();
    }
}
