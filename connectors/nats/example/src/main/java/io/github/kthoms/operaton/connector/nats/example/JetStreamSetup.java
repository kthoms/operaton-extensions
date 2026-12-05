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
package io.github.kthoms.operaton.connector.nats.example;

import io.github.kthoms.operaton.connector.nats.server.NatsServers;
import io.nats.client.Connection;
import io.nats.client.JetStreamApiException;
import io.nats.client.JetStreamManagement;
import io.nats.client.api.StreamConfiguration;
import java.io.IOException;
import java.util.List;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.stereotype.Component;

/**
 * Creates the streams the scenario needs when they do not exist yet. The connector never creates streams: a stream
 * is infrastructure with a retention and storage policy, which belongs to the platform. It runs before the consumers
 * start (a bean is initialized before the lifecycle that starts them).
 */
@Component
class JetStreamSetup implements InitializingBean {

    /** Orders from the shop, subject {@code orders.received}. */
    static final String ORDERS = "ORDERS";

    /** Order status events published by the process, subjects {@code orders.status.*}. */
    static final String ORDER_STATUS = "ORDER_STATUS";

    /** Messages the order subscription could not process, subjects {@code dlq.>}. */
    static final String DEAD_LETTERS = "DEAD_LETTERS";

    private final NatsServers servers;

    JetStreamSetup(NatsServers servers) {
        this.servers = servers;
    }

    @Override
    public void afterPropertiesSet() throws IOException, JetStreamApiException {
        Connection connection = servers.get(null).connection();
        JetStreamManagement management = connection.jetStreamManagement();
        List<String> existing = management.getStreamNames();
        create(management, existing, ORDERS, "orders.received");
        create(management, existing, ORDER_STATUS, "orders.status.*");
        create(management, existing, DEAD_LETTERS, "dlq.>");
    }

    private static void create(JetStreamManagement management, List<String> existing, String name, String subjects)
            throws IOException, JetStreamApiException {
        if (!existing.contains(name)) {
            management.addStream(
                    StreamConfiguration.builder().name(name).subjects(subjects).build());
        }
    }
}
