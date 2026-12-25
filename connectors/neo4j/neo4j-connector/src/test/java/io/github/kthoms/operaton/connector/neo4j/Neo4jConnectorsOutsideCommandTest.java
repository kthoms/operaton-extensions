/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.neo4j;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Registry lookup on a thread without an engine command. Operaton 2.0 and 2.1 return null from
 * {@code Context.getProcessEngineConfiguration()} there and 2.2 throws; the lookup must behave the same on all of them.
 */
class Neo4jConnectorsOutsideCommandTest {

    @Test
    void usesTheSharedRegistryOutsideACommand() {
        Neo4jConnectionProperties properties = new Neo4jConnectionProperties();
        properties.setUri("bolt://localhost:27999");
        try (Neo4jDriverRegistry shared = new Neo4jDriverRegistry(Map.of("default", properties), Map.of())) {
            Neo4jConnectors.setShared(shared);
            try {
                assertThat(Neo4jConnectors.current()).isSameAs(shared);
            } finally {
                Neo4jConnectors.clearShared(shared);
            }
        }
    }

    @Test
    void failsWithTheConnectorsOwnExceptionWhenNothingIsSet() {
        assertThatThrownBy(Neo4jConnectors::current)
                .isExactlyInstanceOf(Neo4jConnectorException.class)
                .hasMessageContaining("outside a process engine and no shared registry set");
    }
}
