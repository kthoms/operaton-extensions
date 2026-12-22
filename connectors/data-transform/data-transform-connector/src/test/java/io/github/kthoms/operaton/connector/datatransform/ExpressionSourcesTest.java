/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.datatransform;

import static io.github.kthoms.operaton.connector.datatransform.Fixtures.text;
import static io.github.kthoms.operaton.connector.datatransform.Models.connector;
import static io.github.kthoms.operaton.connector.datatransform.Models.inputs;
import static io.github.kthoms.operaton.connector.datatransform.Models.literal;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.connect.ConnectorRequestException;

/** An engine that takes expressions from process variables only: the opt-in source, and the two that are then off. */
class ExpressionSourcesTest {

    static final DataTransformConnectorPlugin PLUGIN = new DataTransformConnectorPlugin();

    static {
        PLUGIN.setExpressionSources("variable");
    }

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private void deploy(String key, String model, String... resources) {
        var builder = engine.getRepositoryService().createDeployment().addString(key + ".bpmn", model);
        for (String resource : resources) {
            builder.addString(resource, text(resource));
        }
        Deployment deployment = builder.deploy();
        engine.manageDeployment(deployment);
    }

    @Test
    void aMappingFromAProcessVariableIsEvaluated() {
        deploy(
                "from-variable",
                connector(
                        "from-variable",
                        inputs("operation", "JSONATA", "inputVariable", "order", "expressionVariable", "mapping"),
                        inputs("total", "${result}")));

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "from-variable",
                        Variables.putValue("order", "{\"qty\": 3, \"price\": 2.5}")
                                .putValue("mapping", "qty * price"));

        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "total"))
                .isEqualTo(7.5);
    }

    @Test
    void aMappingFromAFileVariableMustBeUtf8Text() {
        deploy(
                "from-file",
                connector(
                        "from-file",
                        inputs("operation", "JSONATA", "input", literal("{}"), "expressionVariable", "mapping"),
                        inputs("out", "${result}")));

        assertThat(engine.getRuntimeService()
                        .getVariable(
                                engine.getRuntimeService()
                                        .startProcessInstanceByKey(
                                                "from-file",
                                                Variables.putValueTyped(
                                                        "mapping",
                                                        Variables.fileValue("m.jsonata")
                                                                .file("'ä€'"
                                                                        .getBytes(
                                                                                java.nio.charset.StandardCharsets
                                                                                        .UTF_8))
                                                                .create()))
                                        .getId(),
                                "out"))
                .isEqualTo("ä€");
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "from-file",
                                Variables.putValueTyped(
                                        "mapping",
                                        Variables.fileValue("m.jsonata")
                                                .file(new byte[] {(byte) 0xff, (byte) 0xfe, 'a'})
                                                .create())))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessageContaining("is not valid UTF-8 text");
    }

    @Test
    void aMissingVariableNamesTheVariable() {
        deploy(
                "missing-variable",
                connector(
                        "missing-variable",
                        inputs("operation", "JSONATA", "input", literal("{}"), "expressionVariable", "mapping"),
                        inputs()));

        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("missing-variable"))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessageContaining("The process variable 'mapping' does not exist");
    }

    @Test
    void aVariableExpressionOverTheExpressionLimitFails() {
        DataTransformConnectorPlugin small = new DataTransformConnectorPlugin();
        small.setExpressionSources("variable");
        small.setMaxExpressionBytes(5);

        assertThat(small.getService().settings().maxExpressionBytes()).isEqualTo(5);
        assertThatThrownBy(() -> small.getService()
                        .jsonata(
                                "1 + 1 + 1",
                                "{}",
                                java.util.Map.of(),
                                io.github.kthoms.operaton.connector.datatransform.transform.ResultFormat.VALUE))
                .hasMessage("The expression is larger than the limit of 5 bytes (maxExpressionSize)");
    }

    @Test
    void inlineAndDeploymentExpressionsAreRefusedWhenTheirSourceIsNotEnabled() {
        deploy(
                "inline",
                connector(
                        "inline", inputs("operation", "JSONATA", "input", literal("{}"), "expression", "1"), inputs()));
        deploy(
                "resource",
                connector(
                        "resource",
                        inputs(
                                "operation",
                                "JSONATA",
                                "input",
                                literal("{}"),
                                "expressionResource",
                                "mappings/order.jsonata"),
                        inputs()),
                "mappings/order.jsonata");

        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("inline"))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessageContaining(
                        "The expression source INLINE is not enabled: expressionSources allows [VARIABLE]");
        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("resource"))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessageContaining(
                        "The expression source DEPLOYMENT is not enabled: expressionSources allows [VARIABLE]");
    }
}
