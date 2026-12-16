/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.datatransform.operation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.datatransform.transform.DataTransformException;
import io.github.kthoms.operaton.connector.datatransform.transform.DataTransformService;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.operaton.bpm.engine.variable.Variables;

/** The checks of the parameters, without an engine: what is rejected, and with which message. */
class DataTransformActionTest {

    private final DataTransformService service = DataTransformService.withDefaults();

    private Map<String, Object> run(Object... namesAndValues) {
        Map<String, Object> parameters = new HashMap<>();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            parameters.put((String) namesAndValues[i], namesAndValues[i + 1]);
        }
        return DataTransformAction.execute(service, parameters, null);
    }

    @Test
    void theOperationNameIsCaseInsensitiveAndAcceptsADashForJsonPointer() {
        assertThat(run("operation", "jsonata", "input", "{\"a\": 1}", "expression", "a + 1")
                        .get("result"))
                .isEqualTo(2);
        assertThat(run("operation", "json-pointer", "input", "{\"a\": 1}", "expression", "/a")
                        .get("result"))
                .isEqualTo(1);
    }

    @Test
    void theOutputsAreOperationResultFoundAndSize() {
        Map<String, Object> outputs = run("operation", "JSONATA", "input", "{}", "expression", "'x'");

        assertThat(outputs)
                .containsExactly(
                        Map.entry("operation", "JSONATA"),
                        Map.entry("result", "x"),
                        Map.entry("found", true),
                        Map.entry("size", 3L));
    }

    @Test
    void aMissingOrUnknownOperationFails() {
        assertThatThrownBy(() -> run("input", "{}", "expression", "1"))
                .isInstanceOf(DataTransformException.class)
                .hasMessage("Parameter 'operation' is required");
        assertThatThrownBy(() -> run("operation", "XQUERY", "input", "{}", "expression", "1"))
                .isInstanceOf(DataTransformException.class)
                .hasMessage("Unknown operation 'XQUERY'; known: JSONATA, XSLT, XPATH, JSON_POINTER");
    }

    @Test
    void anUnknownParameterIsRejectedNotIgnored() {
        assertThatThrownBy(() -> run("operation", "JSONATA", "input", "{}", "expression", "1", "timeout", "5"))
                .isInstanceOf(DataTransformException.class)
                .hasMessageStartingWith("Unknown parameter 'timeout' for the data-transform connector; known: ");
    }

    @ParameterizedTest(name = "{0} does not apply to {1}")
    @CsvSource({
        "resultType,JSONATA",
        "namespaces,JSONATA",
        "resultType,JSON_POINTER",
        "bindings,JSON_POINTER",
        "resultFormat,XSLT",
        "onNoResult,XSLT",
        "resultFormat,XPATH",
        "namespaces,XSLT",
    })
    void aParameterOfAnotherOperationIsRejected(String parameter, String operation) {
        assertThatThrownBy(() -> run("operation", operation, "input", "<a/>", "expression", "x", parameter, "x"))
                .isInstanceOf(DataTransformException.class)
                .hasMessage("Parameter '%s' does not apply to the operation %s".formatted(parameter, operation));
    }

    @Test
    void exactlyOneInputIsRequired() {
        assertThatThrownBy(() -> run("operation", "JSONATA", "expression", "1"))
                .isInstanceOf(DataTransformException.class)
                .hasMessage("Exactly one of 'input' and 'inputVariable' is required");
        assertThatThrownBy(() -> run("operation", "JSONATA", "expression", "1", "input", "{}", "inputVariable", "v"))
                .isInstanceOf(DataTransformException.class)
                .hasMessage("Exactly one of 'input' and 'inputVariable' is required");
    }

    @Test
    void exactlyOneExpressionIsRequired() {
        assertThatThrownBy(() -> run("operation", "JSONATA", "input", "{}"))
                .isInstanceOf(DataTransformException.class)
                .hasMessage(
                        "Exactly one of 'expression', 'expressionVariable' and 'expressionResource' is required, got 0");
        assertThatThrownBy(
                        () -> run("operation", "JSONATA", "input", "{}", "expression", "1", "expressionResource", "r"))
                .isInstanceOf(DataTransformException.class)
                .hasMessage(
                        "Exactly one of 'expression', 'expressionVariable' and 'expressionResource' is required, got 2");
    }

    @Test
    void variableAndResourceLookupsNeedAnActivity() {
        assertThatThrownBy(() -> run("operation", "JSONATA", "input", "{}", "expressionResource", "r"))
                .isInstanceOf(DataTransformException.class)
                .hasMessageContaining("need a process activity");
        assertThatThrownBy(() -> run("operation", "JSONATA", "inputVariable", "v", "expression", "1"))
                .isInstanceOf(DataTransformException.class)
                .hasMessage("'inputVariable' needs a process activity to read the variable from");
        assertThatThrownBy(() -> run("operation", "JSONATA", "input", "{}", "expression", "1", "resultVariable", "r"))
                .isInstanceOf(DataTransformException.class)
                .hasMessage("'resultVariable' needs a process activity to store the variable in");
    }

    @Test
    void blankAndWronglyTypedParametersAreRejected() {
        assertThatThrownBy(() -> run("operation", "JSONATA", "input", "{}", "expression", " "))
                .isInstanceOf(DataTransformException.class)
                .hasMessage("Parameter 'expression' must not be blank");
        assertThatThrownBy(() -> run("operation", "JSONATA", "input", "{}", "expression", 5))
                .isInstanceOf(DataTransformException.class)
                .hasMessage("Parameter 'expression' must be a string, got java.lang.Integer");
        assertThatThrownBy(() -> run("operation", "JSONATA", "input", "{}", "expression", "1", "bindings", "x"))
                .isInstanceOf(DataTransformException.class)
                .hasMessage("Parameter 'bindings' must be a map, got java.lang.String");
        assertThatThrownBy(
                        () -> run("operation", "JSONATA", "input", "{}", "expression", "1", "bindings", Map.of(1, 2)))
                .isInstanceOf(DataTransformException.class)
                .hasMessage("Parameter 'bindings' must have string keys");
    }

    @Test
    void enumeratedParametersAreChecked() {
        assertThatThrownBy(() -> run("operation", "JSONATA", "input", "{}", "expression", "1", "resultFormat", "XML"))
                .isInstanceOf(DataTransformException.class)
                .hasMessage("Parameter 'resultFormat' must be VALUE or JSON, got 'XML'");
        assertThatThrownBy(() -> run("operation", "JSONATA", "input", "{}", "expression", "1", "onNoResult", "EMPTY"))
                .isInstanceOf(DataTransformException.class)
                .hasMessage("Parameter 'onNoResult' must be FAIL or NULL, got 'EMPTY'");
        assertThatThrownBy(() -> run("operation", "XPATH", "input", "<a/>", "expression", "/a", "resultType", "TREE"))
                .isInstanceOf(DataTransformException.class)
                .hasMessage("Parameter 'resultType' must be STRING, NUMBER, BOOLEAN or NODESET, got 'TREE'");
    }

    @Test
    void xmlOperationsNeedXmlTextBytesOrAFile() {
        assertThatThrownBy(() -> run("operation", "XPATH", "input", Map.of("a", 1), "expression", "/a"))
                .isInstanceOf(DataTransformException.class)
                .hasMessageContaining("The input of XPATH must be XML text, a file variable or a byte array");
    }

    @Test
    void inputsMayBeTextBytesStreamsOrTypedValues() {
        byte[] json = "{\"a\": 5}".getBytes(StandardCharsets.UTF_8);

        assertThat(run("operation", "JSONATA", "input", json, "expression", "a").get("result"))
                .isEqualTo(5);
        assertThat(run("operation", "JSONATA", "input", new ByteArrayInputStream(json), "expression", "a")
                        .get("result"))
                .isEqualTo(5);
        assertThat(run(
                                "operation",
                                "JSONATA",
                                "input",
                                Variables.fileValue("x.json").file(json).create(),
                                "expression",
                                "a")
                        .get("result"))
                .isEqualTo(5);
        assertThat(run("operation", "JSONATA", "input", Variables.stringValue("{\"a\": 6}"), "expression", "a")
                        .get("result"))
                .isEqualTo(6);
        assertThat(run("operation", "JSONATA", "input", Map.of("a", 7), "expression", "a")
                        .get("result"))
                .isEqualTo(7);
        assertThat(run("operation", "JSONATA", "input", List.of(1, 2, 3), "expression", "$sum($)")
                        .get("result"))
                .isEqualTo(6);
    }

    @Test
    void aStreamOverTheInputLimitFailsWithoutReadingItAll() {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("operation", "JSONATA");
        parameters.put("expression", "1");
        parameters.put("input", new ByteArrayInputStream(new byte[6 * 1024 * 1024]));

        assertThatThrownBy(() -> DataTransformAction.execute(service, parameters, null))
                .isInstanceOf(DataTransformException.class)
                .hasMessage("'input' is larger than the limit of 5242880 bytes (maxInputSize)");
    }
}
