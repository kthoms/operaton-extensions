/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.connect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.IntegerValue;
import org.operaton.connect.Connectors;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;
import org.operaton.connect.spi.ConnectorResponse;

class ForeignConnectorsTest {

    @BeforeAll
    static void register() {
        ForeignConnectors.registerAll();
    }

    private static ConnectorResponse run(String id, String parameter, Object value) {
        Connector<?> connector = Connectors.getConnector(id);
        assertThat(connector).as("connector '%s' in Operaton's registry", id).isNotNull();
        ConnectorRequest<?> request = connector.createRequest();
        request.setRequestParameter(parameter, value);
        return request.execute();
    }

    @Test
    void aForeignConnectorFromAnyExtensionIsRegisteredAndWorks() {
        ConnectorResponse response = run("fixture-echo", "value", "hello");

        assertThat((String) response.getResponseParameter("receivedType")).isEqualTo("java.lang.String");
    }

    @Test
    void anOperatonTypedValueCrossesAsParameterAndAForeignOneAsResponseValue() {
        ConnectorResponse response = run("fixture-echo", "value", Variables.stringValue("typed"));

        assertThat((String) response.getResponseParameter("receivedType"))
                .startsWith("org.cibseven.bpm.engine.variable.impl.value.");
        Object answer = response.getResponseParameter("answer");
        assertThat(answer).isInstanceOf(IntegerValue.class);
        assertThat(((IntegerValue) answer).getValue()).isEqualTo(5);
    }

    @Test
    void anIdOperatonProvidesItselfKeepsOperatonsConnector() {
        ConnectorResponse response = run("fixture-collide", "x", "y");

        assertThat((String) response.getResponseParameter("owner")).isEqualTo("operaton");
    }

    @Test
    void registeringAgainChangesNothing() {
        Connector<?> before = Connectors.getConnector("fixture-echo");

        ForeignConnectors.registerAll();

        assertThat((Object) Connectors.getConnector("fixture-echo")).isSameAs(before);
    }

    @Test
    void aForeignFailureReachesTheCallerAsItIs() {
        assertThatThrownBy(() -> run("fixture-fail", "value", "v"))
                .isExactlyInstanceOf(IllegalStateException.class)
                .hasMessage("fixture failure v");
    }
}
