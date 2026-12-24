/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.neo4j;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.neo4j.internal.ParameterConverter;
import io.github.kthoms.operaton.connector.neo4j.internal.RedactedCause;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.neo4j.driver.Driver;
import org.neo4j.driver.async.AsyncSession;
import org.neo4j.driver.exceptions.ClientException;

/**
 * The failures the connector wraps (invalid inputs, an unusable URI or CA file, a failed or abandoned driver call)
 * keep the original as the cause (ERR-1), and no message, {@code toString()} or suppressed exception of the chain
 * quotes the input, URI or file content. Covered here: the rows below; the driver's own errors against a real server
 * are covered by {@code Neo4jOperationsIT}, the deadline against a paused server by {@code Neo4jConnectionLossIT}.
 */
class Neo4jRedactionTest {

    /**
     * @param secret text that must not appear anywhere in the chain; {@code null}: the failure has no input text
     * @param cause the type the cause must have, or {@code null} for none required beyond non-null
     */
    private record Case(String name, String secret, Class<? extends Throwable> cause, Runnable action) {}

    private static Neo4jConnectionProperties bolt() {
        Neo4jConnectionProperties p = new Neo4jConnectionProperties();
        p.setUri("bolt://localhost");
        return p;
    }

    /** A driver whose async session ends every transaction with {@code failure}. */
    private static Neo4jOperations operationsFailingWith(Throwable failure, Duration timeout) {
        AsyncSession session = (AsyncSession) Proxy.newProxyInstance(
                Neo4jRedactionTest.class.getClassLoader(), new Class<?>[] {AsyncSession.class}, (proxy, m, args) -> {
                    if (m.getName().equals("closeAsync")) {
                        return CompletableFuture.completedFuture(null);
                    }
                    if (m.getName().startsWith("execute")) {
                        return failure == null ? new CompletableFuture<>() : CompletableFuture.failedFuture(failure);
                    }
                    throw new UnsupportedOperationException(m.getName());
                });
        Driver driver = (Driver) Proxy.newProxyInstance(
                Neo4jRedactionTest.class.getClassLoader(), new Class<?>[] {Driver.class}, (proxy, m, args) -> {
                    if (m.getName().equals("session")) {
                        return session;
                    }
                    if (m.getName().equals("close")) {
                        return null;
                    }
                    throw new UnsupportedOperationException(m.getName());
                });
        Neo4jConnectionProperties p = new Neo4jConnectionProperties();
        p.setDefaultTimeout(timeout);
        p.setCallTimeout(timeout);
        return new Neo4jOperations(new Neo4jDriverRegistry(Map.of("default", p), Map.of("default", driver)));
    }

    private static void call(Neo4jOperations operations) {
        operations.execute(Neo4jOperation.VALUE, Map.of("query", "RETURN 1"), Map.of());
    }

    @Test
    void everyWrappedFailureHasACauseThatNeverQuotesTheInput(@TempDir Path dir) throws IOException {
        Path badCa = dir.resolve("ca.pem");
        Files.writeString(badCa, "-----BEGIN CERTIFICATE-----\nsecret-pem-content\n-----END CERTIFICATE-----\n");
        Case[] cases = {
            new Case(
                    "maxRows",
                    "abc-secret",
                    RedactedCause.class,
                    () -> Neo4jParameters.integer("maxRows", "abc-secret")),
            new Case("timeout ISO", "PXX-secret", RedactedCause.class, () -> Neo4jParameters.timeout("PXX-secret")),
            new Case("timeout number", "-77123", Neo4jConnectorException.class, () -> Neo4jParameters.timeout(-77123)),
            new Case("timeout text", "-77124", Neo4jConnectorException.class, () -> Neo4jParameters.timeout("-77124")),
            new Case("string-variable-limit", "-4242", Neo4jConnectorException.class, () -> {
                Neo4jConnectionProperties p = bolt();
                p.setStringVariableLimit(-4242);
                new Neo4jDriverRegistry(Map.of("c", p), Map.of());
            }),
            new Case("uri", "bad host", RedactedCause.class, () -> {
                Neo4jConnectionProperties p = bolt();
                p.setUri("bolt://bad host");
                new Neo4jDriverRegistry(Map.of("c", p), Map.of());
            }),
            new Case(
                    "BigInteger",
                    "1180591620717411303424",
                    RedactedCause.class,
                    () -> ParameterConverter.convert(Map.of("big", BigInteger.TWO.pow(70)))),
            new Case("driver creation", "secret-pem-content", RedactedCause.class, () -> {
                Neo4jConnectionProperties p = bolt();
                p.setTlsCaFile(badCa.toString());
                new Neo4jDriverRegistry(Map.of("c", p), Map.of());
            }),
            new Case(
                    "runtime failure of the future",
                    "secret-state",
                    RedactedCause.class,
                    () -> call(
                            operationsFailingWith(new IllegalStateException("secret-state"), Duration.ofSeconds(5)))),
            new Case(
                    "checked failure of the future",
                    "secret-io",
                    RedactedCause.class,
                    () -> call(operationsFailingWith(new IOException("secret-io"), Duration.ofSeconds(5)))),
            new Case(
                    "database error",
                    "secret-db-message",
                    RedactedCause.class,
                    () -> call(operationsFailingWith(
                            new ClientException("Neo.ClientError.Statement.SyntaxError", "secret-db-message"),
                            Duration.ofSeconds(5)))),
            new Case(
                    "call-timeout",
                    null,
                    TimeoutException.class,
                    () -> call(operationsFailingWith(null, Duration.ofSeconds(1)))),
        };
        for (Case c : cases) {
            assertThatThrownBy(c.action::run).as(c.name).isInstanceOfSatisfying(Neo4jConnectorException.class, e -> {
                assertThat(e.getCause()).as(c.name + " cause").isNotNull();
                assertThat(e.getCause()).as(c.name + " cause type").isInstanceOf(c.cause);
                walk(c, e);
            });
        }
    }

    private static void walk(Case c, Throwable t) {
        if (c.secret != null) {
            assertThat(String.valueOf(t.getMessage()))
                    .as(c.name + " message of " + t.getClass().getSimpleName())
                    .doesNotContain(c.secret);
            assertThat(t.toString())
                    .as(c.name + " toString of " + t.getClass().getSimpleName())
                    .doesNotContain(c.secret);
        }
        for (Throwable suppressed : t.getSuppressed()) {
            walk(c, suppressed);
        }
        if (t.getCause() != null) {
            walk(c, t.getCause());
        }
    }

    @Test
    void anInterruptedCallKeepsTheInterruptFlagAndTheCause() {
        Thread.currentThread().interrupt();
        try {
            assertThatThrownBy(() -> call(operationsFailingWith(null, Duration.ofSeconds(30))))
                    .isInstanceOfSatisfying(Neo4jConnectorException.class, e -> {
                        assertThat(e.getMessage()).contains("was interrupted");
                        assertThat(e.getCause()).isInstanceOf(InterruptedException.class);
                    });
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void aConnectorExceptionOfTheFutureIsNotWrapped() {
        Neo4jConnectorException original = new Neo4jConnectorException("original");
        assertThatThrownBy(() -> call(operationsFailingWith(original, Duration.ofSeconds(5))))
                .isSameAs(original);
    }

    @Test
    void anOutOfRangeStringVariableLimitMessageDoesNotQuoteTheValue() {
        Neo4jConnectionProperties p = bolt();
        p.setStringVariableLimit(-4242);
        assertThatThrownBy(() -> new Neo4jDriverRegistry(Map.of("c", p), Map.of()))
                .hasMessageContaining("string-variable-limit")
                .hasMessageNotContaining("-4242");
    }
}
