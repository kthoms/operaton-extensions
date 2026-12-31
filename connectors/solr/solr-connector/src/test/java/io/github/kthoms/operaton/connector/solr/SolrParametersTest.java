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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The input conversions; nothing here talks to a server. */
class SolrParametersTest {

    @Test
    void requestParametersBecomeTextValues() {
        Map<String, Object> in = new LinkedHashMap<>();
        in.put("p_owner", "alice");
        in.put("p_limit", 5);
        in.put("p_flag", true);
        in.put("p_since", Instant.parse("2026-12-30T08:15:00Z"));
        in.put("p_kinds", List.of("invoice", "receipt"));

        assertThat(SolrParameters.requestParameters(in))
                .containsExactly(
                        Map.entry("p_owner", List.of("alice")),
                        Map.entry("p_limit", List.of("5")),
                        Map.entry("p_flag", List.of("true")),
                        Map.entry("p_since", List.of("2026-12-30T08:15:00Z")),
                        Map.entry("p_kinds", List.of("invoice", "receipt")));
        assertThat(SolrParameters.requestParameters(null)).isEmpty();
    }

    @Test
    void requestParametersAreCheckedWithoutEchoingTheirValues() {
        assertThatThrownBy(() -> SolrParameters.requestParameters(Map.of("p_owner", List.of())))
                .hasMessage("Parameter 'p_owner' is an empty list");
        Map<String, Object> withNull = new LinkedHashMap<>();
        withNull.put("p_owner", null);
        assertThatThrownBy(() -> SolrParameters.requestParameters(withNull))
                .hasMessage("The parameter 'p_owner' is null; give it a value");
        assertThatThrownBy(() -> SolrParameters.requestParameters(Map.of("q", "secret-value")))
                .hasMessageContaining("Parameter name 'q' is not allowed")
                .hasMessageNotContaining("secret-value");
    }

    /** The allow-list: only {@code p_} names pass, so no parameter that Solr interprets can ever be given. */
    @ParameterizedTest
    @ValueSource(strings = {"p_a", "p_checksum", "p_X1_y", "p_1", "p__"})
    void everyAllowedParameterNameIsAccepted(String name) {
        assertThat(SolrParameters.requestParameters(Map.of(name, "x"))).containsOnlyKeys(name);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                // what Solr interprets (the finding of the security review, and the usual ones)
                "rollback",
                "prepareCommit",
                "NOW",
                "TZ",
                "isShard",
                "ids",
                "fsv",
                "sow",
                "ps",
                "qs",
                "pf2",
                "pf3",
                "ps2",
                "ps3",
                "stopwords",
                "lowercaseOperators",
                "elevateIds",
                "excludeIds",
                "enableElevation",
                "forceElevation",
                "q",
                "fq",
                "fl",
                "sort",
                "start",
                "rows",
                "wt",
                "qt",
                "df",
                "defType",
                "shards",
                "collection",
                "commit",
                "softCommit",
                "commitWithin",
                "optimize",
                "overwrite",
                "json",
                "useParams",
                "_route_",
                "_version_",
                "stream.body",
                "update.chain",
                "facet.limit",
                "shards.preference",
                // not of the allowed shape
                "",
                "p",
                "p_",
                "P_x",
                "_p_x",
                "p-x",
                "p.x",
                "p_x y",
                "p_x$",
                "p_\u00e4",
                "1p_x",
                " p_x"
            })
    void everyOtherParameterNameIsRefused(String name) {
        assertThatThrownBy(() -> SolrParameters.requestParameters(Map.of(name, "x")))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageContaining("is not allowed: a name starts with 'p_'");
    }

    @Test
    void aParameterNameOverSixtyFourCharactersIsRefused() {
        assertThatThrownBy(() -> SolrParameters.requestParameters(Map.of("p_" + "x".repeat(63), "x")))
                .hasMessageContaining("is not allowed: a name starts with 'p_'");
    }

    @Test
    void theLongestParameterNameIsSixtyFourCharacters() {
        String longest = "p_" + "x".repeat(62);
        assertThat(longest).hasSize(64);
        assertThat(SolrParameters.requestParameters(Map.of(longest, "x"))).hasSize(1);
    }

    @Test
    void referencesMustBeGiven() {
        Map<String, List<String>> given = Map.of("p_owner", List.of("a"));
        SolrParameters.checkReferences("query", "{!term f=owner_s v=$p_owner}", given);
        SolrParameters.checkReferences("query", null, given);
        assertThatThrownBy(() -> SolrParameters.checkReferences("query", "{!terms f=k v=$p_kinds}", given))
                .hasMessage("'query' references $p_kinds but 'parameters' has no entry 'p_kinds'");
        // a reference to a parameter Solr reads itself is not a given value either
        assertThatThrownBy(() -> SolrParameters.checkReferences("query", "{!lucene v=$q}", given))
                .hasMessage("'query' references $q but 'parameters' has no entry 'q'");
    }

    @Test
    void returnedFieldsAreNamesAndNeverFunctionsOrLocalParameters() {
        assertThat(SolrParameters.returnedFields("fields", "id, title_s,score,*,[child],a:b_s,x.y-z"))
                .containsExactly("id", "title_s", "score", "*", "[child]", "a:b_s", "x.y-z");
        for (String hostile : List.of(
                "id,query({!lucene v='secret_s:*'})",
                "{!func}1",
                "id,[child limit=100]",
                "div(a,b)",
                "id;x",
                "a b",
                "$p_x",
                "'x'",
                "\"x\"")) {
            assertThatThrownBy(() -> SolrParameters.returnedFields("fields", hostile))
                    .as(hostile)
                    .hasMessage("'fields' must contain only field names (function queries and local parameters are"
                            + " not allowed)");
        }
    }

    @Test
    void facetFieldsAreFieldNamesOnly() {
        assertThat(SolrParameters.facetFields("facetFields", "status_s, kind_s"))
                .containsExactly("status_s", "kind_s");
        for (String hostile : List.of("{!ex=dt}status_s", "{!terms=a v=$p_x}f", "query({!lucene v='x'})", "a b", "*")) {
            assertThatThrownBy(() -> SolrParameters.facetFields("facetFields", hostile))
                    .as(hostile)
                    .hasMessageContaining("'facetFields' must contain only field names");
        }
    }

    @Test
    void sortIsFieldsWithADirectionAndNeverAFunction() {
        assertThat(SolrParameters.sort("sort", "received_dt desc, id ASC")).isEqualTo("received_dt desc, id ASC");
        assertThat(SolrParameters.sort("sort", "score desc")).isEqualTo("score desc");
        assertThat(SolrParameters.sort("sort", null)).isNull();
        for (String hostile : List.of(
                "query({!lucene v='secret_s:*'}) desc",
                "div(a,b) asc",
                "id",
                "id asc,",
                "id asc; x",
                "{!func}x desc",
                "id sideways",
                "$p_x asc")) {
            assertThatThrownBy(() -> SolrParameters.sort("sort", hostile))
                    .as(hostile)
                    .hasMessage("'sort' must be a comma separated list of '<field> asc|desc' (function queries and"
                            + " local parameters are not allowed)");
        }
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
