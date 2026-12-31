/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The input conversions; nothing here talks to a server. */
class SolrParametersTest {

    @Test
    void requestParametersBecomeTextValues() {
        Map<String, Object> in = new LinkedHashMap<>();
        in.put("owner", "alice");
        in.put("limit", 5);
        in.put("flag", true);
        in.put("since", Instant.parse("2026-12-30T08:15:00Z"));
        in.put("kinds", List.of("invoice", "receipt"));

        assertThat(SolrParameters.requestParameters(in))
                .containsExactly(
                        Map.entry("owner", List.of("alice")),
                        Map.entry("limit", List.of("5")),
                        Map.entry("flag", List.of("true")),
                        Map.entry("since", List.of("2026-12-30T08:15:00Z")),
                        Map.entry("kinds", List.of("invoice", "receipt")));
        assertThat(SolrParameters.requestParameters(null)).isEmpty();
    }

    @Test
    void requestParametersAreCheckedWithoutEchoingTheirValues() {
        assertThatThrownBy(() -> SolrParameters.requestParameters(Map.of("owner", List.of())))
                .hasMessage("Parameter 'owner' is an empty list");
        Map<String, Object> withNull = new LinkedHashMap<>();
        withNull.put("owner", null);
        assertThatThrownBy(() -> SolrParameters.requestParameters(withNull))
                .hasMessage("The parameter 'owner' is null; give it a value");
        assertThatThrownBy(() -> SolrParameters.requestParameters(Map.of("1st", "x")))
                .hasMessageContaining("Parameter name '1st' is not allowed");
        assertThatThrownBy(() -> SolrParameters.requestParameters(Map.of("q", "secret-value")))
                .hasMessageContaining("Parameter name 'q' is a request parameter Solr interprets itself")
                .hasMessageNotContaining("secret-value");
    }

    @Test
    void everyReservedNameIsRefused() {
        for (String name : SolrParameters.RESERVED_PARAMETERS) {
            String expected = name.matches("[A-Za-z][A-Za-z0-9_]{0,63}")
                    ? "is a request parameter Solr interprets itself"
                    : "is not allowed";
            assertThatThrownBy(() -> SolrParameters.requestParameters(Map.of(name, "x")))
                    .as(name)
                    .hasMessageContaining(expected);
        }
    }

    @Test
    void referencesMustBeGiven() {
        Map<String, List<String>> given = Map.of("owner", List.of("a"));
        SolrParameters.checkReferences("query", "{!term f=owner_s v=$owner}", given);
        SolrParameters.checkReferences("query", null, given);
        assertThatThrownBy(() -> SolrParameters.checkReferences("query", "{!terms f=k v=$kinds}", given))
                .hasMessage("'query' references $kinds but 'parameters' has no entry 'kinds'");
    }

    @Test
    void numbersAndBooleans() {
        assertThat(SolrParameters.integer("rows", "7")).isEqualTo(7);
        assertThat(SolrParameters.integer("rows", 7L)).isEqualTo(7);
        assertThat(SolrParameters.integer("rows", new BigDecimal("7.0"))).isEqualTo(7);
        assertThat(SolrParameters.integer("rows", null)).isNull();
        assertThatThrownBy(() -> SolrParameters.integer("rows", 7.5))
                .hasMessage("'rows' must be a whole number, but is 7.5");
        assertThatThrownBy(() -> SolrParameters.integer("rows", "seven"))
                .hasMessage("'rows' must be a whole number, but is another text");
        assertThatThrownBy(() -> SolrParameters.integer("rows", 3_000_000_000L))
                .hasMessage("'rows' must be between 0 and 2147483647, but is 3000000000");
        assertThat(SolrParameters.longValue("version", -1)).isEqualTo(-1L);
        assertThat(SolrParameters.bool("allowEmpty", "TRUE", false)).isTrue();
        assertThat(SolrParameters.bool("allowEmpty", null, true)).isTrue();
        assertThatThrownBy(() -> SolrParameters.bool("allowEmpty", "yes", false))
                .hasMessage("'allowEmpty' must be true or false, but is another text");
    }

    @Test
    void namesAndTexts() {
        assertThat(SolrParameters.names("fields", "id, title_s ,score")).containsExactly("id", "title_s", "score");
        assertThat(SolrParameters.names("fields", List.of("id", "x"))).containsExactly("id", "x");
        assertThatThrownBy(() -> SolrParameters.names("fields", " , ")).hasMessageContaining("at least one field");
        assertThatThrownBy(() -> SolrParameters.names("fields", 5))
                .hasMessageContaining("comma separated text or a list");
        assertThat(SolrParameters.texts("filterQueries", "a:b")).containsExactly("a:b");
        assertThatThrownBy(() -> SolrParameters.texts("filterQueries", List.of("a:b", "")))
                .hasMessage("'filterQueries' must be a list of non-empty texts");
        assertThatThrownBy(() -> SolrParameters.texts("filterQueries", " ")).hasMessage("'filterQueries' is empty");
    }
}
