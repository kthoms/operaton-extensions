/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** Basic authentication against a real Solr whose security.json blocks unauthenticated requests. */
class SolrSecuredServerIT {

    private static Map<String, Object> run(
            Consumer<SolrConnectionProperties> credentials, SolrOperation operation, Map<String, Object> inputs) {
        SolrConnectionProperties p = new SolrConnectionProperties();
        p.setBaseUrl(SolrSupport.securedUrl());
        p.setCollection(SolrSupport.COLLECTION);
        p.setCommit(CommitPolicy.SOFT);
        credentials.accept(p);
        try (SolrClientRegistry registry = new SolrClientRegistry(Map.of("secured", p))) {
            return new SolrOperations(registry).execute(operation, inputs);
        }
    }

    @Test
    void theConfiguredCredentialsAuthenticateEveryCall() {
        String id = SolrSupport.uniquePrefix() + "1";
        Consumer<SolrConnectionProperties> valid = p -> {
            p.setUsername(SolrSupport.USER);
            p.setPassword(SolrSupport.PASSWORD);
        };

        assertThat(run(valid, SolrOperation.ADD, Map.of("document", Map.of("id", id))))
                .containsEntry("count", 1);
        assertThat(run(valid, SolrOperation.QUERY, Map.of("query", "id:" + id, "fields", "id")))
                .containsEntry("numFound", 1L);
        run(valid, SolrOperation.DELETE, Map.of("ids", id));
        assertThat(run(valid, SolrOperation.QUERY, Map.of("query", "id:" + id))).containsEntry("numFound", 0L);
    }

    @Test
    void aWrongPasswordFailsWith401AndTheMessageHoldsNoCredentials() {
        assertThatThrownBy(() -> run(
                        p -> {
                            p.setUsername(SolrSupport.USER);
                            p.setPassword("wrong-" + SolrSupport.PASSWORD);
                        },
                        SolrOperation.QUERY,
                        Map.of()))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageContaining(
                        "solr-query on collection 'documents' (connection 'secured') failed with HTTP 401")
                .hasMessageNotContaining(SolrSupport.PASSWORD)
                .satisfies(e ->
                        assertThat(((SolrConnectorException) e).getStatus()).isEqualTo(401));
    }

    @Test
    void noCredentialsFailWith401() {
        assertThatThrownBy(() -> run(p -> {}, SolrOperation.ADD, Map.of("document", Map.of("id", "x"))))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageContaining("solr-add on collection 'documents' (connection 'secured') failed with HTTP 401");
    }
}
