/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.azureservicebus.connector.SendRequest;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.connect.Connectors;
import org.operaton.connect.spi.Connector;

class ConnectorRegistrationTest {

    @Test
    void theConnectorIsRegisteredThroughTheConnectSpi() {
        Connector<?> connector = Connectors.getConnector("servicebus-send");

        assertThat(connector).isNotNull();
        assertThat(connector.getId()).isEqualTo("servicebus-send");
    }

    @Test
    void failsLoudlyOutsideAnEngineCommand() {
        Connector<SendRequest> connector = Connectors.getConnector("servicebus-send");
        SendRequest request = connector.createRequest();
        request.setRequestParameters(Map.of("queue", "q", "message", "b"));

        assertThatThrownBy(request::execute)
                .isInstanceOf(AzureServiceBusException.class)
                .hasMessageContaining("process engine command");
    }
}
