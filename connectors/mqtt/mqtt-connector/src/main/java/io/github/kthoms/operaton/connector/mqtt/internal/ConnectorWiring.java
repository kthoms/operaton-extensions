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
package io.github.kthoms.operaton.connector.mqtt.internal;

import io.github.kthoms.operaton.connector.mqtt.broker.MqttBrokers;
import io.github.kthoms.operaton.connector.mqtt.connector.AbstractMqttConnector;
import io.github.kthoms.operaton.connector.mqtt.connector.MqttPublishConnector;
import org.operaton.connect.Connectors;
import org.operaton.connect.spi.Connector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Hands the configured brokers to the MQTT connectors. Loaded only when Operaton Connect is present. */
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
     * Sets the brokers on the shared connector instances.
     *
     * @throws IllegalStateException when a connector is not registered (the provider file is not visible to the
     *     class loader that loaded the Connect SPI)
     */
    public static void wire(MqttBrokers brokers) {
        for (String id : new String[] {MqttPublishConnector.ID}) {
            Connector<?> connector = Connectors.getConnector(id);
            if (!(connector instanceof AbstractMqttConnector mqtt)) {
                throw new IllegalStateException(("The connector '%s' is not registered with Operaton Connect (found:"
                                + " %s); is the extension jar on the same class path as operaton-connect-core?")
                        .formatted(id, connector));
            }
            mqtt.setBrokers(brokers);
        }
        LOG.debug("The MQTT connectors use the configured brokers {}", brokers.names());
    }

    /**
     * Takes the brokers away from the shared connector instances when they are still the ones wired (the plugin is
     * closed): a later request fails with "No MQTT broker configured" instead of reaching closed brokers.
     */
    public static void unwire(MqttBrokers brokers) {
        for (String id : new String[] {MqttPublishConnector.ID}) {
            Connector<?> connector = Connectors.getConnector(id);
            if (connector instanceof AbstractMqttConnector mqtt) {
                mqtt.clearBrokers(brokers);
            }
        }
    }
}
