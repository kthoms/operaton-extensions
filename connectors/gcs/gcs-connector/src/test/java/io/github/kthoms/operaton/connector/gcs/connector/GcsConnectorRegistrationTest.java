/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcs.connector;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.gcs.GcsConnectorException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.operaton.connect.Connectors;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

class GcsConnectorRegistrationTest {

    @Test
    void allConnectorsAreRegisteredThroughTheConnectSpi() {
        for (String id : List.of("gcs-put", "gcs-get", "gcs-list", "gcs-copy", "gcs-delete", "gcs-signed-url")) {
            Connector<? extends ConnectorRequest<?>> connector = Connectors.getConnector(id);
            assertThat(connector).as(id).isNotNull();
            assertThat(connector.getId()).isEqualTo(id);
        }
    }

    @Test
    void failsLoudlyOutsideAnEngineCommand() {
        Connector<GcsRequest> connector = Connectors.getConnector("gcs-list");
        GcsRequest request = connector.createRequest();
        org.assertj.core.api.Assertions.assertThatThrownBy(request::execute)
                .isInstanceOf(GcsConnectorException.class)
                .hasMessageContaining("process engine command");
    }
}
