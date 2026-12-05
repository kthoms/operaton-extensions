/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.gcppubsub.connector.PublishRequest;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.connect.Connectors;
import org.operaton.connect.spi.Connector;

class ConnectorRegistrationTest {

    @Test
    void theConnectorIsRegisteredThroughTheConnectSpi() {
        Connector<?> connector = Connectors.getConnector("pubsub-publish");

        assertThat(connector).isNotNull();
        assertThat(connector.getId()).isEqualTo("pubsub-publish");
    }

    @Test
    void failsLoudlyOutsideAnEngineCommand() {
        Connector<PublishRequest> connector = Connectors.getConnector("pubsub-publish");
        PublishRequest request = connector.createRequest();
        request.setRequestParameters(Map.of("topic", "t", "message", "b"));

        assertThatThrownBy(request::execute)
                .isInstanceOf(GcpPubSubException.class)
                .hasMessageContaining("process engine command");
    }
}
