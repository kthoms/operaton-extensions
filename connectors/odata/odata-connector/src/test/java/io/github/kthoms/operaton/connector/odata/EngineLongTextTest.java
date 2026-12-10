/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.odata;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.github.kthoms.operaton.connector.odata.Fixture.ROOT_PATH;
import static io.github.kthoms.operaton.connector.odata.Fixture.json;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.TypedValue;
import org.operaton.spin.json.SpinJsonNode;

/**
 * A query result whose JSON is longer than the string-variable-limit (default 2000: the
 * NVARCHAR2(2000) of Oracle; the VARCHAR(4000) of the other databases) of a string variable, stored
 * and read back from the database of an embedded engine with Spin JSON: through the delegate, and
 * through the connector with the documented {@code ${S(entitiesJson)}} mapping. A user task after
 * the query makes the engine flush the variables before the test reads them.
 */
class EngineLongTextTest extends AbstractEngineTest {

    private static final int ENTITIES = 60;

    @BeforeEach
    void deployAndStub() {
        deploy("odata-long");
        stubEntities(ENTITIES);
    }

    private static void stubEntities(int count) {
        StringBuilder entities = new StringBuilder();
        for (int i = 0; i < count; i++) {
            entities.append(i > 0 ? "," : "")
                    .append("{\"Id\":\"C")
                    .append(String.format("%03d", i))
                    .append("\",\"Notes\":\"")
                    .append("Long note \\u00e9 ".repeat(4))
                    .append("\"}");
        }
        WIREMOCK.stubFor(
                get(urlPathEqualTo(ROOT_PATH + "/Customers")).willReturn(json(200, "{\"value\":[" + entities + "]}")));
    }

    private static String expectedJson(int count) {
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < count; i++) {
            json.append(i > 0 ? "," : "")
                    .append("{\"Id\":\"C")
                    .append(String.format("%03d", i))
                    .append("\",\"Notes\":\"")
                    .append("Long note é ".repeat(4))
                    .append("\"}");
        }
        return json.append(']').toString();
    }

    @Test
    void theDelegateStoresAResultOverTheStringVariableLimitAsAJsonObjectValue() {
        String expected = expectedJson(ENTITIES);
        assertThat(expected.length()).isGreaterThan(4000); // above every allowed limit

        ProcessInstance instance = start("odata-long-delegate", Map.of());

        TypedValue stored = engine.getRuntimeService().getVariableTyped(instance.getId(), "customersEntitiesJson");
        assertThat(stored).isInstanceOf(ObjectValue.class);
        assertThat(((ObjectValue) stored).getSerializationDataFormat()).isEqualTo("application/json");
        assertThat(stored.getValue()).isEqualTo(expected);
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "customersCount"))
                .isEqualTo(ENTITIES);
        assertThat(historic(instance, "customersEntitiesJson")).isEqualTo(expected);
    }

    @Test
    void aResultBetween2001And4000CharactersIsAJsonObjectValueByDefaultAndAStringWithARaisedLimit() {
        stubEntities(35);
        String expected = expectedJson(35);
        assertThat(expected.length()).isBetween(2001, 4000);

        ProcessInstance byDefault = start("odata-long-delegate", Map.of());
        TypedValue stored = engine.getRuntimeService().getVariableTyped(byDefault.getId(), "customersEntitiesJson");
        assertThat(stored).isInstanceOf(ObjectValue.class);
        assertThat(stored.getValue()).isEqualTo(expected);

        ProcessInstance raised = start("odata-long-delegate-wide", Map.of());
        TypedValue plain = engine.getRuntimeService().getVariableTyped(raised.getId(), "customersEntitiesJson");
        assertThat(plain).isNotInstanceOf(ObjectValue.class);
        assertThat(plain.getType().getName()).isEqualTo("string");
        assertThat(plain.getValue()).isEqualTo(expected);
    }

    @Test
    void theConnectorResultMappedWithSpinIsStoredAsAJsonVariable() {
        ProcessInstance instance = start("odata-long-spin", Map.of());

        Object stored = engine.getRuntimeService().getVariable(instance.getId(), "customersJson");
        assertThat(stored).isInstanceOf(SpinJsonNode.class);
        assertThat(((SpinJsonNode) stored).elements()).hasSize(ENTITIES);
        assertThat(stored.toString()).isEqualTo(expectedJson(ENTITIES));
    }

    @Test
    void theConnectorResultMappedAsPlainTextFailsAtTheStringColumn() {
        // why the README says ${S(entitiesJson)}: ${entitiesJson} becomes a string variable, and the
        // engine refuses a string over 4000 characters (the task fails, nothing is stored)
        assertThatThrownBy(() -> start("odata-long-plain", Map.of())).hasStackTraceContaining("4000");
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }
}
