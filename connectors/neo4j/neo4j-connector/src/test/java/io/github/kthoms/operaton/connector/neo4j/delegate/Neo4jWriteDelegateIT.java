/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.neo4j.delegate;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.kthoms.operaton.connector.neo4j.Neo4jConnectionProperties;
import io.github.kthoms.operaton.connector.neo4j.Neo4jConnectors;
import io.github.kthoms.operaton.connector.neo4j.Neo4jDriverRegistry;
import java.lang.reflect.Proxy;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.neo4j.driver.Session;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.Expression;
import org.testcontainers.neo4j.Neo4jContainer;

/**
 * ERR-9 of the write delegate against a real Neo4j: once the write is committed, a variable that cannot be set is
 * logged (class only) and does not fail the task, because a job retry would write again. The engine's
 * {@code DelegateExecution} is the only stand-in: nothing in a real engine fails {@code setVariable} for a plain
 * value, so the failure is injected there.
 */
class Neo4jWriteDelegateIT {

    private static final String PASSWORD = "test-password-123";
    static Neo4jContainer neo4j;
    static Neo4jDriverRegistry registry;
    static Driver raw;

    @BeforeAll
    static void start() {
        neo4j = new Neo4jContainer("neo4j:5")
                .withAdminPassword(PASSWORD)
                .withEnv("NEO4J_server_memory_heap_max__size", "512m");
        neo4j.start();
        Neo4jConnectionProperties properties = new Neo4jConnectionProperties();
        properties.setUri(neo4j.getBoltUrl());
        properties.setUsername("neo4j");
        properties.setPassword(PASSWORD);
        registry = new Neo4jDriverRegistry(Map.of("default", properties), Map.of());
        Neo4jConnectors.setShared(registry);
        raw = GraphDatabase.driver(neo4j.getBoltUrl(), AuthTokens.basic("neo4j", PASSWORD));
    }

    @AfterAll
    static void stop() {
        Neo4jConnectors.clearShared(registry);
        raw.close();
        registry.close();
        neo4j.stop();
    }

    private static Expression literal(String text) {
        return (Expression) Proxy.newProxyInstance(
                Expression.class.getClassLoader(), new Class<?>[] {Expression.class}, (proxy, method, args) -> {
                    return switch (method.getName()) {
                        case "getValue", "getExpressionText" -> text;
                        case "isLiteralText" -> true;
                        default -> throw new UnsupportedOperationException(method.getName());
                    };
                });
    }

    private static DelegateExecution execution(Map<String, Object> set) {
        return (DelegateExecution) Proxy.newProxyInstance(
                DelegateExecution.class.getClassLoader(),
                new Class<?>[] {DelegateExecution.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("setVariable")) {
                        if ("broken".equals(args[0])) {
                            throw new IllegalStateException("secret-looking detail");
                        }
                        set.put((String) args[0], args[1]);
                        return null;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    @Test
    void aVariableThatCannotBeSetAfterTheCommitIsLoggedAndDoesNotFailTheTask() {
        Logger logger = (Logger) org.slf4j.LoggerFactory.getLogger(AbstractNeo4jDelegate.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        Neo4jWriteDelegate delegate = new Neo4jWriteDelegate();
        delegate.query = literal("CREATE (:Committed {id: 'c1'})");
        delegate.countersVariable = literal("broken");
        delegate.resultVariable = literal("rows");
        Map<String, Object> set = new LinkedHashMap<>();

        try {
            delegate.execute(execution(set));
        } finally {
            logger.detachAppender(appender);
        }

        try (Session session = raw.session()) {
            assertThat(session.run("MATCH (c:Committed) RETURN count(c)")
                            .single()
                            .get(0)
                            .asLong())
                    .isEqualTo(1);
        }
        // the other output was still set
        assertThat(set).containsKey("rows");
        assertThat(appender.list)
                .filteredOn(e -> e.getLevel() == Level.WARN)
                .singleElement()
                .satisfies(e -> assertThat(e.getFormattedMessage())
                        .contains("neo4j-write committed")
                        .contains("'broken'")
                        .contains(IllegalStateException.class.getName())
                        .doesNotContain("secret-looking detail"));
    }
}
