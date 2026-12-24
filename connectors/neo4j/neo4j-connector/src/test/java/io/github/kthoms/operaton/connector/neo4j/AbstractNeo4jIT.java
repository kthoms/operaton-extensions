/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.neo4j;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestInstance;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.neo4j.driver.Session;
import org.testcontainers.neo4j.Neo4jContainer;

/**
 * Starts one real Neo4j (community image) for the test class and gives direct access to it. The password is a
 * throwaway of the test container.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
abstract class AbstractNeo4jIT {

    static final String IMAGE = "neo4j:5";
    static final String PASSWORD = "test-password-123";

    Neo4jContainer neo4j;
    Neo4jDriverRegistry registry;
    Neo4jOperations operations;
    Driver raw;

    @BeforeAll
    void startNeo4j() {
        neo4j = newContainer();
        neo4j.start();
        Neo4jConnectionProperties properties = properties(neo4j);
        registry = new Neo4jDriverRegistry(Map.of("default", properties), Map.of());
        operations = new Neo4jOperations(registry);
        raw = GraphDatabase.driver(neo4j.getBoltUrl(), AuthTokens.basic("neo4j", PASSWORD));
    }

    static Neo4jContainer newContainer() {
        return new Neo4jContainer(IMAGE)
                .withAdminPassword(PASSWORD)
                .withEnv("NEO4J_server_memory_heap_max__size", "512m");
    }

    static Neo4jConnectionProperties properties(Neo4jContainer container) {
        Neo4jConnectionProperties properties = new Neo4jConnectionProperties();
        properties.setUri(container.getBoltUrl());
        properties.setUsername("neo4j");
        properties.setPassword(PASSWORD);
        return properties;
    }

    @AfterAll
    void stopNeo4j() {
        raw.close();
        registry.close();
        neo4j.stop();
    }

    @BeforeEach
    void cleanDatabase() {
        try (Session session = raw.session()) {
            session.run("MATCH (n) DETACH DELETE n").consume();
            for (String constraint : session.run("SHOW CONSTRAINTS YIELD name")
                    .list(r -> r.get("name").asString())) {
                session.run("DROP CONSTRAINT `" + constraint + "`").consume();
            }
        }
    }

    /** Runs a statement directly against the database. */
    void exec(String cypher) {
        try (Session session = raw.session()) {
            session.run(cypher).consume();
        }
    }

    long count(String cypher) {
        try (Session session = raw.session()) {
            return session.run(cypher).single().get(0).asLong();
        }
    }

    static Map<String, Object> in(Object... keysAndValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }

    Map<String, Object> call(Neo4jOperation operation, Map<String, Object> inputs) {
        return operations.execute(operation, inputs, Neo4jParameters.cypherParameters(inputs));
    }
}
