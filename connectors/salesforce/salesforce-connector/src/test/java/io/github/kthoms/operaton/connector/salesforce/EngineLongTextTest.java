/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.salesforce;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.github.kthoms.operaton.connector.salesforce.Fixture.DATA;
import static io.github.kthoms.operaton.connector.salesforce.Fixture.json;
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
 * NVARCHAR2(2000) of Oracle; the VARCHAR(4000) of the other databases) of a string variable, stored and read back from the database of an embedded engine with Spin JSON: through
 * the delegate, and through the connector with the documented {@code ${S(recordsJson)}} mapping.
 * A user task after the query makes the engine flush the variables before the test reads them.
 */
class EngineLongTextTest extends AbstractEngineTest {

    private static final int RECORDS = 60;

    @BeforeEach
    void deployAndStub() {
        deploy("sf-long");
        stubRecords(RECORDS);
    }

    private static void stubRecords(int count) {
        StringBuilder records = new StringBuilder();
        for (int i = 0; i < count; i++) {
            records.append(i > 0 ? "," : "")
                    .append("{\"attributes\":{\"type\":\"Lead\"},\"Id\":\"00Q5g00000AAAA")
                    .append(String.format("%03d", i))
                    .append("\",\"Description\":\"")
                    .append("Long description \\u00e9 ".repeat(4))
                    .append("\"}");
        }
        WIREMOCK.stubFor(get(urlPathEqualTo(DATA + "/query"))
                .willReturn(json(200, "{\"totalSize\":" + count + ",\"done\":true,\"records\":[" + records + "]}")));
    }

    private static String expectedJson() {
        return expectedJson(RECORDS);
    }

    private static String expectedJson(int count) {
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < count; i++) {
            json.append(i > 0 ? "," : "")
                    .append("{\"Id\":\"00Q5g00000AAAA")
                    .append(String.format("%03d", i))
                    .append("\",\"Description\":\"")
                    .append("Long description é ".repeat(4))
                    .append("\"}");
        }
        return json.append(']').toString();
    }

    @Test
    void theDelegateStoresAQueryResultOverTheStringVariableLimitAsAJsonObjectValue() {
        String expected = expectedJson();
        assertThat(expected.length()).isGreaterThan(4000); // above every allowed limit

        ProcessInstance instance = start("sf-long-delegate", Map.of());

        TypedValue stored = engine.getRuntimeService().getVariableTyped(instance.getId(), "leadsRecordsJson");
        assertThat(stored).isInstanceOf(ObjectValue.class);
        assertThat(((ObjectValue) stored).getSerializationDataFormat()).isEqualTo("application/json");
        assertThat(stored.getValue()).isEqualTo(expected);
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "leadsRecordCount"))
                .isEqualTo(RECORDS);
        assertThat(historic(instance, "leadsRecordsJson")).isEqualTo(expected);
    }

    @Test
    void aResultBetween2001And4000CharactersIsAJsonObjectValueByDefaultAndAStringWithARaisedLimit() {
        // 20 records: about 2800 characters, above the default limit of 2000, below the raised 4000
        stubRecords(20);
        String expected = expectedJson(20);
        assertThat(expected.length()).isBetween(2001, 4000);

        ProcessInstance byDefault = start("sf-long-delegate", Map.of());
        TypedValue stored = engine.getRuntimeService().getVariableTyped(byDefault.getId(), "leadsRecordsJson");
        assertThat(stored).isInstanceOf(ObjectValue.class);
        assertThat(((ObjectValue) stored).getSerializationDataFormat()).isEqualTo("application/json");
        assertThat(stored.getValue()).isEqualTo(expected);

        ProcessInstance raised = start("sf-long-delegate-wide", Map.of());
        TypedValue plain = engine.getRuntimeService().getVariableTyped(raised.getId(), "leadsRecordsJson");
        assertThat(plain).isNotInstanceOf(ObjectValue.class);
        assertThat(plain.getType().getName()).isEqualTo("string");
        assertThat(plain.getValue()).isEqualTo(expected);
    }

    @Test
    void theConnectorResultMappedWithSpinIsStoredAsAJsonVariable() {
        ProcessInstance instance = start("sf-long-spin", Map.of());

        Object stored = engine.getRuntimeService().getVariable(instance.getId(), "leadsJson");
        assertThat(stored).isInstanceOf(SpinJsonNode.class);
        assertThat(((SpinJsonNode) stored).elements()).hasSize(RECORDS);
        assertThat(stored.toString()).isEqualTo(expectedJson());
        assertThat(historic(instance, "leadCount")).isEqualTo(RECORDS);
    }

    @Test
    void theConnectorResultMappedAsPlainTextFailsAtTheStringColumn() {
        // why the README says ${S(recordsJson)}: ${recordsJson} becomes a string variable, and the
        // engine refuses a string over 4000 characters (the task fails, nothing is stored)
        assertThatThrownBy(() -> start("sf-long-plain", Map.of())).hasStackTraceContaining("4000");
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }
}
