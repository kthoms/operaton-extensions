/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.solr.internal.RedactedCause;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import org.apache.solr.client.solrj.request.QueryRequest;
import org.apache.solr.common.SolrException;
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
    void toStringAlwaysHidesUserInfoAndQueryButKeepsTheHost() {
        String[][] cases = {
            {"https://app:s3cr3t@solr.example.org:8443/solr", "baseUrl=https://solr.example.org:8443/solr,"},
            {"https://solr.example.org/solr?auth=s3cr3t#frag", "baseUrl=https://solr.example.org/solr,"},
            {"https://s3cr3t@solr.example.org/solr", "baseUrl=https://solr.example.org/solr,"},
            {"http://localhost:8983/solr", "baseUrl=http://localhost:8983/solr,"},
            {"s3cr3t:not a url", "baseUrl=(hidden),"},
            {"https://app:s3cr3t@/solr", "baseUrl=(hidden),"},
            {null, "baseUrl=null,"},
        };
        for (String[] c : cases) {
            SolrConnectionProperties p = valid();
            p.setBaseUrl(c[0]);
            assertThat(p.toString()).as(String.valueOf(c[0])).contains(c[1]).doesNotContain("s3cr3t", "auth=");
        }
    }

    @Test
    void allowedCollectionsLimitWhatACallMayName() {
        try (SolrConnection c =
                connection(p -> p.setAllowedCollections(new LinkedHashSet<>(List.of("documents", "archive"))))) {
            c.checkAllowed("documents");
            c.checkAllowed("archive");
            assertThatThrownBy(() -> c.checkAllowed("secrets"))
                    .isInstanceOf(SolrConnectorException.class)
                    .hasMessage("Collection 'secrets' is not in allowed-collections [archive, documents] of connection"
                            + " 'c'");
        }
        // empty means any collection
        try (SolrConnection c = connection(p -> {})) {
            c.checkAllowed("anything");
        }
        assertThatThrownBy(() -> connection(p -> p.setAllowedCollections(Set.of("../admin"))))
                .hasMessageContaining("Connection 'c': allowed-collections must be a collection name");
        assertThatThrownBy(() -> connection(p -> p.setAllowedCollections(Set.of("archive"))))
                .hasMessage("Connection 'c': collection 'documents' is not in allowed-collections [archive]");
    }

    /** The reasons Solr gives for a refused request quote values of the document or of a request parameter. */
    @Test
    void quotedValuesNeverSurviveInASolrReason() {
        String[][] cases = {
            // {Solr's reason, what the message keeps}
            {
                "ERROR: [doc=D1] Error adding field 'pages_i'='many' msg=For input string: \"many\"",
                "[doc=D1] Error adding field 'pages_i' (value and reason hidden)"
            },
            {
                "Error adding field 'pages_i'='many' msg=For input string: \"many\"",
                "Error adding field 'pages_i' (value and reason hidden)"
            },
            {
                "ERROR: [doc=D1] multiple values encountered for non multiValued field title_s: [alpha, beta]",
                "[doc=D1] multiple values encountered for non multiValued field title_s (values hidden)"
            },
            {
                "multiple values encountered for non multiValued field f: [a, b]",
                "multiple values encountered for non multiValued field f (values hidden)"
            },
            {"Invalid Date String:'not-a-date'", "Invalid Date String (value hidden)"},
            {"ERROR: [doc=D1] Invalid Date String:'tomorrow'", "[doc=D1] Invalid Date String (value hidden)"},
            // a format that is not known but quotes something
            {
                "Cannot parse 'owner_s:(secret': Encountered \"<EOF>\"",
                "the reason is not shown because Solr may quote a value of the request"
            },
            {"For input string: \"secret\"", "the reason is not shown because Solr may quote a value of the request"},
            {"bad value [secret]", "the reason is not shown because Solr may quote a value of the request"},
            {
                "ERROR: [doc=D1] bad value 'secret'",
                "[doc=D1] the reason is not shown because Solr may quote a value of the request"
            },
            // only the three known formats are shown (cut after the name); every other reason is hidden, also one
            // without a quote that echoes a value
            {
                "version conflict for D1 expected=5 actual=6",
                "the reason is not shown because Solr may quote a value of the request"
            },
            {
                "sort param field can't be found: no_such_field",
                "the reason is not shown because Solr may quote a value of the request"
            },
            {"Invalid Number: 12abc", "the reason is not shown because Solr may quote a value of the request"},
        };
        for (String[] c : cases) {
            assertThat(SolrConnection.hideValues(c[0])).as(c[0]).isEqualTo(c[1]);
            assertThat(SolrConnection.hideValues(c[0])).doesNotContain("many", "alpha", "beta", "not-a-date", "secret");
        }
    }

    @Test
    void closeIsIdempotentAndAClosedConnectionRefusesCalls() {
        SolrConnection c = connection(p -> {});
        c.close();
        c.close();
        assertThatThrownBy(() -> c.call("solr-query", "documents", new QueryRequest(), false))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessage("solr-query on collection 'documents' (connection 'c') failed: the connection is closed");
    }

    /** Solr's reasons without a quote that still echo a value (a number that does not parse). */
    @Test
    void anUnquotedReasonThatEchoesAValueIsHidden() {
        for (String reason : List.of("Invalid Number: 12abc", "ERROR: [doc=D1] Invalid Number: 12abc")) {
            assertThat(SolrConnection.hideValues(reason)).as(reason).doesNotContain("12abc", "Invalid Number: 12abc");
        }
        // the document id stays, it is what an operator needs
        assertThat(SolrConnection.hideValues("ERROR: [doc=D1] Invalid Number: 12abc"))
                .startsWith("[doc=D1] ");
    }

    /** A [doc=...] inside a quoted value is no document id: only the leading one is kept. */
    @Test
    void aDocMarkerInsideAQuotedValueIsNotKept() {
        assertThat(SolrConnection.hideValues("Error adding field 'f_s'='x [doc=SECRET]' msg=bad"))
                .isEqualTo("Error adding field 'f_s' (value and reason hidden)");
        assertThat(SolrConnection.hideValues("bad syntax near 'x [doc=SECRET]'"))
                .doesNotContain("SECRET")
                .doesNotContain("[doc=");
    }

    @Test
    void theDocumentIdBehindSolrJsRemotePrefixIsKept() {
        assertThat(
                        SolrConnection.hideValues(
                                "Error from server at http://h:8983/solr/documents: ERROR: [doc=D1] Error adding field 'a_i'='x'"))
                .isEqualTo("[doc=D1] Error adding field 'a_i' (value and reason hidden)");
    }

    @Test
    void aUrlQueryStringIsHiddenInAClientMessage() {
        assertThat(SolrConnection.urlQueryHidden("GET http://h:8983/solr/c/update?p_name=secret&x=1 failed"))
                .isEqualTo("GET http://h:8983/solr/c/update?(query hidden) failed")
                .doesNotContain("secret");
        assertThat(SolrConnection.urlQueryHidden("no url here")).isEqualTo("no url here");
    }

    @Test
    void aNullAllowedCollectionsListIsRefused() {
        assertThatThrownBy(() -> new SolrConnectionProperties().setAllowedCollections(null))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageContaining("allowed-collections must not be null");
    }

    @Test
    void theKnownFormatsKeepTheFieldNameAndTheDocumentIdOnly() {
        assertThat(SolrConnection.hideValues("ERROR: [doc=D1] Error adding field 'amount_i'='12abc' msg=bad"))
                .isEqualTo("[doc=D1] Error adding field 'amount_i' (value and reason hidden)");
        assertThat(SolrConnection.hideValues("multiple values encountered for non multiValued field title_s: [x, y]"))
                .isEqualTo("multiple values encountered for non multiValued field title_s (values hidden)");
        assertThat(SolrConnection.hideValues("Invalid Date String:'12abc'"))
                .isEqualTo("Invalid Date String (value hidden)");
        // a reason of another format keeps the document id for the operator, nothing else
        assertThat(SolrConnection.hideValues("ERROR: [doc=D1] version conflict for D1 expected=5 actual=6"))
                .startsWith("[doc=D1] the reason is not shown")
                .doesNotContain("expected=5");
    }

    @Test
    void aRedactedCauseKeepsTheClassTheStatusAndTheStackButNoMessage() {
        SolrException root = new SolrException(SolrException.ErrorCode.BAD_REQUEST, "Invalid Number: 12abc");
        Exception wrapped = new Exception("outer says 12abc", root);

        RedactedCause redacted = new RedactedCause(wrapped);

        assertThat(redacted).hasMessage("java.lang.Exception");
        assertThat(redacted.getStackTrace()).isEqualTo(wrapped.getStackTrace());
        assertThat(redacted.getCause())
                .isInstanceOf(RedactedCause.class)
                .hasMessage("org.apache.solr.common.SolrException (HTTP 400)")
                .hasNoCause();
        assertThat(redacted.getCause().getStackTrace()).isEqualTo(root.getStackTrace());
        for (Throwable t = redacted; t != null; t = t.getCause()) {
            assertThat(String.valueOf(t.getMessage())).doesNotContain("12abc");
        }
    }
}
