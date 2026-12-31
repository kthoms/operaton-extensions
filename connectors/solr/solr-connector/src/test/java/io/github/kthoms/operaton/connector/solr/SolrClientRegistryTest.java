/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Choosing a connection by name; nothing here talks to a server. */
class SolrClientRegistryTest {

    private static SolrConnectionProperties local() {
        SolrConnectionProperties p = new SolrConnectionProperties();
        p.setBaseUrl("http://localhost:8983/solr");
        return p;
    }

    @Test
    void aCallWithoutNameUsesDefaultOrTheOnlyConnection() {
        Map<String, SolrConnectionProperties> two = new LinkedHashMap<>();
        two.put("default", local());
        two.put("archive", local());
        try (SolrClientRegistry registry = new SolrClientRegistry(two)) {
            assertThat(registry.connection(null).name()).isEqualTo("default");
            assertThat(registry.connection("archive").name()).isEqualTo("archive");
            assertThat(registry.names()).containsExactly("default", "archive");
        }
        try (SolrClientRegistry registry = new SolrClientRegistry(Map.of("only", local()))) {
            assertThat(registry.connection(null).name()).isEqualTo("only");
        }
    }

    @Test
    void anAmbiguousOrUnknownNameFails() {
        Map<String, SolrConnectionProperties> two = new LinkedHashMap<>();
        two.put("a", local());
        two.put("b", local());
        try (SolrClientRegistry registry = new SolrClientRegistry(two)) {
            assertThatThrownBy(() -> registry.connection(null))
                    .hasMessage(
                            "No 'connection' given and there is no connection called 'default'; configured: [a, b]");
            assertThatThrownBy(() -> registry.connection("c"))
                    .hasMessage("Unknown Solr connection 'c'; configured: [a, b]");
        }
        try (SolrClientRegistry registry = new SolrClientRegistry(Map.of())) {
            assertThatThrownBy(() -> registry.connection(null)).hasMessage("No Solr connections are configured");
        }
    }

    @Test
    void aConnectionWithoutSettingsFails() {
        Map<String, SolrConnectionProperties> map = new LinkedHashMap<>();
        map.put("empty", null);
        assertThatThrownBy(() -> new SolrClientRegistry(map)).hasMessage("Connection 'empty' has no settings");
    }

    @Test
    void anInvalidConnectionClosesTheOnesAlreadyBuilt() {
        Map<String, SolrConnectionProperties> map = new LinkedHashMap<>();
        map.put("good", local());
        SolrConnectionProperties bad = local();
        bad.setMaxRows(0);
        map.put("bad", bad);
        assertThatThrownBy(() -> new SolrClientRegistry(map))
                .hasMessage("Connection 'bad': max-rows must be between 1 and 100000, but is 0");
    }
}
