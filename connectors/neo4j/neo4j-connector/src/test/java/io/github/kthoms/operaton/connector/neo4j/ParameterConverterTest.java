/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.neo4j;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.neo4j.internal.ParameterConverter;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ParameterConverterTest {

    private static Map<String, Object> one(Object value) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("p", value);
        return map;
    }

    @Test
    void keepsExactlyTheTemporalTypesTheDriverHasAndRefusesTheOthers() {
        for (Object kept : new Object[] {
            LocalDate.of(2026, 1, 2),
            java.time.LocalTime.NOON,
            java.time.LocalDateTime.of(2026, 1, 2, 3, 4),
            java.time.OffsetTime.of(java.time.LocalTime.NOON, ZoneOffset.UTC),
            java.time.OffsetDateTime.of(2026, 1, 2, 3, 4, 5, 0, ZoneOffset.UTC),
            ZonedDateTime.of(2026, 1, 2, 3, 4, 5, 0, ZoneOffset.UTC)
        }) {
            assertThat(ParameterConverter.convert(one(kept))).containsEntry("p", kept);
            // and the driver really accepts it
            org.neo4j.driver.Values.value(kept);
        }
        for (Object refused :
                new Object[] {java.time.Year.of(2026), java.time.YearMonth.of(2026, 1), java.time.MonthDay.of(1, 2)}) {
            assertThatThrownBy(() -> ParameterConverter.convert(one(refused)))
                    .as(refused.getClass().getSimpleName())
                    .isInstanceOf(Neo4jConnectorException.class)
                    .hasMessageContaining("Parameter 'p'")
                    .hasMessageContaining(refused.getClass().getSimpleName());
        }
    }

    @Test
    void keepsTheTypesNeo4jHas() {
        LocalDate day = LocalDate.of(2026, 1, 2);
        byte[] bytes = {1, 2};
        Map<String, Object> converted = ParameterConverter.convert(
                Map.of("s", "x", "b", true, "i", 1, "l", 2L, "d", 1.5d, "date", day, "bytes", bytes));
        assertThat(converted)
                .containsEntry("s", "x")
                .containsEntry("b", true)
                .containsEntry("i", 1)
                .containsEntry("l", 2L)
                .containsEntry("d", 1.5d)
                .containsEntry("date", day)
                .containsEntry("bytes", bytes);
    }

    @Test
    void convertsWhatHasAFaithfulNeo4jType() {
        UUID id = UUID.randomUUID();
        Instant instant = Instant.parse("2026-03-04T05:06:07Z");
        Map<String, Object> converted = ParameterConverter.convert(
                Map.of("id", id, "instant", instant, "date", Date.from(instant), "big", BigInteger.TEN, "char", 'c'));
        assertThat(converted.get("id")).isEqualTo(id.toString());
        assertThat(converted.get("instant")).isEqualTo(ZonedDateTime.ofInstant(instant, ZoneOffset.UTC));
        assertThat(converted.get("date")).isEqualTo(ZonedDateTime.ofInstant(instant, ZoneOffset.UTC));
        assertThat(converted.get("big")).isEqualTo(10L);
        assertThat(converted.get("char")).isEqualTo("c");
    }

    @Test
    void convertsCollectionsArraysAndMapsRecursively() {
        Map<String, Object> converted = ParameterConverter.convert(one(Map.of(
                "list", List.of(UUID.fromString("00000000-0000-0000-0000-000000000001"), 2), "array", new Object[] {
                    "a", Instant.EPOCH
                })));
        @SuppressWarnings("unchecked")
        Map<String, Object> nested = (Map<String, Object>) converted.get("p");
        assertThat(nested.get("list")).isEqualTo(List.of("00000000-0000-0000-0000-000000000001", 2));
        assertThat(nested.get("array")).isEqualTo(List.of("a", ZonedDateTime.ofInstant(Instant.EPOCH, ZoneOffset.UTC)));
    }

    @Test
    void refusesWhatNeo4jCannotHoldWithoutLosingIt() {
        assertThatThrownBy(() -> ParameterConverter.convert(one(new BigDecimal("1.10"))))
                .isInstanceOf(Neo4jConnectorException.class)
                .hasMessageContaining("'p'")
                .hasMessageContaining("BigDecimal")
                .hasMessageNotContaining("1.10");
        assertThatThrownBy(() -> ParameterConverter.convert(one(BigInteger.TWO.pow(70))))
                .isInstanceOf(Neo4jConnectorException.class)
                .hasMessageContaining("too large");
        assertThatThrownBy(() -> ParameterConverter.convert(one(new Object())))
                .isInstanceOf(Neo4jConnectorException.class)
                .hasMessageContaining("java.lang.Object");
    }

    @Test
    void namesThePathOfTheFailingNestedValue() {
        assertThatThrownBy(() -> ParameterConverter.convert(one(Map.of("items", List.of("ok", new Object())))))
                .isInstanceOf(Neo4jConnectorException.class)
                .hasMessageContaining("'p.items[1]'");
    }

    @Test
    void boundsTheNesting() {
        Object value = "leaf";
        for (int i = 0; i < ParameterConverter.MAX_DEPTH + 1; i++) {
            value = List.of(value);
        }
        Object tooDeep = value;
        assertThatThrownBy(() -> ParameterConverter.convert(one(tooDeep)))
                .isInstanceOf(Neo4jConnectorException.class)
                .hasMessageContaining("nested deeper");
        Object fits = "leaf";
        for (int i = 0; i < ParameterConverter.MAX_DEPTH - 1; i++) {
            fits = List.of(fits);
        }
        assertThat(ParameterConverter.convert(one(fits))).containsKey("p");
    }

    @Test
    void keepsNull() {
        assertThat(ParameterConverter.convert(one(null))).containsEntry("p", null);
    }
}
