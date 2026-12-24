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

import com.datastax.oss.driver.api.core.type.DataType;
import com.datastax.oss.driver.api.core.type.DataTypes;
import com.datastax.oss.driver.api.core.type.codec.registry.CodecRegistry;
import io.github.kthoms.operaton.connector.cassandra.internal.CqlValues;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Class-level check of the rule "a failure names the input, never its value": exception messages land in the process
 * history, so a hostile value given to any input must appear neither in the message of the exception nor in the message
 * of anything it chains. One table covers the parameter parsing, every CQL type of the value converter and every input
 * of the operations.
 */
class ErrorMessagesNeverEchoInputIT extends AbstractCassandraIT {

    /** Marks the value in a message; looks like what an attacker or a partner system would put in a field. */
    private static final String HOSTILE = "HOSTILE-7f3a'; DROP TABLE t; --";

    private static final String HOSTILE_NUMBER = "98765432109876543210123456789";
    private static final CodecRegistry CODECS = CodecRegistry.DEFAULT;

    private static Stream<Arguments> conversions() {
        BigInteger huge = new BigInteger(HOSTILE_NUMBER);
        Map<String, Object> hostileMap = new LinkedHashMap<>();
        hostileMap.put("k", HOSTILE);
        Map<String, Object> hostileKeyNullValue = new LinkedHashMap<>();
        hostileKeyNullValue.put(HOSTILE, null);
        Map<Object, Object> nullKeyHostileValue = new LinkedHashMap<>();
        nullKeyHostileValue.put(null, HOSTILE);
        return Stream.of(
                // null elements next to a hostile one: the message names the position, never a neighbour
                Arguments.of(DataTypes.listOf(DataTypes.TEXT), java.util.Arrays.asList(HOSTILE, null)),
                Arguments.of(
                        DataTypes.setOf(DataTypes.TEXT),
                        new java.util.LinkedHashSet<>(java.util.Arrays.asList(HOSTILE, null))),
                Arguments.of(DataTypes.mapOf(DataTypes.TEXT, DataTypes.TEXT), hostileKeyNullValue),
                Arguments.of(DataTypes.mapOf(DataTypes.TEXT, DataTypes.TEXT), nullKeyHostileValue),
                Arguments.of(DataTypes.BOOLEAN, HOSTILE),
                Arguments.of(DataTypes.TINYINT, HOSTILE),
                Arguments.of(DataTypes.TINYINT, huge),
                Arguments.of(DataTypes.SMALLINT, huge),
                Arguments.of(DataTypes.INT, HOSTILE),
                Arguments.of(DataTypes.INT, huge),
                Arguments.of(DataTypes.BIGINT, huge),
                Arguments.of(DataTypes.COUNTER, huge),
                Arguments.of(DataTypes.VARINT, HOSTILE),
                Arguments.of(DataTypes.FLOAT, HOSTILE),
                Arguments.of(DataTypes.FLOAT, huge),
                Arguments.of(DataTypes.FLOAT, new BigDecimal("1." + HOSTILE_NUMBER)),
                Arguments.of(DataTypes.DOUBLE, HOSTILE),
                Arguments.of(DataTypes.DOUBLE, new BigDecimal("1e400")),
                Arguments.of(DataTypes.DECIMAL, HOSTILE),
                Arguments.of(DataTypes.UUID, HOSTILE),
                Arguments.of(DataTypes.TIMEUUID, HOSTILE),
                Arguments.of(DataTypes.TIMESTAMP, HOSTILE),
                Arguments.of(DataTypes.DATE, HOSTILE),
                Arguments.of(DataTypes.TIME, HOSTILE),
                Arguments.of(DataTypes.INET, HOSTILE),
                Arguments.of(DataTypes.DURATION, HOSTILE),
                Arguments.of(DataTypes.BLOB, HOSTILE),
                Arguments.of(DataTypes.TEXT, new HostileToString()),
                Arguments.of(DataTypes.listOf(DataTypes.INT), List.of(1, HOSTILE)),
                Arguments.of(DataTypes.listOf(DataTypes.INT), HOSTILE),
                Arguments.of(DataTypes.setOf(DataTypes.UUID), List.of(HOSTILE)),
                Arguments.of(DataTypes.mapOf(DataTypes.TEXT, DataTypes.INT), Map.of(HOSTILE, HOSTILE)),
                Arguments.of(DataTypes.mapOf(DataTypes.INT, DataTypes.INT), Map.of(HOSTILE, 1)),
                Arguments.of(DataTypes.mapOf(DataTypes.TEXT, DataTypes.INT), hostileMap),
                Arguments.of(DataTypes.tupleOf(DataTypes.INT, DataTypes.TEXT), List.of(HOSTILE, "a")),
                Arguments.of(DataTypes.tupleOf(DataTypes.INT, DataTypes.TEXT), List.of(1, 2, HOSTILE)));
    }

    /** A value whose toString is hostile: a message must not print values by their toString. */
    private static final class HostileToString {
        @Override
        public String toString() {
            return HOSTILE;
        }
    }

    @ParameterizedTest
    @MethodSource("conversions")
    void aValueThatCannotBeConvertedIsNotQuoted(DataType type, Object value) {
        assertThatThrownBy(() -> CqlValues.toCql(type, value, "p", CODECS))
                .isInstanceOf(CassandraConnectorException.class)
                .satisfies(ErrorMessagesNeverEchoInputIT::assertNothingHostile);
    }

    @Test
    void parameterParsingDoesNotQuoteTheValue() {
        for (Object bad :
                new Object[] {HOSTILE, HOSTILE_NUMBER + "0", Double.valueOf(1e30), new BigInteger(HOSTILE_NUMBER)}) {
            assertThatThrownBy(() -> CassandraParameters.positiveInteger("n", bad))
                    .satisfies(ErrorMessagesNeverEchoInputIT::assertNothingHostile);
        }
        assertThatThrownBy(() -> CassandraParameters.positiveInteger("n", "-" + HOSTILE_NUMBER))
                .satisfies(ErrorMessagesNeverEchoInputIT::assertNothingHostile);
        assertThatThrownBy(() -> CassandraParameters.bool("b", HOSTILE, false))
                .satisfies(ErrorMessagesNeverEchoInputIT::assertNothingHostile);
        assertThatThrownBy(() -> ResultFormat.parse(HOSTILE))
                .satisfies(ErrorMessagesNeverEchoInputIT::assertNothingHostile);
        assertThatThrownBy(() -> CassandraParameters.asMap("m", new HostileToString()))
                .satisfies(ErrorMessagesNeverEchoInputIT::assertNothingHostile);
    }

    @Test
    void everyInputOfEveryOperationIsKeptOutOfItsErrors() {
        ddl("CREATE TYPE IF NOT EXISTS hostile_address (street text, zip int)");
        ddl("CREATE TABLE IF NOT EXISTS hostile_rows (id int PRIMARY KEY, a hostile_address, n int)");
        String select = "SELECT id FROM hostile_rows WHERE id = 1";
        String insert = "INSERT INTO hostile_rows (id, n) VALUES (:id, :n)";
        String update = "UPDATE hostile_rows SET a = :a WHERE id = 1";
        Map<String, Object> batchEntry = in("statement", insert, "parameters", in("id", 1, "n", 1));

        List<Runnable> calls = List.of(
                () -> call(CassandraOperation.SELECT, in("statement", select, "maxRows", HOSTILE)),
                () -> call(CassandraOperation.SELECT, in("statement", select, "maxRows", HOSTILE_NUMBER + "0")),
                () -> call(CassandraOperation.SELECT, in("statement", select, "paged", HOSTILE)),
                () -> call(CassandraOperation.SELECT, in("statement", select, "resultFormat", HOSTILE)),
                () -> call(CassandraOperation.SELECT, in("statement", select, "paged", true, "pagingState", HOSTILE)),
                () -> call(
                        CassandraOperation.SELECT,
                        in("statement", select, "paged", true, "pagingState", new byte[] {1, 2})),
                () -> call(CassandraOperation.SELECT, in("statement", select, "consistencyLevel", HOSTILE)),
                () -> call(CassandraOperation.SELECT, in("statement", select, "timeout", HOSTILE)),
                () -> call(CassandraOperation.EXECUTE, in("statement", select, "serialConsistencyLevel", HOSTILE)),
                () -> call(CassandraOperation.BATCH, in("statements", List.of(batchEntry), "batchType", HOSTILE)),
                () -> call(CassandraOperation.BATCH, in("statements", List.of(HOSTILE))),
                () -> call(
                        CassandraOperation.BATCH,
                        in("statements", List.of(in("statement", insert, "parameters", HOSTILE)))),
                () -> call(CassandraOperation.EXECUTE, in("statement", insert, "id", HOSTILE, "n", 1)),
                () -> call(CassandraOperation.EXECUTE, in("statement", insert, "id", 1, "n", HOSTILE_NUMBER)),
                () -> call(CassandraOperation.EXECUTE, in("statement", update, "a", Map.of(HOSTILE, 1))),
                () -> call(CassandraOperation.EXECUTE, in("statement", update, "a", Map.of("zip", HOSTILE))),
                () -> call(
                        CassandraOperation.EXECUTE,
                        in("statement", "UPDATE hostile_rows SET n = ? WHERE id = 1", "values", List.of(HOSTILE))),
                () -> call(
                        CassandraOperation.EXECUTE,
                        in("statement", "UPDATE hostile_rows SET n = ? WHERE id = 1", "values", HOSTILE)),
                () -> call(
                        CassandraOperation.LWT,
                        in(
                                "statement",
                                "UPDATE hostile_rows SET n = :n WHERE id = 1 IF n = :old",
                                "n",
                                1,
                                "old",
                                HOSTILE)));
        for (int i = 0; i < calls.size(); i++) {
            int index = i;
            assertThatThrownBy(() -> calls.get(index).run())
                    .as("call %d", index)
                    .isInstanceOf(CassandraConnectorException.class)
                    .satisfies(ErrorMessagesNeverEchoInputIT::assertNothingHostile);
        }
    }

    private static void assertNothingHostile(Throwable thrown) {
        for (Throwable t = thrown; t != null; t = t.getCause()) {
            assertThat(String.valueOf(t.getMessage()))
                    .doesNotContain("HOSTILE")
                    .doesNotContain("DROP TABLE")
                    .doesNotContain(HOSTILE_NUMBER);
        }
        for (Throwable suppressed : thrown.getSuppressed()) {
            assertNothingHostile(suppressed);
        }
    }
}
