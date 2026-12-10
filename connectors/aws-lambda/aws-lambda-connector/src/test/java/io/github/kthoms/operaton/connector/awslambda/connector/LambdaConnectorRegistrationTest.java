/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awslambda.connector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.awslambda.LambdaConnectorException;
import org.junit.jupiter.api.Test;
import org.operaton.connect.Connectors;
import org.operaton.connect.spi.Connector;

class LambdaConnectorRegistrationTest {

    @Test
    void theConnectorIsRegisteredThroughTheConnectSpi() {
        Connector<?> connector = Connectors.getConnector("lambda-invoke");

        assertThat(connector).isNotNull();
        assertThat(connector.getId()).isEqualTo("lambda-invoke");
    }

    @Test
    void failsLoudlyOutsideAnEngineCommand() {
        Connector<LambdaRequest> connector = Connectors.getConnector("lambda-invoke");
        LambdaRequest request = connector.createRequest();
        request.setRequestParameter("functionName", "fn");

        assertThatThrownBy(request::execute)
                .isInstanceOf(LambdaConnectorException.class)
                .hasMessageContaining("process engine command");
    }
}
