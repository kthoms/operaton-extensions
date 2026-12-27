/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.odata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Binding of values into {@code $filter} templates and key predicates: every value becomes a
 * literal of its type, a string value cannot end its literal, and the whole text is percent-encoded
 * so it cannot leave its query option or path segment.
 */
class LiteralsTest {

    private static String bind(String template, Map<String, Object> parameters) {
        return Literals.bind("odata query", template, parameters);
    }

    private static Map<String, Object> map(Object... keysAndValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }

    // --- strings and injection ----------------------------------------------------------------

    @Test
    void aStringIsQuotedAndItsQuotesAreDoubled() {
        assertThat(bind("Name eq @name", map("name", "O'Brien"))).isEqualTo("Name eq 'O''Brien'");
        assertThat(bind("Name eq @name", map("name", ""))).isEqualTo("Name eq ''");
        assertThat(bind("Name eq @name", map("name", "'"))).isEqualTo("Name eq ''''");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "' or 1 eq 1 or Name eq '",
                "x' or Status ne 'Open",
                "'); delete from Orders; --",
                "')/Other('1",
                "'' or ''=''",
                "a'b'c",
                "\\' or true or '",
                "%27 or true",
                "x' and (1 eq 1"
            })
    void aMaliciousStringStaysInsideItsLiteral(String value) {
        String filter = bind("Status eq 'Open' and Name eq @name and Amount gt @min", map("name", value, "min", 10));

        // read the result as the OData grammar does: string literals end at a quote that is not doubled
        assertThat(outsideStrings(filter)).isEqualTo("Status eq  and Name eq  and Amount gt 10");
        assertThat(filter).startsWith("Status eq 'Open' and Name eq '").endsWith("' and Amount gt 10");
    }

    /** The filter with every string literal removed; a literal ends at a single quote that is not followed by another. */
    private static String outsideStrings(String filter) {
        StringBuilder out = new StringBuilder();
        boolean in = false;
        for (int i = 0; i < filter.length(); i++) {
            char c = filter.charAt(i);
            if (c == '\'') {
                if (in && i + 1 < filter.length() && filter.charAt(i + 1) == '\'') {
                    i++;
                } else {
                    in = !in;
                }
            } else if (!in) {
                out.append(c);
            }
        }
        assertThat(in).as("the filter has an unterminated literal").isFalse();
        return out.toString();
    }

    @Test
    void theEncodedFilterHasNoCharacterThatCouldLeaveItsQueryOption() {
        String filter = bind("Name eq @name", map("name", "a&$top=1&$select=Secret#frag?x=y /z"));

        String encoded = Literals.encodeValue(filter);

        assertThat(encoded).matches("[A-Za-z0-9\\-._~%]*");
        assertThat(encoded).doesNotContain("&", "#", "?", "/", " ", "'", "$", "=");
    }

    @Test
    void aPlaceholderInsideAStringLiteralOfTheTemplateIsLeftAlone() {
        assertThat(bind("Email eq 'ada@example.com' and Name eq @name", map("name", "Ada")))
                .isEqualTo("Email eq 'ada@example.com' and Name eq 'Ada'");
        assertThat(bind("Name eq 'it''s @name' and Id eq @id", map("id", 7)))
                .isEqualTo("Name eq 'it''s @name' and Id eq 7");
    }

    @Test
    void anUnboundPlaceholderAnUnusedParameterAndAnOpenLiteralFailWithoutEchoingValues() {
        assertThatThrownBy(() -> bind("Name eq @name", map()))
                .isInstanceOf(ODataException.class)
                .hasMessageContaining("'@name' has no value");
        assertThatThrownBy(() -> bind("Name eq 'x'", map("secret", "VALUE-MARKER")))
                .isInstanceOf(ODataException.class)
                .hasMessageContaining("'secret'")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("VALUE-MARKER"));
        assertThatThrownBy(() -> bind("Name eq 'x", map())).hasMessageContaining("unterminated");
    }

    @Test
    void textThatCannotBeEncodedAsUtf8IsRefused() {
        assertThatThrownBy(() -> bind("Name eq @name", map("name", "a\ud800b")))
                .isInstanceOf(ODataException.class)
                .hasMessageContaining("UTF-8");
    }

    // --- other types --------------------------------------------------------------------------

    @Test
    void valuesAreRenderedByTheirJavaType() {
        assertThat(bind("A eq @v", map("v", 42))).isEqualTo("A eq 42");
        assertThat(bind("A eq @v", map("v", -7L))).isEqualTo("A eq -7");
        assertThat(bind("A eq @v", map("v", new BigInteger("123456789012345678901234567890"))))
                .isEqualTo("A eq 123456789012345678901234567890");
        assertThat(bind("A eq @v", map("v", new BigDecimal("12.50")))).isEqualTo("A eq 12.50");
        assertThat(bind("A eq @v", map("v", new BigDecimal("1E+3")))).isEqualTo("A eq 1000");
        assertThat(bind("A eq @v", map("v", 0.5d))).isEqualTo("A eq 0.5");
        assertThat(bind("A eq @v", map("v", true))).isEqualTo("A eq true");
        assertThat(bind("A eq @v", map("v", null))).isEqualTo("A eq null");
        assertThat(bind("A eq @v", map("v", LocalDate.of(2026, 1, 15)))).isEqualTo("A eq 2026-01-15");
        assertThat(bind("A eq @v", map("v", Instant.parse("2026-01-15T10:00:00Z"))))
                .isEqualTo("A eq 2026-01-15T10:00:00Z");
        assertThat(bind("A eq @v", map("v", Date.from(Instant.parse("2026-01-15T10:00:00.250Z")))))
                .isEqualTo("A eq 2026-01-15T10:00:00.250Z");
        assertThat(bind("A eq @v", map("v", OffsetDateTime.of(2026, 1, 15, 12, 0, 0, 0, ZoneOffset.ofHours(2)))))
                .isEqualTo("A eq 2026-01-15T10:00:00Z");
        assertThat(bind("A eq @v", map("v", UUID.fromString("7b5f1c0e-1d3a-4c53-8d0a-0c5b2f8a9e11"))))
                .isEqualTo("A eq 7b5f1c0e-1d3a-4c53-8d0a-0c5b2f8a9e11");
        assertThat(bind("A eq @v", map("v", Duration.ofHours(1)))).isEqualTo("A eq duration'PT1H'");
    }

    @Test
    void anIntegerThatWouldExpandPastTheLimitIsRefusedWithoutExpandingIt() {
        for (String text : List.of("1e500000000", "-1e500000000")) {
            org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(
                    Duration.ofSeconds(1),
                    () -> assertThatThrownBy(() -> bind("N eq @n:int", map("n", new BigDecimal(text))))
                            .as(text)
                            .isInstanceOf(ODataException.class)
                            .hasMessageContaining("the value of")
                            .hasMessageContaining("1000 digits")
                            .hasMessageNotContaining("500000000"));
        }
    }

    @Test
    void anIntegerOfExactlyTheLimitIsEncodedExactly() {
        assertThat(bind("N eq @n:int", map("n", new BigDecimal("1E+999")))).isEqualTo("N eq 1" + "0".repeat(999));
    }

    @Test
    void notANumberAndInfinityAreRefused() {
        assertThatThrownBy(() -> bind("A eq @v", map("v", Double.NaN))).hasMessageContaining("not a finite number");
        assertThatThrownBy(() -> bind("A eq @v", map("v", Double.POSITIVE_INFINITY)))
                .hasMessageContaining("not a finite number");
    }

    @Test
    void aValueWithoutALiteralIsRefusedWithItsTypeNotItsContent() {
        assertThatThrownBy(() -> bind("A eq @v", map("v", new Object())))
                .isInstanceOf(ODataException.class)
                .hasMessageContaining("no OData literal (type Object)");
        assertThatThrownBy(() -> bind("A eq @v", map("v", Map.of("x", "VALUE-MARKER"))))
                .hasMessageContaining("type")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("VALUE-MARKER"));
    }

    @Test
    void aListBecomesAnInListAndAnEmptyListIsRefused() {
        assertThat(bind("Status in @v", map("v", List.of("Open", "O'Neil")))).isEqualTo("Status in ('Open','O''Neil')");
        assertThat(bind("Id in @v", map("v", new Object[] {1, 2}))).isEqualTo("Id in (1,2)");
        assertThatThrownBy(() -> bind("Id in @v", map("v", List.of()))).hasMessageContaining("empty list");
    }

    // --- explicit types -----------------------------------------------------------------------

    @Test
    void aTypedPlaceholderConvertsTextStrictly() {
        assertThat(bind("Id eq @id:guid", map("id", "7B5F1C0E-1d3a-4c53-8d0a-0c5b2f8a9e11")))
                .isEqualTo("Id eq 7B5F1C0E-1d3a-4c53-8d0a-0c5b2f8a9e11");
        assertThat(bind("N eq @n:int", map("n", "0042"))).isEqualTo("N eq 42");
        assertThat(bind("N eq @n:int", map("n", 7.0d))).isEqualTo("N eq 7");
        assertThat(bind("P eq @p:decimal", map("p", "19.90"))).isEqualTo("P eq 19.90");
        assertThat(bind("B eq @b:boolean", map("b", "TRUE"))).isEqualTo("B eq true");
        assertThat(bind("D eq @d:date", map("d", "2026-01-15"))).isEqualTo("D eq 2026-01-15");
        assertThat(bind("D eq @d:datetime", map("d", "2026-01-15T12:00:00+02:00")))
                .isEqualTo("D eq 2026-01-15T10:00:00Z");
        assertThat(bind("S eq @s:string", map("s", 42))).isEqualTo("S eq '42'");
        assertThat(bind("S eq @s:string", map("s", "it's"))).isEqualTo("S eq 'it''s'");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "x:int",
                "1 or true:int",
                "1.5:int",
                "-:int",
                "':int",
                ":int",
                "99999999999999999999999999999999999999999:int",
                "x:guid",
                "7b5f1c0e-1d3a-4c53-8d0a-0c5b2f8a9e11 or true:guid",
                "'7b5f1c0e-1d3a-4c53-8d0a-0c5b2f8a9e11':guid",
                "1e3:decimal",
                "x:decimal",
                "yes:boolean",
                "2026-13-45:date",
                "tomorrow:date",
                "2026-01-15:datetime",
                "x:datetime"
            })
    void aTypedPlaceholderRefusesTextThatIsNotOfThatType(String valueAndType) {
        int colon = valueAndType.lastIndexOf(':');
        String value = valueAndType.substring(0, colon);
        String type = valueAndType.substring(colon + 1);

        assertThatThrownBy(() -> bind("X eq @v:" + type, map("v", value)))
                .isInstanceOf(ODataException.class)
                .hasMessageContaining("is not a valid " + type)
                .satisfies(e -> {
                    if (value.length() > 3) {
                        assertThat(e.getMessage()).doesNotContain(value);
                    }
                });
    }

    @Test
    void aColonThatIsNotATypeStaysInTheFilter() {
        assertThat(bind("A eq @v:other", map("v", 1))).isEqualTo("A eq 1:other");
        assertThat(bind("A eq @v:integer", map("v", 1))).isEqualTo("A eq 1:integer");
    }

    @Test
    void anUnknownKeyTypeIsRefused() {
        assertThatThrownBy(() -> Literals.Type.byId("odata read", "'keyType'", "money"))
                .hasMessageContaining("valid types");
    }

    // --- key predicates -----------------------------------------------------------------------

    @Test
    void aKeyIsRenderedByItsTypeAndEncodedForThePath() {
        assertThat(Literals.keyPredicate("read", 42, null)).isEqualTo("(42)");
        assertThat(Literals.keyPredicate("read", "ALFKI", null)).isEqualTo("('ALFKI')");
        assertThat(Literals.keyPredicate("read", "42", Literals.Type.INT)).isEqualTo("(42)");
        assertThat(Literals.keyPredicate("read", UUID.fromString("7b5f1c0e-1d3a-4c53-8d0a-0c5b2f8a9e11"), null))
                .isEqualTo("(7b5f1c0e-1d3a-4c53-8d0a-0c5b2f8a9e11)");
        assertThat(Literals.keyPredicate("read", "7b5f1c0e-1d3a-4c53-8d0a-0c5b2f8a9e11", Literals.Type.GUID))
                .isEqualTo("(7b5f1c0e-1d3a-4c53-8d0a-0c5b2f8a9e11)");
        assertThat(Literals.keyPredicate("read", map("OrderID", 1, "Line", "A 1"), null))
                .isEqualTo("(OrderID=1,Line='A%201')");
    }

    @Test
    void aKeyValueCannotAddPathSegmentsKeysOrQueries() {
        assertThat(Literals.keyPredicate("read", "a/b", null)).isEqualTo("('a%2Fb')");
        assertThat(Literals.keyPredicate("read", "x')/Orders('1", null)).isEqualTo("('x''%29%2FOrders%28''1')");
        assertThat(Literals.keyPredicate("read", "a?b#c", null)).isEqualTo("('a%3Fb%23c')");
        assertThat(Literals.keyPredicate("read", "O'Brien", null)).isEqualTo("('O''Brien')");
        assertThat(Literals.keyPredicate("read", "..", null)).isEqualTo("('..')");
        assertThat(Literals.keyPredicate("read", map("A", "1,B=2"), null)).isEqualTo("(A='1%2CB%3D2')");
    }

    @Test
    void invalidKeysAreRefused() {
        assertThatThrownBy(() -> Literals.keyPredicate("read", null, null)).hasMessageContaining("'key' is required");
        assertThatThrownBy(() -> Literals.keyPredicate("read", " ", null)).hasMessageContaining("blank");
        assertThatThrownBy(() -> Literals.keyPredicate("read", List.of(1, 2), null))
                .hasMessageContaining("single value or a map");
        assertThatThrownBy(() -> Literals.keyPredicate("read", map(), null)).hasMessageContaining("empty map");
        assertThatThrownBy(() -> Literals.keyPredicate("read", map("A)/x", 1), null))
                .hasMessageContaining("identifiers");
        assertThatThrownBy(() -> Literals.keyPredicate("read", map("A", null), null))
                .hasMessageContaining("is null");
        assertThatThrownBy(() -> Literals.keyPredicate("read", map("A", 1), Literals.Type.INT))
                .hasMessageContaining("simple key only");
        assertThatThrownBy(() -> Literals.keyPredicate("read", "x", Literals.Type.INT))
                .hasMessageContaining("is not a valid int");
    }

    @Test
    void percentEncodingKeepsOnlyUnreservedCharacters() {
        assertThat(Literals.encodeValue("a b+c/é'(),;=")).isEqualTo("a%20b%2Bc%2F%C3%A9%27%28%29%2C%3B%3D");
        assertThat(Literals.encodeValue("AZaz09-._~")).isEqualTo("AZaz09-._~");
        assertThat(Literals.encodeKeyLiteral("'a b'")).isEqualTo("'a%20b'");
    }
}
