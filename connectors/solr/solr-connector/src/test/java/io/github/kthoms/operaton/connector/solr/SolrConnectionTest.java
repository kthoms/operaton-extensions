/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** The validation of a connection's settings; nothing here talks to a server. */
class SolrConnectionTest {

    private static SolrConnectionProperties valid() {
        SolrConnectionProperties p = new SolrConnectionProperties();
        p.setBaseUrl("http://localhost:8983/solr");
        p.setCollection("documents");
        return p;
    }

    private static SolrConnection connection(Consumer<SolrConnectionProperties> change) {
        SolrConnectionProperties p = valid();
        change.accept(p);
        return new SolrConnection("c", p);
    }

    @Test
    void theDefaultsAreValid() {
        try (SolrConnection c = connection(p -> {})) {
            assertThat(c.name()).isEqualTo("c");
            assertThat(c.collection()).isEqualTo("documents");
            assertThat(c.idField()).isEqualTo("id");
            assertThat(c.commit()).isEqualTo(CommitPolicy.WITHIN);
            assertThat(c.commitWithinMillis()).isEqualTo(1000);
            assertThat(c.defaultRows()).isEqualTo(10);
            assertThat(c.maxRows()).isEqualTo(1000);
            assertThat(c.maxBatchSize()).isEqualTo(1000);
            assertThat(c.requestTimeout()).isEqualTo(Duration.ofSeconds(30));
            assertThat(c).hasToString("SolrConnection[c]");
        }
    }

    @Test
    void theBaseUrlIsRequiredAndChecked() {
        assertThatThrownBy(() -> connection(p -> p.setBaseUrl(null)))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessage("Connection 'c': base-url is required");
        assertThatThrownBy(() -> connection(p -> p.setBaseUrl("ftp://localhost/solr")))
                .hasMessageContaining("base-url must be http://host:port/solr or https://host:port/solr");
        assertThatThrownBy(() -> connection(p -> p.setBaseUrl("http://local host/solr")))
                .hasMessageContaining("base-url is not a valid URL");
        assertThatThrownBy(() -> connection(p -> p.setBaseUrl("http://localhost:8983/solr?wt=json")))
                .hasMessageContaining("must not have a query or a fragment");
    }

    @Test
    void credentialsInTheBaseUrlAreRefusedWithoutEchoingThem() {
        assertThatThrownBy(() -> connection(p -> p.setBaseUrl("https://app:s3cr3t@solr.example.org/solr")))
                .hasMessageContaining("credentials must not be part of base-url")
                .hasMessageNotContaining("s3cr3t");
        assertThatThrownBy(() -> connection(p -> p.setBaseUrl("http://app:s3cr3t@local host/solr")))
                .hasMessageNotContaining("s3cr3t");
    }

    @Test
    void plainHttpIsOnlyAllowedForLoopbackHostsUnlessOptedIn() {
        for (String host : new String[] {"localhost", "127.0.0.1", "127.10.0.2", "[::1]"}) {
            connection(p -> p.setBaseUrl("http://" + host + ":8983/solr")).close();
        }
        assertThatThrownBy(() -> connection(p -> p.setBaseUrl("http://solr.example.org:8983/solr")))
                .hasMessageContaining("uses plain http for a host that is not a loopback address")
                .hasMessageContaining("allow-insecure-http");
        connection(p -> {
                    p.setBaseUrl("http://solr.example.org:8983/solr");
                    p.setAllowInsecureHttp(true);
                })
                .close();
        connection(p -> p.setBaseUrl("https://solr.example.org/solr/")).close();
    }

    @Test
    void tlsSettingsNeedHttps() {
        assertThatThrownBy(() -> connection(p -> p.setTrustStore("/etc/ca.p12")))
                .hasMessageContaining("TLS settings (trust-store, key-store) are set but base-url is not https");
        assertThatThrownBy(() -> connection(p -> {
                    p.setBaseUrl("https://localhost/solr");
                    p.setTrustStore("/does/not/exist.p12");
                }))
                .hasMessageContaining("Connection 'c': cannot set up TLS");
    }

    @Test
    void usernameAndPasswordGoTogether() {
        assertThatThrownBy(() -> connection(p -> p.setUsername("app")))
                .hasMessage("Connection 'c': 'username' is set but 'password' is not");
        assertThatThrownBy(() -> connection(p -> p.setPassword("s3cr3t")))
                .hasMessage("Connection 'c': 'password' is set but 'username' is not");
        connection(p -> {
                    p.setUsername("app");
                    p.setPassword("s3cr3t");
                })
                .close();
    }

    @Test
    void limitsAreBounded() {
        assertThatThrownBy(() -> connection(p -> p.setMaxRows(0)))
                .hasMessageContaining("max-rows must be between 1 and 100000, but is 0");
        assertThatThrownBy(() -> connection(p -> p.setMaxRows(100_001))).hasMessageContaining("but is 100001");
        connection(p -> p.setMaxRows(100_000)).close();
        assertThatThrownBy(() -> connection(p -> p.setDefaultRows(0)))
                .hasMessageContaining("default-rows must be between 1 and max-rows (1000), but is 0");
        assertThatThrownBy(() -> connection(p -> p.setDefaultRows(1001))).hasMessageContaining("but is 1001");
        assertThatThrownBy(() -> connection(p -> p.setMaxBatchSize(0)))
                .hasMessageContaining("max-batch-size must be between 1 and 100000, but is 0");
        assertThatThrownBy(() -> connection(p -> p.setMaxBatchSize(100_001))).hasMessageContaining("but is 100001");
        assertThatThrownBy(() -> connection(p -> p.setMaxResponseBytes(0)))
                .hasMessageContaining("max-response-bytes must be between 1 and 536870912, but is 0");
        assertThatThrownBy(() ->
                        connection(p -> p.setMaxResponseBytes(SolrConnectionProperties.MAX_RESPONSE_BYTES_LIMIT + 1)))
                .hasMessageContaining("but is 536870913");
        connection(p -> p.setMaxResponseBytes(SolrConnectionProperties.MAX_RESPONSE_BYTES_LIMIT))
                .close();
    }

    @Test
    void timesAreBounded() {
        assertThatThrownBy(() -> connection(p -> p.setRequestTimeout(Duration.ZERO)))
                .hasMessageContaining("request-timeout must be positive, but is PT0S");
        assertThatThrownBy(() -> connection(p -> p.setConnectTimeout(Duration.ofSeconds(-1))))
                .hasMessageContaining("connect-timeout must be positive");
        assertThatThrownBy(() -> connection(p -> p.setCommitWithin(Duration.ZERO)))
                .hasMessageContaining("commit-within must be between 1 ms and 1 day (PT24H), but is PT0S");
        assertThatThrownBy(() ->
                        connection(p -> p.setCommitWithin(Duration.ofDays(1).plusMillis(1))))
                .hasMessageContaining("commit-within must be between 1 ms and 1 day");
        connection(p -> p.setCommitWithin(Duration.ofMillis(1))).close();
        connection(p -> p.setCommitWithin(Duration.ofDays(1))).close();
    }

    @Test
    void namesAreChecked() {
        assertThatThrownBy(() -> connection(p -> p.setCollection("../admin")))
                .hasMessageContaining("Connection 'c': collection must be a collection name");
        assertThatThrownBy(() -> connection(p -> p.setIdField("my id")))
                .hasMessageContaining("id-field must be a Solr field name");
        assertThatThrownBy(() -> connection(p -> p.setCommit(null))).hasMessageContaining("commit must be");
        try (SolrConnection c = connection(p -> p.setCollection(" "))) {
            assertThat(c.collection()).isNull();
        }
    }

    @Test
    void toStringHidesCredentials() {
        SolrConnectionProperties p = valid();
        p.setUsername("app");
        p.setPassword("s3cr3t");
        p.setKeyStorePassword("k3y");
        p.setTrustStorePassword("tru5t");
        assertThat(p.toString()).doesNotContain("s3cr3t", "k3y", "tru5t", "app").contains("(hidden)");
        p.setBaseUrl("https://app:s3cr3t@solr/solr");
        assertThat(p.toString()).doesNotContain("s3cr3t");
    }

    @Test
    void closeIsIdempotentAndAClosedConnectionRefusesCalls() {
        SolrConnection c = connection(p -> {});
        c.close();
        c.close();
        assertThatThrownBy(() -> c.call(
                        "solr-query", "documents", new org.apache.solr.client.solrj.request.QueryRequest(), false))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageContaining("solr-query on collection 'documents' (connection 'c') failed");
    }
}
