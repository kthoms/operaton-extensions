/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.azurestoragequeue.connector.QueueConnectorProviders;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.connect.Connectors;
import org.operaton.connect.spi.Connector;

class ConnectorRegistrationTest {

    @Test
    void allFourConnectorsAreRegisteredThroughTheConnectSpi() {
        for (String id : new String[] {
            "azure-storage-queue-send",
            "azure-storage-queue-receive",
            "azure-storage-queue-peek",
            "azure-storage-queue-delete"
        }) {
            Connector<?> connector = Connectors.getConnector(id);
            assertThat(connector).as(id).isNotNull();
            assertThat(connector.getId()).isEqualTo(id);
        }
        assertThat(new QueueConnectorProviders.Send().getConnectorId()).isEqualTo("azure-storage-queue-send");
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void failsLoudlyOutsideAnEngineCommand() {
        for (String id : new String[] {
            "azure-storage-queue-send",
            "azure-storage-queue-receive",
            "azure-storage-queue-peek",
            "azure-storage-queue-delete"
        }) {
            Connector connector = Connectors.getConnector(id);
            var request = connector.createRequest();
            request.setRequestParameters(
                    Map.of("queue", "some-queue", "message", "b", "messageId", "m", "popReceipt", "p"));
            assertThatThrownBy(request::execute)
                    .as(id)
                    .isInstanceOf(AzureStorageQueueException.class)
                    .hasMessageContaining("process engine");
        }
    }
}
