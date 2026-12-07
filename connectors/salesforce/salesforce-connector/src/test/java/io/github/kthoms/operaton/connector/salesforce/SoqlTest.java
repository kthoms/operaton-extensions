/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.salesforce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Binding of SOQL placeholders: escaping per the SOQL quoted string escape sequences, types, errors. */
class SoqlTest {

    private static String bind(String template, Object... keysAndValues) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            values.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return Soql.bind("query", template, values);
    }

    @Test
    void bindsTypedValuesAsSoqlLiterals() {
        assertThat(bind(
                        "SELECT Id FROM Lead WHERE Email = :email AND NumberOfEmployees > :size AND IsConverted = :converted"
                                + " AND AnnualRevenue >= :revenue AND CreatedDate > :since AND Birthdate__c = :day"
                                + " AND OwnerId = :owner",
                        "email",
                        "ada@example.com",
                        "size",
                        50,
                        "converted",
                        false,
                        "revenue",
                        new BigDecimal("1.5E+6"),
                        "since",
                        Date.from(Instant.parse("2026-01-15T10:00:00.789Z")),
                        "day",
                        LocalDate.of(1815, 12, 10),
                        "owner",
                        null))
                .isEqualTo("SELECT Id FROM Lead WHERE Email = 'ada@example.com' AND NumberOfEmployees > 50"
                        + " AND IsConverted = false AND AnnualRevenue >= 1500000 AND CreatedDate > 2026-01-15T10:00:00Z"
                        + " AND Birthdate__c = 1815-12-10 AND OwnerId = null");
    }

    @Test
    void offsetDateTimesAreNormalisedToUtc() {
        assertThat(bind("x > :t", "t", OffsetDateTime.of(2026, 1, 15, 12, 0, 0, 0, ZoneOffset.ofHours(2))))
                .isEqualTo("x > 2026-01-15T10:00:00Z");
        assertThat(bind("x = :d", "d", 2.5d)).isEqualTo("x = 2.5");
        assertThat(bind("x = :d", "d", 1e20d)).isEqualTo("x = 100000000000000000000");
    }

    @Test
    void aBigDecimalThatWouldExpandToGigabytesIsRefusedAndTheLimitIsExact() {
        assertThatThrownBy(() -> bind("x = :d", "d", new BigDecimal("1e999999999")))
                .isInstanceOf(SalesforceException.class)
                .hasMessageContaining("expands to more than 1000 digits");
        assertThatThrownBy(() -> bind("x = :d", "d", new BigDecimal("1e-999999999")))
                .hasMessageContaining("expands to more than 1000 digits");
        assertThatThrownBy(() -> bind("x = :d", "d", new BigDecimal("1e1000")))
                .hasMessageContaining("expands to more than 1000 digits");
        assertThat(bind("x = :d", "d", new BigDecimal("1e999"))).hasSize("x = ".length() + 1000);
        assertThat(bind("x = :d", "d", new BigDecimal("12345678901234567.8"))).isEqualTo("x = 12345678901234567.8");
        // a double is at most about 330 characters wide
        assertThat(bind("x = :d", "d", Double.MIN_VALUE)).startsWith("x = 0.000");
    }

    @Test
    void listsBecomeInLists() {
        assertThat(bind("SELECT Id FROM Lead WHERE Status IN :states", "states", List.of("Open", "It's new")))
                .isEqualTo("SELECT Id FROM Lead WHERE Status IN ('Open', 'It\\'s new')");
        assertThat(bind("x IN :n", "n", new Object[] {1, 2})).isEqualTo("x IN (1, 2)");
    }

    /** Values that try to leave their string literal stay inside it: the class of SOQL injection. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "' OR Name != '",
                "x\\' OR Id != null OR Name = \\'",
                "\\",
                "a\\' LIMIT 1",
                "\" OR \"\"=\"",
                "line\nbreak\r\t\b\f",
                ":other",
                "%' OR Name LIKE '%"
            })
    void aStringValueCannotEndItsLiteral(String hostile) {
        String soql = bind("SELECT Id FROM Contact WHERE Email = :email AND IsDeleted = false", "email", hostile);

        String literal = soql.substring(
                "SELECT Id FROM Contact WHERE Email = ".length(), soql.length() - " AND IsDeleted = false".length());
        assertThat(literal).startsWith("'").endsWith("'");
        assertThat(unquote(literal)).isEqualTo(hostile);
    }

    /** Reads a SOQL string literal back with the documented escape sequences. */
    private static String unquote(String literal) {
        StringBuilder out = new StringBuilder();
        for (int i = 1; i < literal.length() - 1; i++) {
            char c = literal.charAt(i);
            if (c == '\'') {
                throw new AssertionError("unescaped quote inside the literal at " + i + ": " + literal);
            }
            if (c != '\\') {
                out.append(c);
                continue;
            }
            char e = literal.charAt(++i);
            out.append(
                    switch (e) {
                        case 'n' -> '\n';
                        case 'r' -> '\r';
                        case 't' -> '\t';
                        case 'b' -> '\b';
                        case 'f' -> '\f';
                        case '\'', '"', '\\' -> e;
                        default -> throw new AssertionError("unknown escape \\" + e);
                    });
        }
        return out.toString();
    }

    @Test
    void placeholdersInsideTemplateLiteralsAndDateLiteralsAreLeftAlone() {
        assertThat(bind(
                        "SELECT Id FROM Case WHERE Subject = 'Re: :x' AND CreatedDate = LAST_N_DAYS:30 AND Origin = :origin",
                        "origin",
                        "Web"))
                .isEqualTo(
                        "SELECT Id FROM Case WHERE Subject = 'Re: :x' AND CreatedDate = LAST_N_DAYS:30 AND Origin = 'Web'");
        assertThat(bind("SELECT Id FROM Case WHERE Subject = 'it\\'s :x' AND Id = :id", "id", "500"))
                .isEqualTo("SELECT Id FROM Case WHERE Subject = 'it\\'s :x' AND Id = '500'");
    }

    @Test
    void failsLoudlyOnMissingUnusedAndUnsupportedValuesWithoutEchoingThem() {
        assertThatThrownBy(() -> bind("SELECT Id FROM Lead WHERE Email = :email"))
                .hasMessageContaining("placeholder ':email' has no value");
        assertThatThrownBy(() -> bind("SELECT Id FROM Lead", "email", "secret-value@example.com"))
                .hasMessageContaining("'email'")
                .hasMessageNotContaining("secret-value");
        assertThatThrownBy(() -> bind("SELECT Id FROM Lead WHERE Name = 'open", "x", 1))
                .hasMessageContaining("unterminated string literal");
        assertThatThrownBy(() -> bind("x = :v", "v", Map.of("a", 1))).hasMessageContaining("no SOQL literal");
        assertThatThrownBy(() -> bind("x = :v", "v", LocalDateTime.of(2026, 1, 1, 0, 0)))
                .hasMessageContaining("no SOQL literal");
        assertThatThrownBy(() -> bind("x IN :v", "v", List.of())).hasMessageContaining("empty list");
        assertThatThrownBy(() -> bind("x IN :v", "v", List.of(List.of("a")))).hasMessageContaining("no SOQL literal");
        assertThatThrownBy(() -> bind("x IN :v", "v", Set.of(Double.NaN))).hasMessageContaining("not a finite number");
        assertThatThrownBy(() -> bind("x = :v", "v", "bell\u0007")).hasMessageContaining("control character");
    }
}
