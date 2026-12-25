/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.awskinesis.connector.OutboundRequest;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.connect.Connectors;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

class ConnectorRegistrationTest {

    @Test
    void bothConnectorsAreRegisteredThroughTheConnectSpi() {
        for (String id : new String[] {"kinesis-put-record", "kinesis-put-records"}) {
            Connector<? extends ConnectorRequest<?>> connector = Connectors.getConnector(id);
            assertThat(connector).as(id).isNotNull();
            assertThat(connector.getId()).isEqualTo(id);
        }
    }

    @Test
    void failsLoudlyOutsideAnEngineCommand() {
        Connector<OutboundRequest> connector = Connectors.getConnector("kinesis-put-record");
        OutboundRequest request = connector.createRequest();
        request.setRequestParameters(Map.of("stream", "s", "data", "b", "partitionKey", "k"));

        assertThatThrownBy(request::execute).isInstanceOf(AwsKinesisException.class);
    }
}
