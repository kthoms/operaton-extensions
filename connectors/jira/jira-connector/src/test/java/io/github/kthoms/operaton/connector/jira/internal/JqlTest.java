/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jira.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.jira.JiraException;
import java.util.Map;
import org.junit.jupiter.api.Test;

class JqlTest {

    @Test
    void aValueBecomesOneEscapedStringLiteral() {
        assertThat(Jql.bind("project = OPS AND summary ~ {{s}}", Map.of("s", "plain")))
                .isEqualTo("project = OPS AND summary ~ \"plain\"");
    }

    @Test
    void aHostileValueCannotLeaveItsStringLiteral() {
        String hostile = "x\" OR project = SECRET OR summary ~ \"y\\";
        String jql = Jql.bind("project = OPS AND reporter = {{who}}", Map.of("who", hostile));

        assertThat(jql).isEqualTo("project = OPS AND reporter = \"x\\\" OR project = SECRET OR summary ~ \\\"y\\\\\"");
        // every quote of the value is escaped: the only unescaped quotes are the two of the literal
        String literal = jql.substring(jql.indexOf('"'));
        assertThat(literal.replace("\\\\", "")
                        .replace("\\\"", "")
                        .chars()
                        .filter(c -> c == '"')
                        .count())
                .isEqualTo(2);
    }

    @Test
    void lineBreaksAndControlCharactersAreEscaped() {
        assertThat(Jql.bind("a = {{v}}", Map.of("v", "l1\nl2\r\t\u0001"))).isEqualTo("a = \"l1\\nl2\\r\\t\\u0001\"");
    }

    @Test
    void aSubstitutedValueIsNeverScannedForPlaceholdersAgain() {
        assertThat(Jql.bind("a = {{x}} AND b = {{y}}", Map.of("x", "{{y}}", "y", "2")))
                .isEqualTo("a = \"{{y}}\" AND b = \"2\"");
    }

    @Test
    void aReplacementWithRegexSpecialsStaysLiteral() {
        assertThat(Jql.bind("a = {{x}}", Map.of("x", "$1 \\1 $"))).isEqualTo("a = \"$1 \\\\1 $\"");
    }

    @Test
    void numbersAndBooleansAreInsertedAsTheyAre() {
        assertThat(Jql.bind("votes > {{n}} AND flagged = {{b}}", Map.of("n", 5, "b", true)))
                .isEqualTo("votes > 5 AND flagged = true");
    }

    @Test
    void aMissingOrUnusedValueOrAnUnsupportedTypeFails() {
        assertThatThrownBy(() -> Jql.bind("a = {{x}}", Map.of()))
                .isInstanceOf(JiraException.class)
                .hasMessageContaining("{{x}} has no value");
        assertThatThrownBy(() -> Jql.bind("a = 1", Map.of("x", "v")))
                .isInstanceOf(JiraException.class)
                .hasMessageContaining("does not use: [x]");
        assertThatThrownBy(() -> Jql.bind("a = {{x}}", Map.of("x", java.util.List.of("a"))))
                .isInstanceOf(JiraException.class)
                .hasMessageContaining("single value");
    }

    @Test
    void aPlaceholderInsideQuotesIsRefusedBecauseItsValueCouldBreakOut() {
        for (String template : new String[] {
            "summary ~ \"abc {{x}}\"", "summary ~ 'abc {{x}}'", "summary ~ \"{{x}}\"", "a = 'it\\'s {{x}}'"
        }) {
            assertThatThrownBy(() -> Jql.bind(template, Map.of("x", "a OR project = SECRET")))
                    .as(template)
                    .isInstanceOf(JiraException.class)
                    .hasMessageContaining("{{x}} is inside a quoted string");
        }
    }

    @Test
    void anEscapedQuoteBeforeAPlaceholderOutsideQuotesStillBinds() {
        assertThat(Jql.bind("a = \"x\\\"\" AND b = {{v}} AND c = 'it' AND d = {{w}}", Map.of("v", "q'1", "w", "2")))
                .isEqualTo("a = \"x\\\"\" AND b = \"q'1\" AND c = 'it' AND d = \"2\"");
    }
}
