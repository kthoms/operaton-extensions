/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.tika;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.StringValue;
import org.operaton.bpm.engine.variable.value.TypedValue;

/** State after a failing step: the engine rolls the start back; a connector text over the limit fails at the step. */
class ProcessRollbackTest {

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(new TikaConnectorPlugin());

    private static long runningInstances() {
        return engine.getRuntimeService().createProcessInstanceQuery().count();
    }

    @Test
    @Deployment(resources = "bpmn/text-connector.bpmn")
    void aFailingSynchronousStepRollsBackTheStartAndLeavesNoInstanceOrVariable() {
        long before = runningInstances();

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "text-connector", Variables.putValue("document", Fixtures.pngHeader())))
                .hasMessageContaining("No Tika parser for the media type image/png");

        assertThat(runningInstances()).isEqualTo(before);
        assertThat(engine.getRuntimeService()
                        .createVariableInstanceQuery()
                        .variableName("mediaType")
                        .count())
                .isZero();
    }

    @Test
    @Deployment(resources = "bpmn/text-connector.bpmn")
    void aSuccessfulStepLeavesTheInstanceWaitingAtTheNextActivity() {
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "text-connector", Variables.putValue("document", Fixtures.eml("s", "short body")));

        assertThat(engine.getRuntimeService().getActiveActivityIds(instance.getId()))
                .containsExactly("wait");
    }

    @Test
    @Deployment(resources = "bpmn/text-connector.bpmn")
    void aConnectorTextOverTheStringVariableLimitFailsAtTheStepNamingTheWayOutAndRollsBackTheStart() {
        long before = runningInstances();
        // "x x x ...": 4999 characters, more than a string variable holds on any database
        byte[] longText = ("x ".repeat(2500)).getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey("text-connector", Variables.putValue("document", longText)))
                // the connector's own error at the step, not a database error at the flush
                .hasMessageContaining("Connector 'tika' failed: The text of 'document' has 4999 characters, more than"
                        + " the string-variable-limit of 2000")
                .hasMessageContaining("textVariable")
                .hasMessageContaining("maxChars")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("persistence layer"));

        assertThat(runningInstances()).isEqualTo(before);
    }

    @Test
    @Deployment(resources = "bpmn/text-connector.bpmn")
    void aConnectorTextOfExactlyTheLimitMapsPlainAndOneCharacterMoreIsRefused() {
        ProcessInstance atLimit = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "text-connector",
                        Variables.putValue("document", "x".repeat(2000).getBytes(StandardCharsets.UTF_8)));
        TypedValue plain = engine.getRuntimeService().getVariableTyped(atLimit.getId(), "text");
        assertThat(plain).isInstanceOf(StringValue.class);

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "text-connector",
                                Variables.putValue("document", "x".repeat(2001).getBytes(StandardCharsets.UTF_8))))
                .hasMessageContaining("has 2001 characters, more than the string-variable-limit of 2000");
    }

    @ParameterizedTest(name = "{0} characters: stored as a string: {1}")
    @CsvSource({"1, true", "2000, true", "2001, false", "4999, false"})
    @Deployment(resources = "bpmn/text-connector-variable.bpmn")
    void theTextVariableOfTheConnectorStoresALongTextAsAJsonObjectValueLikeTheDelegate(int length, boolean string) {
        String expected = "x".repeat(length);

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "text-connector-variable",
                        Variables.putValue("document", expected.getBytes(StandardCharsets.UTF_8)));

        assertThat(engine.getRuntimeService().getActiveActivityIds(instance.getId()))
                .containsExactly("wait");
        TypedValue stored = engine.getRuntimeService().getVariableTyped(instance.getId(), "documentText");
        if (string) {
            assertThat(stored).isInstanceOf(StringValue.class);
        } else {
            assertThat(stored).isInstanceOf(ObjectValue.class);
            assertThat(((ObjectValue) stored).getSerializationDataFormat()).isEqualTo("application/json");
        }
        assertThat(stored.getValue()).isEqualTo(expected);
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "mediaType"))
                .isEqualTo("text/plain");
    }
}
