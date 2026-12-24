/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.neo4j;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class Neo4jParametersTest {

    private static Map<String, Object> in(Object... keysAndValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }

    @Test
    void cypherParametersAreTheMapPlusEveryUnknownInput() {
        Map<String, Object> inputs = in(
                "query",
                "MATCH (n) WHERE n.id = $id RETURN n",
                "parameters",
                Map.of("id", 1),
                "name",
                "x",
                "maxRows",
                5);
        assertThat(Neo4jParameters.cypherParameters(inputs)).containsOnly(Map.entry("id", 1), Map.entry("name", "x"));
    }

    @Test
    void aNameInBothPlacesFails() {
        assertThatThrownBy(() -> Neo4jParameters.cypherParameters(in("parameters", Map.of("id", 1), "id", 2)))
                .isInstanceOf(Neo4jConnectorException.class)
                .hasMessageContaining("'id'");
    }

    @Test
    void theParametersInputMustBeAMap() {
        assertThatThrownBy(() -> Neo4jParameters.cypherParameters(in("parameters", "id=1")))
                .isInstanceOf(Neo4jConnectorException.class)
                .hasMessageContaining("must be a map");
    }

    @Test
    void everyInputNameOfAnyOperationIsReserved() {
        for (Neo4jOperation operation : Neo4jOperation.values()) {
            for (String name : operation.inputs()) {
                assertThat(Neo4jParameters.isKnownInput(name)).as(name).isTrue();
            }
        }
        for (String name : Neo4jParameters.COMMON) {
            assertThat(Neo4jParameters.isKnownInput(name)).as(name).isTrue();
        }
        assertThat(Neo4jParameters.isKnownInput("customerId")).isFalse();
    }

    @Test
    void theTimeoutIsAnIsoDurationWholeSecondsOrADuration() {
        assertThat(Neo4jParameters.timeout("PT10S")).isEqualTo(java.time.Duration.ofSeconds(10));
        assertThat(Neo4jParameters.timeout("pt1m")).isEqualTo(java.time.Duration.ofMinutes(1));
        assertThat(Neo4jParameters.timeout("10")).isEqualTo(java.time.Duration.ofSeconds(10));
        assertThat(Neo4jParameters.timeout(10)).isEqualTo(java.time.Duration.ofSeconds(10));
        assertThat(Neo4jParameters.timeout(0)).isEqualTo(java.time.Duration.ZERO);
        assertThat(Neo4jParameters.timeout(java.time.Duration.ofSeconds(3))).isEqualTo(java.time.Duration.ofSeconds(3));
        assertThat(Neo4jParameters.timeout(null)).isNull();
        for (Object bad :
                new Object[] {"PT-1S", "P", "PTxS", "soon", -1, "-1", 1.5, java.time.Duration.ofSeconds(-1)}) {
            assertThatThrownBy(() -> Neo4jParameters.timeout(bad))
                    .as(String.valueOf(bad))
                    .isInstanceOf(Neo4jConnectorException.class)
                    .hasMessageContaining("'timeout'");
        }
    }

    @Test
    void parsesBooleansAndIntegersStrictly() {
        assertThat(Neo4jParameters.bool("x", "TRUE", false)).isTrue();
        assertThat(Neo4jParameters.bool("x", null, true)).isTrue();
        assertThatThrownBy(() -> Neo4jParameters.bool("x", "yes", false)).isInstanceOf(Neo4jConnectorException.class);
        assertThat(Neo4jParameters.integer("x", "12")).isEqualTo(12);
        assertThat(Neo4jParameters.integer("x", 3L)).isEqualTo(3);
        assertThat(Neo4jParameters.integer("x", null)).isNull();
        assertThatThrownBy(() -> Neo4jParameters.integer("x", -1)).isInstanceOf(Neo4jConnectorException.class);
        assertThatThrownBy(() -> Neo4jParameters.integer("x", 1.5)).isInstanceOf(Neo4jConnectorException.class);
        assertThatThrownBy(() -> Neo4jParameters.integer("x", "many")).isInstanceOf(Neo4jConnectorException.class);
    }
}
