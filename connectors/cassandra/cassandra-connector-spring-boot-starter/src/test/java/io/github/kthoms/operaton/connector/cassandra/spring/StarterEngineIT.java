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
package io.github.kthoms.operaton.connector.cassandra.spring;

import static org.assertj.core.api.Assertions.assertThat;

import com.datastax.oss.driver.api.core.CqlSession;
import io.github.kthoms.operaton.connector.cassandra.CassandraSessionRegistry;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The Operaton Spring Boot engine picks up the plugin and runs the connectors against a real Cassandra, with one
 * connection built from properties and one that shares the application's own {@code CqlSession} bean.
 */
@SpringBootTest(
        classes = StarterEngineIT.App.class,
        properties = {
            "spring.datasource.url=jdbc:h2:mem:starter-engine;DB_CLOSE_DELAY=-1",
            "operaton.bpm.database.schema-update=true",
            "operaton.extensions.connector.cassandra.connections.events.keyspace=starter_events",
            "operaton.extensions.connector.cassandra.connections.events.allow-insecure-transport=true",
            "operaton.extensions.connector.cassandra.connections.shared.bean-name=appSession"
        })
class StarterEngineIT {

    @SpringBootApplication
    @Import(AppSession.class)
    static class App {}

    static class AppSession {
        @Bean(destroyMethod = "close")
        CqlSession appSession() {
            return StarterCluster.session("starter_events");
        }
    }

    @DynamicPropertySource
    static void cassandra(DynamicPropertyRegistry registry) {
        StarterCluster.createGreetings("starter_events");
        registry.add(
                "operaton.extensions.connector.cassandra.connections.events.contact-points",
                StarterCluster::contactPoint);
        registry.add(
                "operaton.extensions.connector.cassandra.connections.events.local-datacenter",
                () -> StarterCluster.container().getLocalDatacenter());
    }

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    CassandraSessionRegistry registry;

    @Autowired
    CqlSession appSession;

    @Test
    void connectorRunsInTheSpringBootEngineOnAConnectionBuiltFromProperties() {
        ProcessInstance instance =
                runtimeService.startProcessInstanceByKey("starter-lookup", Map.of("id", 1, "connectionName", "events"));

        assertThat(runtimeService.getVariable(instance.getId(), "greeting")).isEqualTo("hello");
    }

    @Test
    void connectorRunsOnTheApplicationsOwnSessionBean() {
        ProcessInstance instance =
                runtimeService.startProcessInstanceByKey("starter-lookup", Map.of("id", 1, "connectionName", "shared"));

        assertThat(registry.connection("shared").session()).isSameAs(appSession);
        assertThat(runtimeService.getVariable(instance.getId(), "greeting")).isEqualTo("hello");
    }

    @Test
    void theRegistryOwnsOnlyTheSessionItBuilt() {
        assertThat(registry.names()).containsExactlyInAnyOrder("events", "shared");
        assertThat(registry.connection("events").session()).isNotSameAs(appSession);
        assertThat(registry.connection("events").session().isClosed()).isFalse();
    }
}
