/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.neo4j.spring;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.neo4j.driver.Session;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.neo4j.Neo4jContainer;

/** The Operaton Spring Boot engine picks up the plugin and runs the connector against a real Neo4j. */
@SpringBootTest(
        classes = StarterEngineIT.App.class,
        properties = {
            "spring.datasource.url=jdbc:h2:mem:starter-engine;DB_CLOSE_DELAY=-1",
            "operaton.bpm.database.schema-update=true",
            "operaton.extensions.connector.neo4j.connections.graph.username=neo4j",
            "operaton.extensions.connector.neo4j.connections.graph.password=" + StarterEngineIT.PASSWORD
        })
@Testcontainers
class StarterEngineIT {

    /** A throwaway of the test container. */
    static final String PASSWORD = "test-password-123";

    @SpringBootApplication
    static class App {}

    @Container
    static Neo4jContainer neo4j = new Neo4jContainer("neo4j:5")
            .withAdminPassword(PASSWORD)
            .withEnv("NEO4J_server_memory_heap_max__size", "512m");

    @DynamicPropertySource
    static void boltUri(DynamicPropertyRegistry registry) {
        registry.add("operaton.extensions.connector.neo4j.connections.graph.uri", neo4j::getBoltUrl);
    }

    @Autowired
    RuntimeService runtimeService;

    @Test
    void connectorRunsInTheSpringBootEngine() {
        try (Driver driver = GraphDatabase.driver(neo4j.getBoltUrl(), AuthTokens.basic("neo4j", PASSWORD));
                Session session = driver.session()) {
            session.run("CREATE (:Greeting {id: 1, text: 'hello'})").consume();
        }

        ProcessInstance instance = runtimeService.startProcessInstanceByKey("starter-lookup", Map.of("id", 1));

        assertThat(runtimeService.getVariable(instance.getId(), "greeting")).isEqualTo("hello");
    }
}
