/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.confluence.ConfluenceException;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CqlTest {

    @Test
    void aValueBecomesOneEscapedStringLiteral() {
        assertThat(Cql.bind("space = DOC AND title ~ {{s}}", Map.of("s", "plain")))
                .isEqualTo("space = DOC AND title ~ \"plain\"");
    }

    @Test
    void aHostileValueCannotLeaveItsStringLiteral() {
        String hostile = "x\" OR space = SECRET OR title ~ \"y\\";
        String cql = Cql.bind("space = DOC AND creator = {{who}}", Map.of("who", hostile));

        assertThat(cql).isEqualTo("space = DOC AND creator = \"x\\\" OR space = SECRET OR title ~ \\\"y\\\\\"");
        // every quote of the value is escaped: the only unescaped quotes are the two of the literal
        String literal = cql.substring(cql.indexOf('"'));
        assertThat(literal.replace("\\\\", "")
                        .replace("\\\"", "")
                        .chars()
                        .filter(c -> c == '"')
                        .count())
                .isEqualTo(2);
    }

    @Test
    void lineBreaksAndControlCharactersAreEscaped() {
        assertThat(Cql.bind("a = {{v}}", Map.of("v", "l1\nl2\r\t\u0001"))).isEqualTo("a = \"l1\\nl2\\r\\t\\u0001\"");
    }

    @Test
    void aSubstitutedValueIsNeverScannedForPlaceholdersAgain() {
        assertThat(Cql.bind("a = {{x}} AND b = {{y}}", Map.of("x", "{{y}}", "y", "2")))
                .isEqualTo("a = \"{{y}}\" AND b = \"2\"");
    }

    @Test
    void aReplacementWithRegexSpecialsStaysLiteral() {
        assertThat(Cql.bind("a = {{x}}", Map.of("x", "$1 \\1 $"))).isEqualTo("a = \"$1 \\\\1 $\"");
    }

    @Test
    void numbersAndBooleansAreInsertedAsTheyAre() {
        assertThat(Cql.bind("votes > {{n}} AND flagged = {{b}}", Map.of("n", 5, "b", true)))
                .isEqualTo("votes > 5 AND flagged = true");
    }

    @Test
    void aMissingOrUnusedValueOrAnUnsupportedTypeFails() {
        assertThatThrownBy(() -> Cql.bind("a = {{x}}", Map.of()))
                .isInstanceOf(ConfluenceException.class)
                .hasMessageContaining("{{x}} has no value");
        assertThatThrownBy(() -> Cql.bind("a = 1", Map.of("x", "v")))
                .isInstanceOf(ConfluenceException.class)
                .hasMessageContaining("does not use: [x]");
        assertThatThrownBy(() -> Cql.bind("a = {{x}}", Map.of("x", java.util.List.of("a"))))
                .isInstanceOf(ConfluenceException.class)
                .hasMessageContaining("single value");
    }

    @Test
    void aPlaceholderInsideQuotesIsRefusedBecauseItsValueCouldBreakOut() {
        for (String template :
                new String[] {"title ~ \"abc {{x}}\"", "title ~ 'abc {{x}}'", "title ~ \"{{x}}\"", "a = 'it\\'s {{x}}'"
                }) {
            assertThatThrownBy(() -> Cql.bind(template, Map.of("x", "a OR space = SECRET")))
                    .as(template)
                    .isInstanceOf(ConfluenceException.class)
                    .hasMessageContaining("{{x}} is inside a quoted string");
        }
    }

    @Test
    void anEscapedQuoteBeforeAPlaceholderOutsideQuotesStillBinds() {
        assertThat(Cql.bind("a = \"x\\\"\" AND b = {{v}} AND c = 'it' AND d = {{w}}", Map.of("v", "q'1", "w", "2")))
                .isEqualTo("a = \"x\\\"\" AND b = \"q'1\" AND c = 'it' AND d = \"2\"");
    }
}
