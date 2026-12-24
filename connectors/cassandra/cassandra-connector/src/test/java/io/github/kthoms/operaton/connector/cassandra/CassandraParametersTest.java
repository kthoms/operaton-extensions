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
package io.github.kthoms.operaton.connector.cassandra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CassandraParametersTest {

    @Test
    void unknownInputsAreNamedParametersAndAMapAddsToThem() {
        Map<String, Object> values =
                CassandraParameters.namedValues(Map.of("statement", "x", "deviceId", 7, "parameters", Map.of("ts", 1)));

        assertThat(values).containsOnly(Map.entry("deviceId", 7), Map.entry("ts", 1));
    }

    @Test
    void aNameGivenTwiceFails() {
        assertThatThrownBy(() ->
                        CassandraParameters.namedValues(Map.of("deviceId", 7, "parameters", Map.of("deviceId", 8))))
                .hasMessage("Parameter 'deviceId' is given both as an input and in the 'parameters' map");
    }

    @Test
    void everyDeclaredInputNameIsReservedAsAParameterName() {
        for (CassandraOperation operation : CassandraOperation.values()) {
            for (String input : operation.inputs()) {
                assertThat(CassandraParameters.isKnownInput(input)).as(input).isTrue();
            }
        }
        for (String input : CassandraParameters.COMMON) {
            assertThat(CassandraParameters.isKnownInput(input)).as(input).isTrue();
        }
        assertThat(CassandraParameters.isKnownInput("deviceId")).isFalse();
    }

    @Test
    void integersAreStrictlyPositive() {
        assertThat(CassandraParameters.positiveInteger("n", null)).isNull();
        assertThat(CassandraParameters.positiveInteger("n", 1)).isEqualTo(1);
        assertThat(CassandraParameters.positiveInteger("n", " 25 ")).isEqualTo(25);
        assertThat(CassandraParameters.seconds("timeout", 5)).isEqualTo(Duration.ofSeconds(5));
        for (Object bad : new Object[] {0, -1, 1.5, "x", 3_000_000_000L}) {
            assertThatThrownBy(() -> CassandraParameters.positiveInteger("n", bad))
                    .isInstanceOf(CassandraConnectorException.class)
                    .hasMessageContaining("'n' must be");
        }
    }

    @Test
    void booleansAreStrict() {
        assertThat(CassandraParameters.bool("b", null, true)).isTrue();
        assertThat(CassandraParameters.bool("b", "FALSE", true)).isFalse();
        assertThatThrownBy(() -> CassandraParameters.bool("b", "yes", false))
                .hasMessage("'b' must be true or false, but is 'yes'");
    }

    @Test
    void aMapInputThatIsNoMapFails() {
        assertThatThrownBy(() -> CassandraParameters.asMap("parameters", "text"))
                .hasMessage("'parameters' must be a map, but is java.lang.String");
    }
}
