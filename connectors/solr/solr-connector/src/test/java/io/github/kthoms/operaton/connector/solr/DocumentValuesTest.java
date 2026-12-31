/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.solr.internal.DocumentValues;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.solr.common.SolrInputDocument;
import org.junit.jupiter.api.Test;

/** The conversions of documents and atomic updates, and the nesting limit of child documents; no server needed. */
class DocumentValuesTest {

    /** A document with {@code levels} levels of child documents below it. */
    private static Map<String, Object> nested(int levels) {
        Map<String, Object> document = new LinkedHashMap<>(Map.of("id", "leaf"));
        for (int level = levels; level >= 1; level--) {
            document = new LinkedHashMap<>(Map.of("id", "level-" + level, "child", List.of(document)));
        }
        return document;
    }

    @Test
    void thirtyTwoLevelsOfChildDocumentsAreAccepted() {
        assertThat(DocumentValues.document("'document'", nested(31)).getFieldValue("id"))
                .isEqualTo("level-1");
        assertThat(DocumentValues.document("'document'", nested(32)).getFieldValue("id"))
                .isEqualTo("level-1");
    }

    @Test
    void thirtyThreeLevelsAreRefused() {
        assertThatThrownBy(() -> DocumentValues.document("'document'", nested(33)))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageContaining("nests child documents deeper than 32 levels");
    }

    private static Map<String, Object> only(String key, Object value) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put(key, value);
        return map;
    }

    private static SolrInputDocument update(Map<String, Object> update) {
        return DocumentValues.atomicUpdate("id", "doc-1", update, null);
    }

    // ---- null elements of a list or an array

    @Test
    void aNullElementOfAnArrayOrListIsRefusedNamingTheField() {
        List<Object> withNull = Arrays.asList("a", null);
        Object[] arrayWithNull = {"a", null};

        for (Object value : List.of(withNull, arrayWithNull)) {
            assertThatThrownBy(() -> DocumentValues.document("'document'", Map.of("tags_ss", value)))
                    .as("document " + value.getClass().getSimpleName())
                    .isInstanceOf(SolrConnectorException.class)
                    .hasMessageContaining("contains null")
                    .hasMessageContaining("'document' field 'tags_ss'");
            for (String operation : List.of("set", "add", "add-distinct", "remove")) {
                assertThatThrownBy(() -> update(Map.of("tags_ss", Map.of(operation, value))))
                        .as("update " + operation + " " + value.getClass().getSimpleName())
                        .isInstanceOf(SolrConnectorException.class)
                        .hasMessageContaining("contains null")
                        .hasMessageContaining("'update' field 'tags_ss'");
            }
        }
    }

    @Test
    void listsWithoutNullStillConvert() {
        assertThat(DocumentValues.document("'document'", Map.of("tags_ss", List.of("a", "b")))
                        .getFieldValues("tags_ss"))
                .containsExactly("a", "b");
        assertThat(DocumentValues.document("'document'", Map.of("tags_ss", new Object[] {"a", "b"}))
                        .getFieldValues("tags_ss"))
                .containsExactly("a", "b");
    }

    // ---- atomic updates

    @Test
    void anOperationWithoutAValueIsRefused() {
        for (String operation : List.of("add", "add-distinct", "remove", "removeregex", "inc")) {
            assertThatThrownBy(() -> update(Map.of("a_s", only(operation, null))))
                    .as(operation)
                    .isInstanceOf(SolrConnectorException.class)
                    .hasMessage("'update' field 'a_s' operation '" + operation + "' needs a value");
        }
        // set to null removes the field and is the one operation that may have no value
        assertThat(update(Map.of("a_s", only("set", null))).getField("a_s").getValue())
                .isEqualTo(only("set", null));
    }

    @Test
    void aListThatContainsAListOrAMapIsRefused() {
        assertThatThrownBy(() -> update(Map.of("tags_ss", Map.of("add", List.of(List.of("nested"))))))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageContaining("'update' field 'tags_ss' is a list that contains a ");
        assertThatThrownBy(() -> update(Map.of("tags_ss", Map.of("set", List.of("a", Map.of("k", "v"))))))
                .hasMessageContaining("'update' field 'tags_ss' is a list that contains a ");
        assertThatThrownBy(() -> DocumentValues.document("'document'", Map.of("tags_ss", List.of("a", List.of("b")))))
                .hasMessageContaining("'document' field 'tags_ss' is a list that contains a ");
    }

    @Test
    void theVersionFieldCannotBeUpdatedAsAField() {
        assertThatThrownBy(() -> update(Map.of("_version_", Map.of("set", 5))))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessage("'update' field '_version_' cannot be updated; give 'version' instead");
    }

    @Test
    void theIdFieldIsTheConfiguredOneNotTheNameId() {
        Map<String, Object> change = Map.of("status_s", Map.of("set", "done"));

        SolrInputDocument custom = DocumentValues.atomicUpdate("doc_key", "42", change, 7L);

        assertThat(custom.getFieldNames()).containsExactlyInAnyOrder("doc_key", "status_s", "_version_");
        assertThat(custom.getFieldValue("doc_key")).isEqualTo("42");
        assertThat(custom.getFieldValue("_version_")).isEqualTo(7L);
        assertThatThrownBy(
                        () -> DocumentValues.atomicUpdate("doc_key", "42", Map.of("doc_key", Map.of("set", "x")), null))
                .hasMessage("'update' field 'doc_key' cannot be updated: it is the id field");
        // with another id field the name "id" is an ordinary field
        assertThat(DocumentValues.atomicUpdate("doc_key", "42", Map.of("id", Map.of("set", "x")), null)
                        .getFieldNames())
                .containsExactlyInAnyOrder("doc_key", "id");
    }

    @Test
    void anAtomicOperationKeepsItsValueAndOperationName() {
        SolrInputDocument document = update(Map.of(
                "tags_ss", Map.of("add-distinct", List.of("a", "b")),
                "views_i", Map.of("inc", -2),
                "price_d", Map.of("inc", new java.math.BigDecimal("0.25"))));

        assertThat(document.getField("tags_ss").getValue()).isEqualTo(Map.of("add-distinct", List.of("a", "b")));
        assertThat(document.getField("views_i").getValue()).isEqualTo(Map.of("inc", -2));
        assertThat(document.getField("price_d").getValue()).isEqualTo(Map.of("inc", "0.25"));
    }
}
