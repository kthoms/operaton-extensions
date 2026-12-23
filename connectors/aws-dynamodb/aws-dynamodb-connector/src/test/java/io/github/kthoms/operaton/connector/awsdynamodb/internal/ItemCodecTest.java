/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awsdynamodb.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import io.github.kthoms.operaton.connector.awsdynamodb.DynamoDbConnectorException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

class ItemCodecTest {

    private static AttributeValue write(Object value) {
        return ItemCodec.toAttributeValue(value, "v", 0);
    }

    @Test
    void writesEveryTypeToItsDynamoDbType() {
        assertThat(write("text").s()).isEqualTo("text");
        assertThat(write(new StringBuilder("seq")).s()).isEqualTo("seq");
        assertThat(write(true).bool()).isTrue();
        assertThat(write(null).nul()).isTrue();
        assertThat(write(42).n()).isEqualTo("42");
        assertThat(write(42L).n()).isEqualTo("42");
        assertThat(write(2.5d).n()).isEqualTo("2.5");
        assertThat(write(1.5f).n()).isEqualTo("1.5");
        assertThat(write(new BigDecimal("1E+3")).n()).isEqualTo("1000");
        assertThat(write(new BigInteger("123456789012345678901234567890")).n())
                .isEqualTo("123456789012345678901234567890");
        assertThat(write(new byte[] {1, 2}).b().asByteArray()).containsExactly(1, 2);
        assertThat(write(Set.of("a")).ss()).containsExactly("a");
        assertThat(write(Set.of(1, 2)).ns()).containsExactlyInAnyOrder("1", "2");
        assertThat(write(List.of("a", 1)).l()).hasSize(2);
        assertThat(write(new Object[] {"a"}).l()).hasSize(1);
        assertThat(write(Map.of("k", "v")).m()).containsKey("k");
    }

    @Test
    void refusesWhatDynamoDbCannotStore() {
        assertThatThrownBy(() -> write(Double.NaN))
                .isInstanceOf(DynamoDbConnectorException.class)
                .hasMessageContaining("v is NaN");
        assertThatThrownBy(() -> write(Double.POSITIVE_INFINITY)).hasMessageContaining("Infinity");
        assertThatThrownBy(() -> write(Set.of())).hasMessageContaining("v is an empty set");
        assertThatThrownBy(() -> write(Set.of("a", 1))).hasMessageContaining("mixes types");
        assertThatThrownBy(() -> write(new Object()))
                .hasMessageContaining("java.lang.Object, which DynamoDB cannot store");
        Map<Object, Object> nullKey = new LinkedHashMap<>();
        nullKey.put(null, "x");
        assertThatThrownBy(() -> write(nullKey)).hasMessageContaining("null attribute name");
    }

    @ParameterizedTest(name = "{0} accepted: {1}")
    @CsvSource({
        "1E+125, true",
        "9.9999999999999999999999999999999999999E+125, true",
        "1E+126, false",
        "-1E+126, false",
        "1E-130, true",
        "1E-131, false",
        "0, true",
        "0E+999999999, true",
        "12345678901234567890123456789012345678, true",
        "123456789012345678901234567890123456789, false",
        "1E+999999999, false",
        "1E-999999999, false"
    })
    void numbersOutsideDynamoDbsRangeAreRefusedWithoutBuildingHugeStrings(String text, boolean accepted) {
        long start = System.nanoTime();
        if (accepted) {
            assertThat(write(new BigDecimal(text)).n()).isNotBlank();
        } else {
            assertThatThrownBy(() -> write(new BigDecimal(text)))
                    .isInstanceOf(DynamoDbConnectorException.class)
                    .hasMessageContaining("v is a number outside DynamoDB's range");
        }
        assertThat(System.nanoTime() - start).isLessThan(2_000_000_000L);
    }

    @Test
    void aHugeExponentInJsonTextOrABigIntegerFailsAsAConnectorException() {
        assertThatThrownBy(() -> write(Json.parse("{\"n\":1e999999999}", "p")))
                .isInstanceOf(DynamoDbConnectorException.class)
                .hasMessageContaining("outside DynamoDB's range");
        assertThatThrownBy(() -> write(BigInteger.TEN.pow(126))).hasMessageContaining("outside DynamoDB's range");
        assertThat(write(BigInteger.TEN.pow(125)).n()).hasSize(126);
    }

    @Test
    void theDepthIsBounded() {
        Object value = "leaf";
        for (int i = 0; i < 64; i++) {
            value = List.of(value);
        }
        assertThat(write(value)).isNotNull();
        assertThatThrownBy(() -> write(List.of(deep(64)))).hasMessageContaining("nested deeper than 64 levels");
    }

    private static Object deep(int levels) {
        Object value = "leaf";
        for (int i = 0; i < levels; i++) {
            value = List.of(value);
        }
        return value;
    }

    @Test
    void readsEveryTypeIntoPlainValues() {
        Map<String, AttributeValue> item = ItemCodec.toItem(
                Map.of(
                        "b",
                        true,
                        "a",
                        Map.of("z", 1, "y", List.of("x")),
                        "n",
                        new byte[] {(byte) 0xff},
                        "s",
                        Set.of("q", "p")),
                "item");

        Map<String, Object> read = ItemCodec.fromItem(item);

        assertThat(read.keySet()).containsExactly("a", "b", "n", "s");
        assertThat(read.get("a")).isEqualTo(Map.of("z", 1L, "y", List.of("x")));
        @SuppressWarnings("unchecked")
        Map<String, Object> nested = (Map<String, Object>) read.get("a");
        assertThat(nested.keySet()).containsExactly("y", "z");
        assertThat(read.get("n")).isEqualTo("/w==");
        assertThat(read.get("s")).isEqualTo(List.of("p", "q"));
        assertThat(ItemCodec.fromAttributeValue(
                        AttributeValue.builder().nul(true).build()))
                .isNull();
        assertThat(ItemCodec.fromAttributeValue(
                        AttributeValue.builder().ns("10", "9").build()))
                .isEqualTo(List.of(9L, 10L));
        assertThat(ItemCodec.fromAttributeValue(
                        AttributeValue.builder().l(new ArrayList<>()).build()))
                .isEqualTo(List.of());
    }

    @ParameterizedTest(name = "{0} reads as {2}")
    @CsvSource(
            delimiter = '|',
            value = {
                "0|java.lang.Long|0",
                "-7|java.lang.Long|-7",
                "9223372036854775807|java.lang.Long|9223372036854775807",
                "9223372036854775808|java.math.BigDecimal|9223372036854775808",
                "2.5|java.lang.Double|2.5",
                "1E+2|java.lang.Long|100",
                "0.1|java.lang.Double|0.1",
                "3.14159265358979323846264338327950288|java.math.BigDecimal|3.14159265358979323846264338327950288"
            })
    void numbersKeepTheirPrecision(String text, String type, String expected) {
        Object read =
                ItemCodec.fromAttributeValue(AttributeValue.builder().n(text).build());

        assertThat(read.getClass().getName()).isEqualTo(type);
        assertThat(new BigDecimal(read.toString())).isEqualByComparingTo(new BigDecimal(expected));
    }

    @ParameterizedTest(name = "{0} returned by DynamoDB is refused before it is expanded")
    @CsvSource({"1e500000000", "1e-500000000", "-1e500000000", "1E+126", "1E-131"})
    void aReturnedNumberOutsideDynamoDbsRangeIsRefusedWithoutExpandingIt(String text) {
        assertTimeoutPreemptively(Duration.ofSeconds(1), () -> {
            assertThatThrownBy(() -> ItemCodec.fromAttributeValue(
                            AttributeValue.builder().n(text).build()))
                    .isInstanceOf(DynamoDbConnectorException.class)
                    .hasMessageContaining("DynamoDB returned a number outside DynamoDB's range (at most 38 digits");
            assertThatThrownBy(() -> ItemCodec.fromAttributeValue(
                            AttributeValue.builder().ns("1", text).build()))
                    .isInstanceOf(DynamoDbConnectorException.class)
                    .hasMessageContaining("DynamoDB returned a number outside DynamoDB's range");
        });
    }

    @Test
    void returnedNumbersAtTheEdgesOfDynamoDbsRangeAreReadAndWrittenAsJson() {
        String largest = "9.9999999999999999999999999999999999999E+125";
        String smallest = "-1.2345678901234567890123456789012345678E-130";
        Object large =
                ItemCodec.fromAttributeValue(AttributeValue.builder().n(largest).build());
        Object small = ItemCodec.fromAttributeValue(
                AttributeValue.builder().n(smallest).build());
        Object set = ItemCodec.fromAttributeValue(
                AttributeValue.builder().ns(largest, smallest).build());

        assertThat(new BigDecimal(large.toString())).isEqualByComparingTo(largest);
        assertThat(new BigDecimal(small.toString())).isEqualByComparingTo(smallest);
        assertThat(Json.write(List.of(large, small)))
                .isEqualTo("[" + new BigDecimal(largest).toPlainString() + ","
                        + new BigDecimal(smallest).toPlainString() + "]");
        assertThat(Json.write(set))
                .isEqualTo("[" + new BigDecimal(smallest).toPlainString() + ","
                        + new BigDecimal(largest).toPlainString() + "]");
    }

    @Test
    void estimatesTheSizeOfAnItem() {
        Map<String, AttributeValue> item = ItemCodec.toItem(Map.of("id", "abc", "n", 12, "l", List.of("ab")), "item");

        // names 2 + 1 + 1, values 3 + 2 + (2 + 3)
        assertThat(ItemCodec.estimatedSize(item)).isEqualTo(2 + 3 + 1 + 2 + 1 + 5);
        assertThat(ItemCodec.estimatedSize(Map.of())).isZero();
    }
}
