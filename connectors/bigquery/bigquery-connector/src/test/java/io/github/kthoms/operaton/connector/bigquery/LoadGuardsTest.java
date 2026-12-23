/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery;

import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.JOBS;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.config;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.createJob;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.createdJob;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.foundJob;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.getJob;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.loadStatistics;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.startServer;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.verifyNoUnmatchedAndReset;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import io.github.kthoms.operaton.connector.bigquery.internal.BigqueryAction;
import io.github.kthoms.operaton.connector.bigquery.internal.CallContext;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * What a process variable may do to a load: the source buckets, WRITE_TRUNCATE and the bad-record bound, each at its
 * limit and one beyond, always refused before anything is sent.
 */
class LoadGuardsTest {

    static final WireMockServer wm = startServer();

    @AfterEach
    void reset() {
        verifyNoUnmatchedAndReset(wm);
    }

    @AfterAll
    static void stop() {
        wm.stop();
    }

    private static Map<String, Object> params(String uri) {
        Map<String, Object> params = new HashMap<>();
        params.put("dataset", "sales");
        params.put("table", "orders");
        params.put("sourceUris", uri);
        params.put("idempotencyKey", "k");
        return params;
    }

    private static Map<String, Object> run(Consumer<BigqueryConnectionConfig> tweak, Map<String, Object> params) {
        BigqueryConnectionConfig config = config(wm);
        tweak.accept(config);
        try (BigqueryConnectionRegistry registry = new BigqueryConnectionRegistry(Map.of("test", config), "test")) {
            return BigqueryAction.LOAD.execute(registry, params, CallContext.none(), true);
        }
    }

    private static void stubLoad() {
        wm.stubFor(createJob().willReturn(createdJob("DONE", "load", loadStatistics(), null)));
    }

    private static void assertNothingSent() {
        assertThat(wm.findAll(postRequestedFor(urlPathEqualTo(JOBS)))).isEmpty();
    }

    @Test
    void anEmptyBucketListAllowsAnyBucket() {
        stubLoad();
        assertThat(run(c -> {}, params("gs://any-bucket/o.json"))).containsKey("jobId");
    }

    @Test
    void aBucketInTheListIsAllowedAndOneOutsideItIsRefusedBeforeTheCall() {
        stubLoad();
        Consumer<BigqueryConnectionConfig> only = c -> c.setAllowedSourceBuckets(List.of("my-bucket", "other.bucket"));
        assertThat(run(only, params("gs://my-bucket/o.json"))).containsKey("jobId");
        assertThat(run(only, params(List.of("gs://my-bucket/a", "gs://other.bucket/b"))))
                .containsKey("jobId");
        wm.resetRequests();

        // "my-bucket2" and "my-buck" are not "my-bucket": the whole name is compared
        for (String uri : List.of("gs://elsewhere/o.json", "gs://my-bucket2/o.json", "gs://my-buck/o.json")) {
            assertThatThrownBy(() -> run(only, params(uri)))
                    .isInstanceOf(BigqueryConnectorException.class)
                    .hasMessageContaining("is not in allowed-source-buckets");
        }
        assertThatThrownBy(() -> run(only, params(List.of("gs://my-bucket/a", "gs://elsewhere/b"))))
                .hasMessageContaining("bucket 'elsewhere' is not in allowed-source-buckets");
        assertNothingSent();
    }

    private static Map<String, Object> params(List<String> uris) {
        Map<String, Object> params = params("unused");
        params.put("sourceUris", uris);
        return params;
    }

    @Test
    void writeTruncateNeedsTheConnectionsFlag() {
        Map<String, Object> truncating = params("gs://bucket/o.json");
        truncating.put("writeDisposition", "WRITE_TRUNCATE");

        assertThatThrownBy(() -> run(c -> {}, truncating))
                .hasMessageContaining("WRITE_TRUNCATE")
                .hasMessageContaining("allow-write-truncate");
        assertNothingSent();

        stubLoad();
        assertThat(run(c -> c.setAllowWriteTruncate(true), truncating)).containsKey("jobId");
        // the other dispositions need no flag
        for (String disposition : List.of("WRITE_APPEND", "WRITE_EMPTY")) {
            Map<String, Object> other = params("gs://bucket/o.json");
            other.put("writeDisposition", disposition);
            assertThat(run(c -> {}, other)).containsKey("jobId");
        }
    }

    @Test
    void maxBadRecordsIsBoundedAtTenThousand() {
        stubLoad();
        for (int allowed : new int[] {0, 1, 10_000}) {
            Map<String, Object> p = params("gs://bucket/o.json");
            p.put("maxBadRecords", allowed);
            assertThat(run(c -> {}, p)).containsKey("jobId");
        }
        wm.resetRequests();
        for (int refused : new int[] {-1, 10_001, Integer.MAX_VALUE}) {
            Map<String, Object> p = params("gs://bucket/o.json");
            p.put("maxBadRecords", refused);
            assertThatThrownBy(() -> run(c -> {}, p))
                    .hasMessageContaining("maxBadRecords must be between 0 and 10000, was " + refused);
        }
        assertNothingSent();
    }

    @Test
    void anUnusedStubDoesNotLeakBetweenTests() {
        wm.stubFor(getJob().willReturn(foundJob("DONE", "load", loadStatistics(), null)));
        wm.resetAll();
        assertThat(wm.getStubMappings()).isEmpty();
    }
}
