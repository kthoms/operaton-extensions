/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.salesforce;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static io.github.kthoms.operaton.connector.salesforce.Fixture.DATA;
import static io.github.kthoms.operaton.connector.salesforce.Fixture.json;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/**
 * Pins the stored type of mapped numbers: Operaton has no variable type for {@code BigDecimal}, so
 * {@code ${record.Amount}} is an object variable; {@code .doubleValue()} gives a {@code double} variable
 * and {@code .toPlainString()} an exact string. Documented in the README ("Numbers in record and records").
 */
class EngineDecimalTest extends AbstractEngineTest {

    private static final String OPPORTUNITY = "0065g00000XyZaBAAV";

    @BeforeEach
    void deployProcess() {
        deploy("sf-decimal");
    }

    private static HistoricVariableInstance variable(ProcessInstance instance, String name) {
        return engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(name)
                .singleResult();
    }

    @Test
    void aMappedDecimalIsAnObjectVariableAndDoubleValueAndToPlainStringGiveTypedVariables() {
        WIREMOCK.stubFor(get(urlEqualTo(DATA + "/sobjects/Opportunity/" + OPPORTUNITY))
                .willReturn(json(
                        200,
                        "{\"attributes\":{\"type\":\"Opportunity\"},\"Id\":\"" + OPPORTUNITY
                                + "\",\"Amount\":1234.50,\"Seats\":42}")));

        ProcessInstance instance = start("sf-decimal", Map.of("opportunityId", OPPORTUNITY));

        HistoricVariableInstance object = variable(instance, "amountObject");
        assertThat(object.getTypeName()).isEqualTo("object");
        assertThat(object.getValue()).isEqualTo(new BigDecimal("1234.50"));
        assertThat(object.getValue()).isInstanceOf(BigDecimal.class);

        HistoricVariableInstance asDouble = variable(instance, "amountDouble");
        assertThat(asDouble.getTypeName()).isEqualTo("double");
        assertThat(asDouble.getValue()).isEqualTo(1234.5d);

        HistoricVariableInstance asText = variable(instance, "amountText");
        assertThat(asText.getTypeName()).isEqualTo("string");
        assertThat(asText.getValue()).isEqualTo("1234.50");

        // an integer is a Long, which Operaton stores as a long variable
        HistoricVariableInstance seats = variable(instance, "seats");
        assertThat(seats.getTypeName()).isEqualTo("long");
        assertThat(seats.getValue()).isEqualTo(42L);
    }
}
