/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ldap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class LdapFiltersTest {

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "alice|alice",
                "a*b|a\\2ab",
                "(x)|\\28x\\29",
                "back\\slash|back\\5cslash",
                "*)(uid=*|\\2a\\29\\28uid=\\2a",
                "ünï|ünï"
            })
    void escapesEveryRfc4515SpecialCharacter(String raw, String escaped) {
        assertThat(LdapFilters.escape(raw)).isEqualTo(escaped);
    }

    @Test
    void escapesNul() {
        assertThat(LdapFilters.escape("a\u0000b")).isEqualTo("a\\00b");
    }

    @Test
    void bindEscapesValuesByDefault() {
        var filter = LdapFilters.bind("(&(objectClass=person)(uid={uid}))", Map.of("uid", "*)(uid=*"), true);

        assertThat(filter.toString()).isEqualTo("(&(objectClass=person)(uid=\\2a\\29\\28uid=\\2a))");
    }

    @Test
    void unescapedBindingInsertsTheValueVerbatim() {
        var filter = LdapFilters.bind("(uid={uid})", Map.of("uid", "a*"), false);

        assertThat(filter.toString()).isEqualTo("(uid=a*)");
    }

    @Test
    void aValueWithRegexReplacementCharactersIsInsertedLiterally() {
        var filter = LdapFilters.bind("(cn={cn})", Map.of("cn", "$1\\x"), true);

        assertThat(filter.toString()).isEqualTo("(cn=$1\\5cx)");
    }

    @Test
    void aPlaceholderWithoutValueFails() {
        assertThatThrownBy(() -> LdapFilters.bind("(uid={uid})", Map.of(), true))
                .isInstanceOf(LdapConnectorException.class)
                .hasMessageContaining("{uid}");
    }

    @Test
    void aNullValueFails() {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("uid", null);

        assertThatThrownBy(() -> LdapFilters.bind("(uid={uid})", parameters, true))
                .isInstanceOf(LdapConnectorException.class)
                .hasMessageContaining("null");
    }

    @Test
    void anInvalidTemplateFails() {
        assertThatThrownBy(() -> LdapFilters.bind("(uid={uid}", Map.of("uid", "x"), true))
                .isInstanceOf(LdapConnectorException.class)
                .hasMessageContaining("Invalid LDAP filter");
    }
}
