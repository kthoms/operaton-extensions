/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.nats.internal;

import io.github.kthoms.operaton.connector.nats.connector.AbstractNatsConnector;
import io.github.kthoms.operaton.connector.nats.connector.NatsPublishConnector;
import io.github.kthoms.operaton.connector.nats.connector.NatsRequestConnector;
import io.github.kthoms.operaton.connector.nats.server.NatsServers;
import org.operaton.connect.Connectors;
import org.operaton.connect.spi.Connector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Hands the configured servers to the NATS connectors. Loaded only when Operaton Connect is present. */
public final class ConnectorWiring {

    private static final Logger LOG = LoggerFactory.getLogger(ConnectorWiring.class);

    private ConnectorWiring() {}

    /** Whether the Connect SPI is on the classpath. */
    public static boolean available() {
        try {
            Class.forName("org.operaton.connect.Connectors", false, ConnectorWiring.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    /**
     * Sets the servers on the shared connector instances.
     *
     * @throws IllegalStateException when a connector is not registered (the provider file is not visible to the
     *     class loader that loaded the Connect SPI)
     */
    public static void wire(NatsServers servers) {
        for (String id : new String[] {NatsPublishConnector.ID, NatsRequestConnector.ID}) {
            Connector<?> connector = Connectors.getConnector(id);
            if (!(connector instanceof AbstractNatsConnector nats)) {
                throw new IllegalStateException(("The connector '%s' is not registered with Operaton Connect (found:"
                                + " %s); is the extension jar on the same class path as operaton-connect-core?")
                        .formatted(id, connector));
            }
            nats.setServers(servers);
        }
        LOG.debug("The NATS connectors use the configured servers {}", servers.names());
    }
}
