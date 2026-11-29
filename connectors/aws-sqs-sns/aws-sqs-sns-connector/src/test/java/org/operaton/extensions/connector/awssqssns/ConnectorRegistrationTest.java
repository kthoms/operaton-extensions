/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.operaton.extensions.connector.awssqssns;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.connect.Connectors;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;
import org.operaton.extensions.connector.awssqssns.connector.OutboundRequest;

class ConnectorRegistrationTest {

    @Test
    void bothConnectorsAreRegisteredThroughTheConnectSpi() {
        for (String id : new String[] {"sqs-send", "sns-publish"}) {
            Connector<? extends ConnectorRequest<?>> connector = Connectors.getConnector(id);
            assertThat(connector).as(id).isNotNull();
            assertThat(connector.getId()).isEqualTo(id);
        }
    }

    @Test
    void failsLoudlyOutsideAnEngineCommand() {
        Connector<OutboundRequest> connector = Connectors.getConnector("sqs-send");
        OutboundRequest request = connector.createRequest();
        request.setRequestParameters(Map.of("queue", "q", "body", "b"));

        assertThatThrownBy(request::execute)
                .isInstanceOf(AwsSqsSnsException.class)
                .hasMessageContaining("process engine command");
    }
}
