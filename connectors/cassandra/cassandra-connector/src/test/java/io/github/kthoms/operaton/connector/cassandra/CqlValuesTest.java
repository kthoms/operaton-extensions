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

import com.datastax.oss.driver.api.core.data.CqlDuration;
import com.datastax.oss.driver.api.core.type.DataType;
import com.datastax.oss.driver.api.core.type.DataTypes;
import com.datastax.oss.driver.api.core.type.codec.registry.CodecRegistry;
import io.github.kthoms.operaton.connector.cassandra.internal.CqlValues;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Input and output conversion of values, with the boundaries of every integer type. */
class CqlValuesTest {

    private static final CodecRegistry CODECS = CodecRegistry.DEFAULT;

    private static Object toCql(DataType type, Object value) {
        return CqlValues.toCql(type, value, "p", CODECS);
    }

    @Test
    void nullStaysNull() {
        assertThat(toCql(DataTypes.TEXT, null)).isNull();
    }

    @Test
    void textAcceptsOnlyText() {
        assertThat(toCql(DataTypes.TEXT, new StringBuilder("a"))).isEqualTo("a");
        assertThatThrownBy(() -> toCql(DataTypes.TEXT, 5))
                .isInstanceOf(CassandraConnectorException.class)
                .hasMessage("'p' is a java.lang.Integer, which cannot be bound to the CQL type text");
    }

    @ParameterizedTest(name = "{0} accepts {1} and rejects {2}")
    @CsvSource({
        "tinyint, 127, 128",
        "tinyint, -128, -129",
        "smallint, 32767, 32768",
        "smallint, -32768, -32769",
        "int, 2147483647, 2147483648",
        "int, -2147483648, -2147483649",
        "bigint, 9223372036854775807, 9223372036854775808",
        "bigint, -9223372036854775808, -9223372036854775809"
    })
    void integersAcceptTheBoundaryAndRejectOneBeyondIt(String type, String accepted, String rejected) {
        DataType cqlType = switch (type) {
            case "tinyint" -> DataTypes.TINYINT;
            case "smallint" -> DataTypes.SMALLINT;
            case "int" -> DataTypes.INT;
            default -> DataTypes.BIGINT;
        };

        assertThat(toCql(cqlType, new BigInteger(accepted))).hasToString(accepted);
        assertThatThrownBy(() -> toCql(cqlType, new BigInteger(rejected)))
                .isInstanceOf(CassandraConnectorException.class)
                .hasMessageContaining("outside the range of the CQL type " + type);
    }

    @Test
    void integersConvertToTheJavaTypeOfTheColumn() {
        assertThat(toCql(DataTypes.TINYINT, 7)).isEqualTo((byte) 7);
        assertThat(toCql(DataTypes.SMALLINT, 7L)).isEqualTo((short) 7);
        assertThat(toCql(DataTypes.INT, (short) 7)).isEqualTo(7);
        assertThat(toCql(DataTypes.BIGINT, 7)).isEqualTo(7L);
        assertThat(toCql(DataTypes.COUNTER, "7")).isEqualTo(7L);
        assertThat(toCql(DataTypes.VARINT, 7)).isEqualTo(BigInteger.valueOf(7));
        assertThat(toCql(DataTypes.INT, 7.0)).isEqualTo(7);
    }

    @Test
    void aFractionIsNotAnInteger() {
        assertThatThrownBy(() -> toCql(DataTypes.INT, 7.5))
                .isInstanceOf(CassandraConnectorException.class)
                .hasMessageContaining("'p' is not a whole number, for the CQL type int");
        assertThatThrownBy(() -> toCql(DataTypes.INT, "seven"))
                .isInstanceOf(CassandraConnectorException.class)
                .hasMessageContaining("'p' is not a number for the CQL type int");
    }

    @ParameterizedTest(name = "{0} refuses {1} without expanding it")
    @CsvSource({
        "varint, 1E+999999999",
        "bigint, 1E+999999999",
        "int, 1E+999999999",
        "varint, -1E+999999999",
        "tinyint, 1E+20"
    })
    void aHugeExponentIsOutOfRangeBeforeItIsExpanded(String type, String value) {
        DataType cqlType = switch (type) {
            case "tinyint" -> DataTypes.TINYINT;
            case "int" -> DataTypes.INT;
            case "bigint" -> DataTypes.BIGINT;
            default -> DataTypes.VARINT;
        };
        long start = System.nanoTime();

        assertThatThrownBy(() -> toCql(cqlType, value))
                .isInstanceOf(CassandraConnectorException.class)
                .hasMessageStartingWith("'p' is outside the range of the CQL type " + type);
        assertThatThrownBy(() -> toCql(cqlType, new BigDecimal(value)))
                .isInstanceOf(CassandraConnectorException.class)
                .hasMessageStartingWith("'p' is outside the range of the CQL type " + type);
        assertThat(java.time.Duration.ofNanos(System.nanoTime() - start)).isLessThan(java.time.Duration.ofSeconds(2));
    }

    @Test
    void aTinyNegativeExponentIsNoWholeNumber() {
        for (DataType type : List.of(DataTypes.VARINT, DataTypes.BIGINT, DataTypes.INT)) {
            assertThatThrownBy(() -> toCql(type, "1E-999999999"))
                    .isInstanceOf(CassandraConnectorException.class)
                    .hasMessageStartingWith("'p' is not a whole number");
        }
    }

    @Test
    void varintsTakeUpToTheirDocumentedNumberOfDigits() {
        String limit = "9".repeat(CqlValues.MAX_VARINT_DIGITS);
        assertThat(toCql(DataTypes.VARINT, limit)).isEqualTo(new BigInteger(limit));
        assertThat(toCql(DataTypes.VARINT, "-" + limit)).isEqualTo(new BigInteger("-" + limit));
        assertThat(toCql(DataTypes.VARINT, "1E+999")).isEqualTo(BigInteger.TEN.pow(999));
        assertThat(toCql(DataTypes.VARINT, "1.000E+3")).isEqualTo(BigInteger.valueOf(1000));
        assertThat(toCql(DataTypes.VARINT, "0E+999999999")).isEqualTo(BigInteger.ZERO);
        assertThat(toCql(DataTypes.INT, new BigDecimal("1200E-2"))).isEqualTo(12);
        assertThatThrownBy(() -> toCql(DataTypes.VARINT, "1" + limit))
                .isInstanceOf(CassandraConnectorException.class)
                .hasMessage("'p' is outside the range of the CQL type varint (at most 1000 digits)");
        assertThatThrownBy(() -> toCql(DataTypes.VARINT, new BigInteger("1" + limit)))
                .hasMessage("'p' is outside the range of the CQL type varint (at most 1000 digits)");
        assertThatThrownBy(() -> toCql(DataTypes.VARINT, "1E+1000"))
                .hasMessage("'p' is outside the range of the CQL type varint (at most 1000 digits)");
    }

    @Test
    void aNullInACollectionFailsAndNamesItsPositionButANullTupleOrUdtComponentIsANull() {
        assertThatThrownBy(() -> toCql(DataTypes.listOf(DataTypes.INT), java.util.Arrays.asList(1, null)))
                .isExactlyInstanceOf(CassandraConnectorException.class)
                .hasMessage("'p[1]' is null; CQL collections cannot hold null");
        assertThatThrownBy(() -> toCql(DataTypes.listOf(DataTypes.INT), new Object[] {null}))
                .hasMessage("'p[0]' is null; CQL collections cannot hold null");
        assertThatThrownBy(() ->
                        toCql(DataTypes.setOf(DataTypes.TEXT), new LinkedHashSet<>(java.util.Arrays.asList("a", null))))
                .isExactlyInstanceOf(CassandraConnectorException.class)
                .hasMessage("'p[1]' is null; CQL collections cannot hold null");
        Map<Object, Object> nullKey = new java.util.LinkedHashMap<>();
        nullKey.put("a", 1);
        nullKey.put(null, 2);
        assertThatThrownBy(() -> toCql(DataTypes.mapOf(DataTypes.TEXT, DataTypes.INT), nullKey))
                .isExactlyInstanceOf(CassandraConnectorException.class)
                .hasMessage("'p{entry 1} key' is null; CQL collections cannot hold null");
        Map<Object, Object> nullValue = new java.util.LinkedHashMap<>();
        nullValue.put("a", null);
        assertThatThrownBy(() -> toCql(DataTypes.mapOf(DataTypes.TEXT, DataTypes.INT), nullValue))
                .isExactlyInstanceOf(CassandraConnectorException.class)
                .hasMessage("'p{entry 0} value' is null; CQL collections cannot hold null");
        // a list without nulls still converts, and a tuple component may be null
        assertThat(toCql(DataTypes.listOf(DataTypes.INT), List.of(1, 2))).isEqualTo(List.of(1, 2));
        com.datastax.oss.driver.api.core.data.TupleValue tuple = (com.datastax.oss.driver.api.core.data.TupleValue)
                toCql(DataTypes.tupleOf(DataTypes.INT, DataTypes.TEXT), java.util.Arrays.asList(1, null));
        assertThat(tuple.getString(1)).isNull();
    }

    @Test
    void decimalsAndFloatingPoint() {
        assertThat(toCql(DataTypes.DECIMAL, new BigDecimal("1.10"))).isEqualTo(new BigDecimal("1.10"));
        assertThat(toCql(DataTypes.DECIMAL, 1.1d)).isEqualTo(new BigDecimal("1.1"));
        assertThat(toCql(DataTypes.DECIMAL, "2.50")).isEqualTo(new BigDecimal("2.50"));
        assertThat(toCql(DataTypes.DOUBLE, 3)).isEqualTo(3.0d);
        assertThat(toCql(DataTypes.FLOAT, 1.5d)).isEqualTo(1.5f);
        assertThatThrownBy(() -> toCql(DataTypes.DECIMAL, Double.NaN)).isInstanceOf(CassandraConnectorException.class);
    }

    @Test
    void booleansUuidsAndTemporalValues() {
        UUID id = UUID.randomUUID();
        assertThat(toCql(DataTypes.BOOLEAN, "TRUE")).isEqualTo(true);
        assertThat(toCql(DataTypes.UUID, id.toString())).isEqualTo(id);
        assertThat(toCql(DataTypes.TIMEUUID, id)).isEqualTo(id);
        Instant instant = Instant.parse("2026-12-24T10:15:30Z");
        assertThat(toCql(DataTypes.TIMESTAMP, "2026-12-24T10:15:30Z")).isEqualTo(instant);
        assertThat(toCql(DataTypes.TIMESTAMP, Date.from(instant))).isEqualTo(instant);
        assertThat(toCql(DataTypes.TIMESTAMP, OffsetDateTime.of(2026, 12, 24, 11, 15, 30, 0, ZoneOffset.ofHours(1))))
                .isEqualTo(instant);
        assertThat(toCql(DataTypes.DATE, "2026-12-24")).isEqualTo(LocalDate.of(2026, 12, 24));
        assertThat(toCql(DataTypes.TIME, "10:15:30")).isEqualTo(LocalTime.of(10, 15, 30));
        assertThat(toCql(DataTypes.DURATION, "1h30m")).isEqualTo(CqlDuration.from("1h30m"));
    }

    @Test
    void aTimestampWithoutAZoneIsRefusedBecauseTheDefaultZoneWouldDecideItsMeaning() {
        assertThatThrownBy(() -> toCql(DataTypes.TIMESTAMP, "2026-12-24T10:15:30"))
                .isInstanceOf(CassandraConnectorException.class)
                .hasMessageContaining("not an ISO-8601 instant with a zone");
        assertThatThrownBy(() -> toCql(DataTypes.TIMESTAMP, java.time.LocalDateTime.of(2026, 12, 24, 10, 0)))
                .isInstanceOf(CassandraConnectorException.class)
                .hasMessageContaining("cannot be bound to the CQL type timestamp");
    }

    @Test
    void malformedTextValuesNameTheVariable() {
        assertThatThrownBy(() -> toCql(DataTypes.UUID, "not-a-uuid")).hasMessage("'p' is not a UUID");
        assertThatThrownBy(() -> toCql(DataTypes.DATE, "24.12.2026")).hasMessage("'p' is not an ISO-8601 date");
        assertThatThrownBy(() -> toCql(DataTypes.BOOLEAN, "yes"))
                .hasMessage("'p' is a java.lang.String, which cannot be bound to the CQL type boolean");
    }

    @Test
    void blobsAndInetAddresses() throws Exception {
        byte[] bytes = {1, 2, 3};
        assertThat(toCql(DataTypes.BLOB, bytes)).isEqualTo(ByteBuffer.wrap(bytes));
        assertThat(toCql(DataTypes.INET, "192.0.2.7")).isEqualTo(InetAddress.getByName("192.0.2.7"));
        assertThat(toCql(DataTypes.INET, "::1")).isEqualTo(InetAddress.getByName("::1"));
        assertThatThrownBy(() -> toCql(DataTypes.INET, "example.org"))
                .hasMessage("'p' must be an IP address, not a host name");
    }

    @ParameterizedTest(name = "float {0} -> {1}")
    @CsvSource({"0.1, 0.1", "16777216, 1.6777216E7", "-3.5, -3.5", "1e38, 1.0E38", "0, 0.0"})
    void floatsAcceptWhatTheTypeHoldsWithoutChangingIt(String given, float expected) {
        assertThat(toCql(DataTypes.FLOAT, new BigDecimal(given))).isEqualTo(expected);
        assertThat(toCql(DataTypes.FLOAT, given)).isEqualTo(expected);
    }

    @Test
    void floatsRefuseALossyOrOverflowingConversion() {
        // 2^24 + 1 is the first integer a float cannot hold; a double with more digits than a float keeps is rounded
        for (Object lossy :
                new Object[] {16_777_217L, 0.1234567890123, new BigDecimal("1e39"), "1e-50", 3.4028236e38}) {
            assertThatThrownBy(() -> toCql(DataTypes.FLOAT, lossy))
                    .isInstanceOf(CassandraConnectorException.class)
                    .hasMessageContaining("cannot be stored as the CQL type float without changing it");
        }
        // but a double that is a float's shortest form is the same number
        assertThat(toCql(DataTypes.FLOAT, 0.1)).isEqualTo(0.1f);
        assertThat(toCql(DataTypes.FLOAT, 2.5f)).isEqualTo(2.5f);
        // an exactly representable value passes, and a float widened to double carries digits the float does not
        // print, which is a different decimal number (the check does not depend on the JDK's Double.toString)
        assertThat(toCql(DataTypes.FLOAT, 0.5)).isEqualTo(0.5f);
        assertThat(toCql(DataTypes.FLOAT, 16_777_216L)).isEqualTo(16_777_216f);
        assertThatThrownBy(() -> toCql(DataTypes.FLOAT, (double) 0.1f))
                .isInstanceOf(CassandraConnectorException.class)
                .hasMessageContaining("cannot be stored as the CQL type float without changing it");
    }

    @Test
    void doublesRefuseAnOverflowAndMoreDigitsThanTheyHold() {
        assertThat(toCql(DataTypes.DOUBLE, "0.1")).isEqualTo(0.1);
        assertThat(toCql(DataTypes.DOUBLE, 9007199254740992L)).isEqualTo(9007199254740992.0);
        assertThat(toCql(DataTypes.DOUBLE, new BigDecimal("1.7976931348623157E308")))
                .isEqualTo(Double.MAX_VALUE);
        for (Object lossy : new Object[] {
            9007199254740993L, new BigDecimal("1e400"), new BigDecimal("-1e400"), "1e-400", "0.1234567890123456789"
        }) {
            assertThatThrownBy(() -> toCql(DataTypes.DOUBLE, lossy))
                    .isInstanceOf(CassandraConnectorException.class)
                    .hasMessageContaining("cannot be stored as the CQL type double without changing it");
        }
    }

    @Test
    void anInfiniteOrNotANumberFloatingPointValueIsPassedOnAndNumericTextThatIsNoNumberFails() {
        assertThat(toCql(DataTypes.DOUBLE, Double.POSITIVE_INFINITY)).isEqualTo(Double.POSITIVE_INFINITY);
        assertThat((Double) toCql(DataTypes.DOUBLE, Double.NaN)).isNaN();
        assertThat(toCql(DataTypes.FLOAT, Double.NEGATIVE_INFINITY)).isEqualTo(Float.NEGATIVE_INFINITY);
        assertThatThrownBy(() -> toCql(DataTypes.DOUBLE, "Infinity")).hasMessageContaining("is not a number");
    }

    @Test
    void collectionsConvertTheirElements() {
        assertThat(toCql(DataTypes.listOf(DataTypes.BIGINT), List.of(1, 2))).isEqualTo(List.of(1L, 2L));
        assertThat(toCql(DataTypes.setOf(DataTypes.UUID), List.of("00000000-0000-0000-0000-000000000001")))
                .isEqualTo(new LinkedHashSet<>(List.of(UUID.fromString("00000000-0000-0000-0000-000000000001"))));
        assertThat(toCql(DataTypes.mapOf(DataTypes.TEXT, DataTypes.INT), Map.of("a", 1L)))
                .isEqualTo(Map.of("a", 1));
        assertThatThrownBy(() -> toCql(DataTypes.listOf(DataTypes.TINYINT), List.of(1, 300)))
                .hasMessageContaining("'p[1]' is outside the range of the CQL type tinyint");
        assertThatThrownBy(() -> toCql(DataTypes.mapOf(DataTypes.TEXT, DataTypes.INT), Map.of("k", "x")))
                .hasMessageContaining("'p{entry 0}'");
        assertThatThrownBy(() -> toCql(DataTypes.listOf(DataTypes.INT), "not a list"))
                .hasMessageContaining("cannot be bound to the CQL type list<int>");
    }

    @Test
    void tuplesNeedExactlyTheirComponents() {
        var tuple = DataTypes.tupleOf(DataTypes.INT, DataTypes.TEXT);

        com.datastax.oss.driver.api.core.data.TupleValue value =
                (com.datastax.oss.driver.api.core.data.TupleValue) toCql(tuple, List.of(1, "a"));
        assertThat(value.getInt(0)).isEqualTo(1);
        assertThat(value.getString(1)).isEqualTo("a");
        assertThatThrownBy(() -> toCql(tuple, List.of(1)))
                .hasMessageContaining("must have 2 elements")
                .hasMessageContaining("but has 1");
    }

    @Test
    void outputValuesAreSerializablePlainTypes() throws Exception {
        assertThat(CqlValues.fromCql(ByteBuffer.wrap(new byte[] {4, 5}))).isEqualTo(new byte[] {4, 5});
        assertThat(CqlValues.fromCql(InetAddress.getByName("192.0.2.7"))).isEqualTo("192.0.2.7");
        assertThat(CqlValues.fromCql(CqlDuration.from("1h30m"))).isEqualTo("1h30m");
        assertThat(CqlValues.fromCql(List.of(ByteBuffer.wrap(new byte[] {1}))))
                .isInstanceOf(java.util.ArrayList.class)
                .satisfies(list -> assertThat(((List<?>) list).get(0)).isEqualTo(new byte[] {1}));
        assertThat(CqlValues.fromCql(Map.of("k", Instant.EPOCH))).isEqualTo(Map.of("k", Instant.EPOCH));
        assertThat(CqlValues.fromCql(5)).isEqualTo(5);
        assertThat(CqlValues.fromCql(null)).isNull();
    }
}
