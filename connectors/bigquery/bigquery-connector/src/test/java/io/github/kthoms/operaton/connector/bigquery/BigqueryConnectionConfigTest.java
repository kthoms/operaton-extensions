/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** Every property of the connection configuration at its boundaries. */
class BigqueryConnectionConfigTest {

    private static BigqueryConnectionConfig valid() {
        BigqueryConnectionConfig config = new BigqueryConnectionConfig();
        config.setProjectId("my-project");
        return config;
    }

    private static void accepts(Consumer<BigqueryConnectionConfig> change) {
        BigqueryConnectionConfig config = valid();
        change.accept(config);
        assertThatCode(() -> config.validate("c")).doesNotThrowAnyException();
    }

    private static void rejects(Consumer<BigqueryConnectionConfig> change, String message) {
        BigqueryConnectionConfig config = valid();
        change.accept(config);
        assertThatThrownBy(() -> config.validate("c"))
                .isInstanceOf(BigqueryConnectorException.class)
                .hasMessageStartingWith("BigQuery connection 'c': ")
                .hasMessageContaining(message);
    }

    @Test
    void allowedSourceBucketsAreBucketNamesAndEmptyByDefault() {
        assertThat(valid().getAllowedSourceBuckets()).isEmpty();
        assertThat(valid().isAllowWriteTruncate()).isFalse();
        accepts(c -> c.setAllowedSourceBuckets(List.of("my-bucket", "a.b_c-d", "abc", "x".repeat(222))));
        accepts(c -> c.setAllowWriteTruncate(true));
        for (String bad : List.of("ab", "x".repeat(223), "UPPER", "has space", "-lead", "trail-", "a/b", "gs://b")) {
            rejects(c -> c.setAllowedSourceBuckets(List.of(bad)), "allowed-source-buckets must hold bucket names");
        }
    }

    @Test
    void theReadTimeoutIsCappedByTheCallDuration() {
        accepts(c -> {
            c.setMaxCallDuration(Duration.ofSeconds(60));
            c.setReadTimeout(Duration.ofSeconds(60));
        });
        rejects(
                c -> {
                    c.setMaxCallDuration(Duration.ofSeconds(60));
                    c.setReadTimeout(Duration.ofSeconds(60).plusMillis(1));
                },
                "read-timeout (PT1M0.001S) must be at most max-call-duration (PT1M)");
    }

    @Test
    void aMalformedEndpointIsReportedWithoutItsUserinfo() {
        for (String endpoint : List.of(
                "http://user:SECRETPASS@host name:9050",
                "http://user:SECRETPASS@ho st",
                "user:SECRETPASS@host space")) {
            BigqueryConnectionConfig config = valid();
            config.setEndpoint(endpoint);
            assertThatThrownBy(() -> config.validate("c"))
                    .satisfies(e -> {
                        for (Throwable t = e; t != null; t = t.getCause()) {
                            assertThat(t.getMessage())
                                    .doesNotContain("SECRETPASS")
                                    .doesNotContain("user:");
                        }
                    })
                    .hasMessageContaining("endpoint is not a valid URL");
        }
    }

    @Test
    void theDefaultsAreValid() {
        accepts(c -> {});
        BigqueryConnectionConfig c = valid();
        assertThat(c.getMaximumBytesBilled()).isEqualTo(1L << 30);
        assertThat(c.getDefaultRowLimit()).isEqualTo(1000);
        assertThat(c.getMaxRowLimit()).isEqualTo(100_000);
        assertThat(c.getMaxResultBytes()).isEqualTo(1L << 20);
        assertThat(c.getMaxInsertRows()).isEqualTo(1000);
        assertThat(c.getMaxInsertBytes()).isEqualTo(1L << 20);
        assertThat(c.getJobTimeout()).isEqualTo(Duration.ofSeconds(60));
        assertThat(c.getMaxCallDuration()).isEqualTo(Duration.ofSeconds(120));
        assertThat(c.getMaxRetries()).isEqualTo(3);
        assertThat(c.isAllowInsecureHttp()).isFalse();
    }

    @Test
    void theProjectIsRequiredAndWellFormed() {
        BigqueryConnectionConfig none = new BigqueryConnectionConfig();
        assertThatThrownBy(() -> none.validate("c")).hasMessageContaining("project-id is required");
        rejects(c -> c.setProjectId("UPPER"), "project-id is not a Google Cloud project id");
        rejects(c -> c.setProjectId("a b"), "project-id is not a Google Cloud project id");
        accepts(c -> c.setProjectId("domain.com:my-project"));
    }

    static List<Arguments> numbers() {
        return List.of(
                Arguments.of(
                        "maximum-bytes-billed", (Consumer<BigqueryConnectionConfig>) c -> c.setMaximumBytesBilled(0)),
                Arguments.of("default-row-limit", (Consumer<BigqueryConnectionConfig>) c -> c.setDefaultRowLimit(0)),
                Arguments.of(
                        "default-row-limit", (Consumer<BigqueryConnectionConfig>) c -> c.setDefaultRowLimit(1_000_001)),
                Arguments.of("max-row-limit", (Consumer<BigqueryConnectionConfig>) c -> c.setMaxRowLimit(999)),
                Arguments.of("max-row-limit", (Consumer<BigqueryConnectionConfig>) c -> c.setMaxRowLimit(1_000_001)),
                Arguments.of("max-result-bytes", (Consumer<BigqueryConnectionConfig>) c -> c.setMaxResultBytes(0)),
                Arguments.of("max-result-bytes", (Consumer<BigqueryConnectionConfig>)
                        c -> c.setMaxResultBytes((64L << 20) + 1)),
                Arguments.of("max-insert-bytes", (Consumer<BigqueryConnectionConfig>) c -> c.setMaxInsertBytes(0)),
                Arguments.of("max-insert-rows", (Consumer<BigqueryConnectionConfig>) c -> c.setMaxInsertRows(0)),
                Arguments.of("max-insert-rows", (Consumer<BigqueryConnectionConfig>) c -> c.setMaxInsertRows(10_001)),
                Arguments.of("max-retries", (Consumer<BigqueryConnectionConfig>) c -> c.setMaxRetries(-1)),
                Arguments.of("max-retries", (Consumer<BigqueryConnectionConfig>) c -> c.setMaxRetries(11)),
                Arguments.of("job-timeout", (Consumer<BigqueryConnectionConfig>) c -> c.setJobTimeout(Duration.ZERO)),
                Arguments.of("connect-timeout", (Consumer<BigqueryConnectionConfig>)
                        c -> c.setConnectTimeout(Duration.ofMillis(-1))),
                Arguments.of("read-timeout", (Consumer<BigqueryConnectionConfig>) c -> c.setReadTimeout(Duration.ZERO)),
                Arguments.of("retry-delay", (Consumer<BigqueryConnectionConfig>) c -> c.setRetryDelay(Duration.ZERO)),
                Arguments.of(
                        "max-retry-wait", (Consumer<BigqueryConnectionConfig>) c -> c.setMaxRetryWait(Duration.ZERO)),
                Arguments.of("max-retry-wait", (Consumer<BigqueryConnectionConfig>)
                        c -> c.setMaxRetryWait(Duration.ofMinutes(5).plusMillis(1))),
                Arguments.of("max-call-duration", (Consumer<BigqueryConnectionConfig>)
                        c -> c.setMaxCallDuration(Duration.ZERO)));
    }

    @ParameterizedTest(name = "{0} out of range")
    @MethodSource("numbers")
    void aValueOutsideItsRangeIsRefusedWithThePropertyName(String property, Consumer<BigqueryConnectionConfig> change) {
        rejects(change, property);
    }

    @Test
    void theRangesAreInclusiveAtTheirEdges() {
        accepts(c -> c.setMaximumBytesBilled(1));
        accepts(c -> c.setDefaultRowLimit(1));
        accepts(c -> {
            c.setDefaultRowLimit(1_000_000);
            c.setMaxRowLimit(1_000_000);
        });
        accepts(c -> c.setMaxRowLimit(c.getDefaultRowLimit()));
        accepts(c -> c.setMaxResultBytes(64L << 20));
        accepts(c -> c.setMaxInsertBytes(1));
        accepts(c -> c.setMaxInsertRows(10_000));
        accepts(c -> c.setMaxRetries(0));
        accepts(c -> c.setMaxRetries(10));
        accepts(c -> c.setMaxRetryWait(Duration.ofMillis(1)));
        accepts(c -> c.setMaxRetryWait(Duration.ofMinutes(5)));
    }

    @Test
    void theInsertCapStopsAtTheInsertAllRequestLimitAndTheHttpTimeoutsFitAnInt() {
        accepts(c -> c.setMaxInsertBytes(10L << 20));
        rejects(c -> c.setMaxInsertBytes((10L << 20) + 1), "max-insert-bytes must be between 1 and 10485760");
        // the read timeout is also capped by max-call-duration (at most 24 hours), far below an int of milliseconds
        accepts(c -> {
            c.setMaxCallDuration(Duration.ofHours(24));
            c.setReadTimeout(Duration.ofHours(24));
        });
        accepts(c -> c.setConnectTimeout(Duration.ofMillis(Integer.MAX_VALUE)));
        rejects(c -> c.setReadTimeout(Duration.ofMillis(Integer.MAX_VALUE + 1L)), "read-timeout must be at most");
        rejects(c -> c.setConnectTimeout(Duration.ofDays(30)), "connect-timeout must be at most");
    }

    @Test
    void theDurationsHaveUpperBoundsThatAreAcceptedAtTheLimitAndRefusedOneUnitAbove() {
        accepts(c -> c.setRetryDelay(Duration.ofMinutes(5)));
        rejects(c -> c.setRetryDelay(Duration.ofMinutes(5).plusMillis(1)), "retry-delay must be at most PT5M");
        accepts(c -> {
            c.setJobTimeout(Duration.ofHours(24));
            c.setMaxCallDuration(Duration.ofHours(24));
        });
        rejects(c -> c.setJobTimeout(Duration.ofHours(24).plusMillis(1)), "job-timeout must be at most PT24H");
        rejects(
                c -> c.setMaxCallDuration(Duration.ofHours(24).plusMillis(1)),
                "max-call-duration must be at most PT24H");
        rejects(c -> c.setMaxCallDuration(Duration.ofDays(365L * 300)), "max-call-duration must be at most PT24H");
        rejects(c -> c.setRetryDelay(Duration.ofMillis(Long.MAX_VALUE)), "retry-delay must be at most PT5M");
    }

    @Test
    void theMaxRetryWaitDefaultsToTenSeconds() {
        assertThat(new BigqueryConnectionConfig().getMaxRetryWait()).isEqualTo(Duration.ofSeconds(10));
    }

    @Test
    void theCallDurationIsAtLeastTheJobTimeout() {
        accepts(c -> {
            c.setJobTimeout(Duration.ofSeconds(30));
            c.setMaxCallDuration(Duration.ofSeconds(30));
            c.setReadTimeout(Duration.ofSeconds(30));
        });
        rejects(
                c -> {
                    c.setJobTimeout(Duration.ofSeconds(30));
                    c.setMaxCallDuration(Duration.ofSeconds(29));
                    c.setReadTimeout(Duration.ofSeconds(29));
                },
                "max-call-duration (PT29S) must be at least job-timeout (PT30S)");
    }

    @Test
    void anEndpointIsAHttpOrHttpsUrlAndPlainHttpOnlyForLoopback() {
        accepts(c -> c.setEndpoint("https://bigquery.example.com"));
        accepts(c -> c.setEndpoint("http://localhost:9050"));
        accepts(c -> c.setEndpoint("http://127.0.0.1:9050"));
        accepts(c -> c.setEndpoint("http://[::1]:9050"));
        rejects(c -> c.setEndpoint("http://bigquery.example.com"), "uses plain http for a host that is not a loopback");
        accepts(c -> {
            c.setEndpoint("http://bigquery.example.com");
            c.setAllowInsecureHttp(true);
        });
        rejects(c -> c.setEndpoint("ftp://host"), "the scheme must be http or https");
        rejects(c -> c.setEndpoint("not a url"), "endpoint is not a valid URL");
        rejects(c -> c.setEndpoint("https://u:p@host"), "must not contain a query or credentials");
        rejects(c -> c.setEndpoint("https://host/?x=1"), "must not contain a query or credentials");
    }

    @Test
    void credentialSourcesAreExclusiveAndAnonymousNeedsAnEmulatorEndpoint() {
        rejects(
                c -> {
                    c.setCredentialsFile("/k.json");
                    c.setCredentialsJson("{}");
                },
                "mutually exclusive");
        rejects(
                c -> {
                    c.setCredentialsFile("/k.json");
                    c.setAnonymous(true);
                    c.setEndpoint("http://localhost:1");
                },
                "mutually exclusive");
        rejects(c -> c.setAnonymous(true), "anonymous requires an endpoint");
        accepts(c -> {
            c.setAnonymous(true);
            c.setEndpoint("http://localhost:9050");
        });
    }

    @Test
    void datasetsAndQueryNamesAreIdentifiers() {
        accepts(c -> c.setDefaultDataset("sales_2026-q1"));
        rejects(c -> c.setDefaultDataset("a.b"), "default-dataset must consist of letters");
        rejects(c -> c.setAllowedDatasets(List.of("ok", "bad name")), "allowed-datasets must consist of letters");
        accepts(c -> c.setQueries(Map.of("monthly-report", "SELECT 1")));
        rejects(c -> c.setQueries(Map.of("bad name", "SELECT 1")), "the name of a query under queries");
        rejects(c -> c.setQueries(Map.of("empty", " ")), "query 'empty' has no SQL text");
    }

    @Test
    void locationIsABigQueryLocation() {
        accepts(c -> c.setLocation("EU"));
        accepts(c -> c.setLocation("europe-west3"));
        rejects(c -> c.setLocation("eu west"), "location must be a BigQuery location");
    }

    @Test
    void toStringNamesTheCredentialKindButNeverTheSecret() {
        BigqueryConnectionConfig c = valid();
        c.setCredentialsJson("{\"private_key\":\"SECRET-KEY-MATERIAL\"}");
        c.setCredentialsFile(null);
        assertThat(c.toString()).contains("credentials=credentials-json").doesNotContain("SECRET-KEY-MATERIAL");
        BigqueryConnectionConfig f = valid();
        f.setCredentialsFile("/secrets/sa-key.json");
        assertThat(f.toString()).contains("credentials=credentials-file").doesNotContain("sa-key");
    }

    @Test
    void theRegistryWorksOnACopyThatLaterChangesDoNotReach() {
        BigqueryConnectionConfig config = valid();
        config.setAnonymous(true);
        config.setEndpoint("http://localhost:1");
        try (BigqueryConnectionRegistry registry = new BigqueryConnectionRegistry(Map.of("c", config), "c")) {
            config.setProjectId("changed");
            assertThat(registry.connection(null)).isNotNull();
        }
    }
}
