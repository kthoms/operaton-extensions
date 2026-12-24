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

import java.math.BigDecimal;
import java.math.BigInteger;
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
        assertThat(CassandraParameters.positiveInteger("n", 7L)).isEqualTo(7);
        assertThat(CassandraParameters.positiveInteger("n", 3.0)).isEqualTo(3);
        assertThat(CassandraParameters.positiveInteger("n", new BigDecimal("2.00")))
                .isEqualTo(2);
        assertThat(CassandraParameters.positiveInteger("n", Integer.MAX_VALUE)).isEqualTo(Integer.MAX_VALUE);
        for (Object bad : new Object[] {0, -1, 1.5, "x", 3_000_000_000L, (long) Integer.MAX_VALUE + 1}) {
            assertThatThrownBy(() -> CassandraParameters.positiveInteger("n", bad))
                    .isInstanceOf(CassandraConnectorException.class)
                    .hasMessageContaining("'n' must be");
        }
    }

    @Test
    void aNegativeLongIsRefusedBeforeItIsNarrowedToAnInt() {
        // -4294967295 narrowed to an int is 1: the check must see the long
        assertThat((int) -4294967295L).isEqualTo(1);
        for (Object bad : new Object[] {
            -4294967295L,
            BigInteger.valueOf(-4294967295L),
            new BigDecimal("-4294967295"),
            "-4294967295",
            -4294967295.0,
            new BigInteger("18446744073709551617")
        }) {
            assertThatThrownBy(() -> CassandraParameters.positiveInteger("n", bad))
                    .as(String.valueOf(bad))
                    .isInstanceOf(CassandraConnectorException.class)
                    .hasMessageStartingWith("'n' must be");
        }
        assertThatThrownBy(() -> CassandraParameters.positiveInteger("n", -4294967295L))
                .hasMessage("'n' must be at least 1");
    }

    @Test
    void theTimeoutIsAtMostOneHour() {
        assertThat(CassandraParameters.seconds("timeout", 3600)).isEqualTo(Duration.ofHours(1));
        assertThatThrownBy(() -> CassandraParameters.seconds("timeout", 3601))
                .isInstanceOf(CassandraConnectorException.class)
                .hasMessage("'timeout' must be at most 3600 seconds (one hour)");
    }

    @Test
    void booleansAreStrict() {
        assertThat(CassandraParameters.bool("b", null, true)).isTrue();
        assertThat(CassandraParameters.bool("b", "FALSE", true)).isFalse();
        assertThatThrownBy(() -> CassandraParameters.bool("b", "yes", false)).hasMessage("'b' must be true or false");
    }

    @Test
    void aMapInputThatIsNoMapFails() {
        assertThatThrownBy(() -> CassandraParameters.asMap("parameters", "text"))
                .hasMessage("'parameters' must be a map, but is java.lang.String");
    }
}
