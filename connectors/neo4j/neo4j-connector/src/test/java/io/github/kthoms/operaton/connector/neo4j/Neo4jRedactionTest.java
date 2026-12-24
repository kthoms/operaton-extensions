/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.neo4j;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.neo4j.internal.ParameterConverter;
import java.math.BigInteger;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A connector exception that wraps a parser or driver exception keeps it as the cause (ERR-1), but never with a
 * message that can quote the invalid input or the URI.
 */
class Neo4jRedactionTest {

    private record Case(String name, String secret, Runnable action) {}

    @Test
    void everyRewrappedFailureHasACauseWithoutTheInputInItsMessages() {
        Case[] cases = {
            new Case("maxRows", "abc-secret", () -> Neo4jParameters.integer("maxRows", "abc-secret")),
            new Case("timeout ISO", "PXX-secret", () -> Neo4jParameters.timeout("PXX-secret")),
            new Case("timeout number", "-77123", () -> Neo4jParameters.timeout(-77123)),
            new Case("timeout text", "-77124", () -> Neo4jParameters.timeout("-77124")),
            new Case("string-variable-limit", "0", () -> {
                Neo4jConnectionProperties p = new Neo4jConnectionProperties();
                p.setUri("bolt://localhost");
                p.setStringVariableLimit(0);
                new Neo4jDriverRegistry(Map.of("c", p), Map.of());
            }),
            new Case("uri", "bad host", () -> {
                Neo4jConnectionProperties p = new Neo4jConnectionProperties();
                p.setUri("bolt://bad host");
                new Neo4jDriverRegistry(Map.of("c", p), Map.of());
            }),
            new Case(
                    "BigInteger",
                    "1180591620717411303424",
                    () -> ParameterConverter.convert(Map.of("big", BigInteger.TWO.pow(70)))),
        };
        for (Case c : cases) {
            assertThatThrownBy(c.action::run).as(c.name).isInstanceOfSatisfying(Neo4jConnectorException.class, e -> {
                assertThat(e.getCause()).as(c.name + " cause").isNotNull();
                for (Throwable t = e; t != null; t = t.getCause()) {
                    if (t != e || !c.name.equals("string-variable-limit")) {
                        assertThat(String.valueOf(t.getMessage()))
                                .as(c.name + " message of " + t.getClass().getSimpleName())
                                .doesNotContain(c.secret.length() > 1 ? c.secret : "\u0000");
                    }
                }
            });
        }
    }
}
