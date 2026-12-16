/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awsdynamodb.connector;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.awsdynamodb.internal.DynamoDbAction;
import java.util.ArrayList;
import java.util.List;
import java.util.ServiceLoader;
import org.junit.jupiter.api.Test;
import org.operaton.connect.spi.ConnectorProvider;

class DynamoDbConnectorRegistrationTest {

    @Test
    void everyActionIsRegisteredThroughTheConnectSpiUnderItsId() {
        List<String> ids = new ArrayList<>();
        for (ConnectorProvider provider : ServiceLoader.load(ConnectorProvider.class)) {
            if (provider instanceof DynamoDbGetConnectorProvider
                    || provider instanceof DynamoDbPutConnectorProvider
                    || provider instanceof DynamoDbUpdateConnectorProvider
                    || provider instanceof DynamoDbQueryConnectorProvider
                    || provider instanceof DynamoDbDeleteConnectorProvider) {
                ids.add(provider.getConnectorId());
                assertThat(provider.createConnectorInstance()).isInstanceOf(DynamoDbConnector.class);
            }
        }

        assertThat(ids)
                .containsExactlyInAnyOrder(List.of(DynamoDbAction.values()).stream()
                        .map(DynamoDbAction::id)
                        .toArray(String[]::new));
    }
}
