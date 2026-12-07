/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob.connector;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.azureblob.AzureBlobConnectorException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.operaton.connect.Connectors;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

class AzureBlobConnectorRegistrationTest {

    @Test
    void allConnectorsAreRegisteredThroughTheConnectSpi() {
        for (String id : List.of(
                "azure-blob-put",
                "azure-blob-get",
                "azure-blob-list",
                "azure-blob-copy",
                "azure-blob-delete",
                "azure-blob-sas")) {
            Connector<? extends ConnectorRequest<?>> connector = Connectors.getConnector(id);
            assertThat(connector).as(id).isNotNull();
            assertThat(connector.getId()).isEqualTo(id);
        }
    }

    @Test
    void failsLoudlyOutsideAnEngineCommand() {
        Connector<AzureBlobRequest> connector = Connectors.getConnector("azure-blob-list");
        AzureBlobRequest request = connector.createRequest();
        org.assertj.core.api.Assertions.assertThatThrownBy(request::execute)
                .isInstanceOf(AzureBlobConnectorException.class)
                .hasMessageContaining("process engine command");
    }
}
