/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.solr.internal.DocumentValues;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The nesting limit of child documents, at its boundary; nothing here talks to a server. */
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
}
