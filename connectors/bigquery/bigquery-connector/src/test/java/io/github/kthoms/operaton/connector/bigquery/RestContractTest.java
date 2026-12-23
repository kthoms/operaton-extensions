/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import io.github.kthoms.operaton.connector.bigquery.internal.BigqueryAction;
import io.github.kthoms.operaton.connector.bigquery.internal.CallContext;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * The connector against a protocol-level stub of the BigQuery REST API (WireMock, TEST-6): what the emulator does not
 * offer (load jobs from Cloud Storage, job conflicts, quota and server errors, stalls, the request bodies) with
 * fixtures written from the API reference.
 */
class RestContractTest {

    @RegisterExtension
    static WireMockExtension wm = WireMockExtension.newInstance()
            .options(com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig()
                    .dynamicPort()
                    .globalTemplating(true))
            .failOnUnmatchedRequests(true)
            .build();

    private static final String MINIMAL = "{\"creationTime\":\"1\"}";

    @AfterEach
    void reset() {
        wm.resetAll();
    }

    private static BigqueryConnectionRegistry registry(java.util.function.Consumer<BigqueryConnectionConfig> tweak) {
        BigqueryConnectionConfig config = config(wm);
        if (tweak != null) {
            tweak.accept(config);
        }
        return new BigqueryConnectionRegistry(Map.of("test", config), "test");
    }

    private static Map<String, Object> run(
            BigqueryConnectionRegistry registry, BigqueryAction action, Map<String, Object> params) {
        return action.execute(registry, params, CallContext.none(), true);
    }

    private static Map<String, Object> loadParams() {
        Map<String, Object> params = new HashMap<>();
        params.put("dataset", "sales");
        params.put("table", "orders");
        params.put("sourceUris", "gs://bucket/o*.json");
        params.put("idempotencyKey", "load-key");
        return params;
    }

    private static String job(String kind, String key, int attempt) {
        return BigqueryConnection.jobIdBase(kind, key) + "-" + attempt;
    }

    // ------------------------------------------------------------------------------------------ request shapes

    @Test
    void aQueryRequestCarriesTheCapsParametersAndTheLocation() {
        wm.stubFor(createJob().willReturn(createdJob("DONE", "query", queryStatistics(), null)));
        wm.stubFor(queryResults()
                .willReturn(results("1", "{\"name\":\"n\",\"type\":\"INTEGER\"}", "{\"f\":[{\"v\":\"1\"}]}")));
        Map<String, Object> params = new HashMap<>();
        params.put("query", "SELECT COUNT(*) AS n FROM sales.orders WHERE day = @day AND region IN UNNEST(@regions)");
        params.put(
                "parameters",
                Map.of(
                        "day", Map.of("type", "DATE", "value", "2026-01-31"),
                        "regions", List.of("emea", "apac")));
        params.put("idempotencyKey", "q1");
        try (BigqueryConnectionRegistry registry = registry(c -> c.setDefaultDataset("sales"))) {
            Map<String, Object> result = run(registry, BigqueryAction.QUERY, params);

            assertThat(result.get("rowsJson")).isEqualTo("[{\"n\":1}]");
            assertThat(result.get("jobId")).isEqualTo(job("q", "q1", 0));
            assertThat(result.get("bytesProcessed")).isEqualTo(1048576L);
            assertThat(result.get("bytesBilled")).isEqualTo(10485760L);
            assertThat(result.get("cacheHit")).isEqualTo(false);
            assertThat(result.get("statementType")).isEqualTo("SELECT");
        }

        wm.verify(postRequestedFor(urlPathEqualTo(JOBS))
                .withRequestBody(matchingJsonPath("$.jobReference.jobId", equalTo(job("q", "q1", 0))))
                .withRequestBody(matchingJsonPath("$.jobReference.location", equalTo("EU")))
                .withRequestBody(matchingJsonPath("$.configuration.query.useLegacySql", equalTo("false")))
                .withRequestBody(matchingJsonPath("$.configuration.query.maximumBytesBilled", equalTo("1073741824")))
                .withRequestBody(matchingJsonPath("$.configuration.jobTimeoutMs", equalTo("5000")))
                .withRequestBody(matchingJsonPath("$.configuration.query.defaultDataset.datasetId", equalTo("sales"))));
        LoggedRequest request =
                wm.findAll(postRequestedFor(urlPathEqualTo(JOBS))).get(0);
        com.google.gson.JsonArray parameters = com.google.gson.JsonParser.parseString(request.getBodyAsString())
                .getAsJsonObject()
                .getAsJsonObject("configuration")
                .getAsJsonObject("query")
                .getAsJsonArray("queryParameters");
        assertThat(parameters).hasSize(2);
        assertThat(parameters.get(0).toString())
                .isEqualTo("{\"name\":\"day\",\"parameterType\":{\"type\":\"DATE\"},"
                        + "\"parameterValue\":{\"value\":\"2026-01-31\"}}");
        assertThat(parameters.get(1).toString())
                .isEqualTo("{\"name\":\"regions\",\"parameterType\":{\"arrayType\":{\"type\":\"STRING\"},"
                        + "\"type\":\"ARRAY\"},\"parameterValue\":{\"arrayValues\":[{\"value\":\"emea\"},"
                        + "{\"value\":\"apac\"}]}}");
        // the SQL text carries no parameter value
        assertThat(request.getBodyAsString()).doesNotContain("2026-01-31\",\"query");
    }

    @Test
    void aCallsCostCapLowersTheConnectionsCap() {
        wm.stubFor(createJob().willReturn(createdJob("DONE", "query", queryStatistics(), null)));
        wm.stubFor(queryResults().willReturn(results("0", "{\"name\":\"n\",\"type\":\"INTEGER\"}", "")));
        Map<String, Object> params = new HashMap<>();
        params.put("query", "SELECT 1 AS n");
        params.put("maximumBytesBilled", 5000);
        params.put("timeout", "PT2S");
        try (BigqueryConnectionRegistry registry = registry(null)) {
            Map<String, Object> result = run(registry, BigqueryAction.QUERY, params);
            assertThat(result.get("rowsJson")).isEqualTo("[]");
            assertThat(result.get("rowCount")).isEqualTo(0);
        }

        wm.verify(postRequestedFor(urlPathEqualTo(JOBS))
                .withRequestBody(matchingJsonPath("$.configuration.query.maximumBytesBilled", equalTo("5000")))
                .withRequestBody(matchingJsonPath("$.configuration.jobTimeoutMs", equalTo("2000"))));
    }

    @Test
    void aLoadJobFromAGcsUriSendsTheDocumentedShapeAndWaitsForTheJob() {
        wm.stubFor(createJob().willReturn(createdJob("RUNNING", "load", MINIMAL, null)));
        wm.stubFor(getJob().willReturn(foundJob("DONE", "load", loadStatistics(), null)));
        Map<String, Object> params = loadParams();
        params.put("format", "csv");
        params.put("skipLeadingRows", 1);
        params.put("writeDisposition", "write_truncate");
        params.put("createDisposition", "create_if_needed");
        params.put("autodetect", true);
        params.put("maxBadRecords", 2);
        try (BigqueryConnectionRegistry registry = registry(null)) {
            Map<String, Object> result = run(registry, BigqueryAction.LOAD, params);

            assertThat(result.get("jobId")).isEqualTo(job("l", "load-key", 0));
            assertThat(result.get("outputRows")).isEqualTo(7L);
            assertThat(result.get("outputBytes")).isEqualTo(700L);
            assertThat(result.get("badRecords")).isEqualTo(0L);
            assertThat(result.get("jobReused")).isEqualTo(false);
        }

        wm.verify(postRequestedFor(urlPathEqualTo(JOBS))
                .withRequestBody(matchingJsonPath("$.jobReference.jobId", equalTo(job("l", "load-key", 0))))
                .withRequestBody(matchingJsonPath("$.configuration.load.sourceUris[0]", equalTo("gs://bucket/o*.json")))
                .withRequestBody(matchingJsonPath("$.configuration.load.destinationTable.projectId", equalTo(PROJECT)))
                .withRequestBody(matchingJsonPath("$.configuration.load.destinationTable.datasetId", equalTo("sales")))
                .withRequestBody(matchingJsonPath("$.configuration.load.destinationTable.tableId", equalTo("orders")))
                .withRequestBody(matchingJsonPath("$.configuration.load.sourceFormat", equalTo("CSV")))
                .withRequestBody(matchingJsonPath("$.configuration.load.skipLeadingRows", equalTo("1")))
                .withRequestBody(matchingJsonPath("$.configuration.load.writeDisposition", equalTo("WRITE_TRUNCATE")))
                .withRequestBody(
                        matchingJsonPath("$.configuration.load.createDisposition", equalTo("CREATE_IF_NEEDED")))
                .withRequestBody(matchingJsonPath("$.configuration.load.autodetect", equalTo("true")))
                .withRequestBody(matchingJsonPath("$.configuration.load.maxBadRecords", equalTo("2"))));
    }

    @Test
    void aLoadDefaultsToJsonAppendAndNeverCreatingTheTable() {
        wm.stubFor(createJob().willReturn(createdJob("DONE", "load", loadStatistics(), null)));
        try (BigqueryConnectionRegistry registry = registry(null)) {
            run(registry, BigqueryAction.LOAD, loadParams());
        }

        wm.verify(postRequestedFor(urlPathEqualTo(JOBS))
                .withRequestBody(
                        matchingJsonPath("$.configuration.load.sourceFormat", equalTo("NEWLINE_DELIMITED_JSON")))
                .withRequestBody(matchingJsonPath("$.configuration.load.writeDisposition", equalTo("WRITE_APPEND")))
                .withRequestBody(matchingJsonPath("$.configuration.load.createDisposition", equalTo("CREATE_NEVER"))));
    }

    @Test
    void aLoadJobErrorReportsReasonAndLocation() {
        wm.stubFor(createJob()
                .willReturn(createdJob(
                        "DONE",
                        "load",
                        MINIMAL,
                        jobError("invalid", "gs://bucket/o1.json", "Invalid JSON at line 3"))));
        try (BigqueryConnectionRegistry registry = registry(null)) {
            assertThatThrownBy(() -> run(registry, BigqueryAction.LOAD, loadParams()))
                    .isInstanceOfSatisfying(BigqueryJobException.class, e -> {
                        assertThat(e.getJobId()).isEqualTo(job("l", "load-key", 0));
                        assertThat(e.getReason()).isEqualTo("invalid");
                        assertThat(e.getErrorLocation()).isEqualTo("gs://bucket/o1.json");
                        assertThat(e.getMessage())
                                .contains("load failed: job " + job("l", "load-key", 0))
                                .contains("reason=invalid")
                                .contains("location=gs://bucket/o1.json")
                                .contains("message=Invalid JSON at line 3");
                    });
        }
    }

    @Test
    void aLoadWhoseStatisticsCannotBeReadStillCompletesAndLeavesTheirVariablesUnset() {
        wm.stubFor(createJob().willReturn(createdJob("DONE", "load", MINIMAL, null)));
        try (BigqueryConnectionRegistry registry = registry(null)) {
            Map<String, Object> result = run(registry, BigqueryAction.LOAD, loadParams());

            assertThat(result.get("jobId")).isEqualTo(job("l", "load-key", 0));
            assertThat(result).doesNotContainKeys("outputRows", "outputBytes", "inputBytes", "badRecords");
        }
    }

    @Test
    void aQueryWhoseStatisticsCannotBeReadStillReturnsItsRows() {
        wm.stubFor(createJob().willReturn(createdJob("DONE", "query", MINIMAL, null)));
        wm.stubFor(queryResults()
                .willReturn(results("1", "{\"name\":\"n\",\"type\":\"INTEGER\"}", "{\"f\":[{\"v\":\"5\"}]}")));
        try (BigqueryConnectionRegistry registry = registry(null)) {
            Map<String, Object> result = run(registry, BigqueryAction.QUERY, Map.of("query", "SELECT 5 AS n"));

            assertThat(result.get("rowsJson")).isEqualTo("[{\"n\":5}]");
            assertThat(result).doesNotContainKeys("bytesProcessed", "bytesBilled", "cacheHit", "statementType");
        }
    }

    @Test
    void loadInputIsValidatedBeforeAnythingIsSent() {
        try (BigqueryConnectionRegistry registry = registry(c -> c.setAllowedDatasets(List.of("sales")))) {
            for (String uri : new String[] {
                "http://evil.example/x", "gs://b/a*b*c", "gs://UPPER/x", "file:///etc/passwd", "gs://b/"
            }) {
                Map<String, Object> params = loadParams();
                params.put("sourceUris", uri);
                assertThatThrownBy(() -> run(registry, BigqueryAction.LOAD, params))
                        .hasMessageContaining("is not a Cloud Storage URI");
            }
            Map<String, Object> format = loadParams();
            format.put("format", "xml");
            assertThatThrownBy(() -> run(registry, BigqueryAction.LOAD, format))
                    .hasMessageContaining("format must be CSV");
            Map<String, Object> skip = loadParams();
            skip.put("skipLeadingRows", 1);
            assertThatThrownBy(() -> run(registry, BigqueryAction.LOAD, skip))
                    .hasMessageContaining("applies to CSV only");
            Map<String, Object> dataset = loadParams();
            dataset.put("dataset", "secret");
            assertThatThrownBy(() -> run(registry, BigqueryAction.LOAD, dataset))
                    .hasMessageContaining("dataset 'secret' is not in allowed-datasets [sales]");
            Map<String, Object> disposition = loadParams();
            disposition.put("writeDisposition", "DROP_EVERYTHING");
            assertThatThrownBy(() -> run(registry, BigqueryAction.LOAD, disposition))
                    .hasMessageContaining("parameter 'writeDisposition' must be one of");
            Map<String, Object> noKey = loadParams();
            noKey.remove("idempotencyKey");
            assertThatThrownBy(() -> run(registry, BigqueryAction.LOAD, noKey))
                    .hasMessageContaining("needs an idempotency key");
        }
        assertThat(wm.getAllServeEvents()).isEmpty();
    }

    // ------------------------------------------------------------------------------------------ idempotency

    @Test
    void theJobOfAnEarlierRunOfTheSameKeyIsReusedNotStartedAgain() {
        String id = job("l", "load-key", 0);
        wm.stubFor(createJob().willReturn(error(409, "duplicate", "Already Exists: Job " + PROJECT + ":EU." + id)));
        wm.stubFor(getJobWithId(id).willReturn(foundJob("DONE", "load", loadStatistics(), null)));
        try (BigqueryConnectionRegistry registry = registry(null)) {
            Map<String, Object> result = run(registry, BigqueryAction.LOAD, loadParams());

            assertThat(result.get("jobId")).isEqualTo(id);
            assertThat(result.get("jobReused")).isEqualTo(true);
            assertThat(result.get("outputRows")).isEqualTo(7L);
        }

        List<LoggedRequest> posts = wm.findAll(postRequestedFor(urlPathEqualTo(JOBS)));
        assertThat(posts).hasSize(1);
        assertThat(posts.get(0).getBodyAsString()).contains("\"jobId\":\"" + id + "\"");
    }

    @Test
    void aFailedEarlierJobMovesTheRetryToTheNextIdOfTheKey() {
        String first = job("l", "load-key", 0);
        String second = job("l", "load-key", 1);
        wm.stubFor(createJobWithId(first).willReturn(error(409, "duplicate", "Already Exists: Job " + first)));
        wm.stubFor(getJobWithId(first)
                .willReturn(foundJob(
                        "DONE", "load", MINIMAL, jobError("backendError", "gs://bucket/o1.json", "try again"))));
        wm.stubFor(createJobWithId(second).willReturn(createdJob("DONE", "load", loadStatistics(), null)));
        try (BigqueryConnectionRegistry registry = registry(null)) {
            Map<String, Object> result = run(registry, BigqueryAction.LOAD, loadParams());

            assertThat(result.get("jobId")).isEqualTo(second);
            assertThat(result.get("jobReused")).isEqualTo(false);
        }
    }

    @Test
    void everyJobIdOfAKeyFailingIsAnErrorNotALoop() {
        wm.stubFor(createJob().willReturn(error(409, "duplicate", "Already Exists: Job x")));
        wm.stubFor(getJob().willReturn(foundJob("DONE", "load", MINIMAL, jobError("backendError", "x", "failed"))));
        try (BigqueryConnectionRegistry registry = registry(null)) {
            assertThatThrownBy(() -> run(registry, BigqueryAction.LOAD, loadParams()))
                    .hasMessageContaining("the 10 job ids of this idempotency key all ended with an error");
        }
        assertThat(wm.findAll(postRequestedFor(urlPathEqualTo(JOBS)))).hasSize(10);
    }

    @Test
    void insertIdsAreDerivedFromTheKeyAndThePositionAndStableAcrossRetries() {
        wm.stubFor(insertAll("sales", "orders")
                .willReturn(json(200, "{\"kind\":\"bigquery#tableDataInsertAllResponse\"}")));
        Map<String, Object> params = new HashMap<>();
        params.put("dataset", "sales");
        params.put("table", "orders");
        params.put("rows", List.of(Map.of("id", 1), Map.of("id", 2)));
        params.put("idempotencyKey", "insert-key");
        try (BigqueryConnectionRegistry registry = registry(null)) {
            Map<String, Object> first = run(registry, BigqueryAction.INSERT, params);
            Map<String, Object> repeat = run(registry, BigqueryAction.INSERT, params);
            params.put("idempotencyKey", "another-key");
            Map<String, Object> other = run(registry, BigqueryAction.INSERT, params);

            assertThat(repeat.get("insertIdPrefix")).isEqualTo(first.get("insertIdPrefix"));
            assertThat(other.get("insertIdPrefix")).isNotEqualTo(first.get("insertIdPrefix"));
            String prefix = (String) first.get("insertIdPrefix");
            List<LoggedRequest> posts = wm.findAll(postRequestedFor(urlPathMatching(".*/insertAll")));
            assertThat(posts).hasSize(3);
            assertThat(posts.get(0).getBodyAsString()).isEqualTo(posts.get(1).getBodyAsString());
            assertThat(posts.get(0).getBodyAsString())
                    .contains("\"insertId\":\"" + prefix + "-0\"")
                    .contains("\"insertId\":\"" + prefix + "-1\"")
                    .contains("\"skipInvalidRows\":false")
                    .contains("\"ignoreUnknownValues\":false");
        }
    }

    // ------------------------------------------------------------------------------------------ failures

    @Test
    void rowsBigQueryRejectsFailWithRowReasonAndLocation() {
        wm.stubFor(
                insertAll("sales", "orders")
                        .willReturn(
                                json(
                                        200,
                                        "{\"kind\":\"bigquery#tableDataInsertAllResponse\",\"insertErrors\":[{\"index\":1,\"errors\":["
                                                + "{\"reason\":\"invalid\",\"location\":\"amount\",\"message\":\"no such field: amount\"}]}]}")));
        Map<String, Object> params = new HashMap<>();
        params.put("dataset", "sales");
        params.put("table", "orders");
        params.put("rows", List.of(Map.of("id", 1), Map.of("id", 2, "amount", 3)));
        params.put("idempotencyKey", "k");
        try (BigqueryConnectionRegistry registry = registry(null)) {
            assertThatThrownBy(() -> run(registry, BigqueryAction.INSERT, params))
                    .isInstanceOfSatisfying(BigqueryJobException.class, e -> {
                        assertThat(e.getReason()).isEqualTo("invalid");
                        assertThat(e.getErrorLocation()).isEqualTo("amount");
                        assertThat(e.getMessage())
                                .contains("insert into sales.orders failed: 1 row(s) were rejected")
                                .contains("row 1: reason=invalid location=amount message=no such field: amount");
                    });
        }
    }

    @Test
    void aRateLimitIsRetriedAndThenSucceeds() {
        wm.stubFor(createJob()
                .inScenario("rate")
                .whenScenarioStateIs(com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED)
                .willReturn(error(429, "rateLimitExceeded", "Exceeded rate limits"))
                .willSetStateTo("recovered"));
        wm.stubFor(createJob()
                .inScenario("rate")
                .whenScenarioStateIs("recovered")
                .willReturn(createdJob("DONE", "load", loadStatistics(), null)));
        try (BigqueryConnectionRegistry registry = registry(c -> c.setMaxRetries(2))) {
            Map<String, Object> result = run(registry, BigqueryAction.LOAD, loadParams());

            assertThat(result.get("outputRows")).isEqualTo(7L);
        }
        assertThat(wm.findAll(postRequestedFor(urlPathEqualTo(JOBS)))).hasSize(2);
    }

    @Test
    void aServerErrorFailsTheCallAfterTheConfiguredRetriesAndNoMore() {
        wm.stubFor(createJob().willReturn(error(503, "backendError", "Service unavailable")));
        try (BigqueryConnectionRegistry registry = registry(c -> c.setMaxRetries(2))) {
            assertThatThrownBy(() -> run(registry, BigqueryAction.LOAD, loadParams()))
                    .isInstanceOf(BigqueryConnectorException.class)
                    .isNotInstanceOf(BigqueryJobException.class)
                    .hasMessageContaining("load failed (job " + job("l", "load-key", 0) + ")")
                    .hasMessageContaining("HTTP 503")
                    .hasMessageContaining("reason=backendError");
        }
        assertThat(wm.findAll(postRequestedFor(urlPathEqualTo(JOBS)))).hasSize(3);
    }

    @Test
    void aClientErrorIsNotRetried() {
        wm.stubFor(createJob().willReturn(error(403, "accessDenied", "Access Denied: Project test-project")));
        try (BigqueryConnectionRegistry registry = registry(c -> c.setMaxRetries(3))) {
            assertThatThrownBy(() -> run(registry, BigqueryAction.LOAD, loadParams()))
                    .hasMessageContaining("HTTP 403")
                    .hasMessageContaining("reason=accessDenied");
        }
        assertThat(wm.findAll(postRequestedFor(urlPathEqualTo(JOBS)))).hasSize(1);
    }

    @Test
    void aStalledServerFailsTheCallWithinTheReadTimeout() {
        wm.stubFor(createJob()
                .willReturn(createdJob("DONE", "load", loadStatistics(), null).withFixedDelay(3000)));
        try (BigqueryConnectionRegistry registry = registry(c -> c.setReadTimeout(Duration.ofMillis(400)))) {
            long start = System.nanoTime();

            assertThatThrownBy(() -> run(registry, BigqueryAction.LOAD, loadParams()))
                    .isInstanceOf(BigqueryConnectorException.class)
                    .hasMessageContaining("load failed");

            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(2500));
        }
    }

    @Test
    void aJobThatRunsPastTheTimeoutIsCancelledAndFailsTheCall() {
        wm.stubFor(createJob().willReturn(createdJob("RUNNING", "load", MINIMAL, null)));
        wm.stubFor(getJob().willReturn(foundJob("RUNNING", "load", MINIMAL, null)));
        wm.stubFor(cancelJob()
                .willReturn(json(
                        200,
                        "{\"kind\":\"bigquery#jobCancelResponse\",\"job\":"
                                + RestStubs.job("x", "RUNNING", "load", MINIMAL, null) + "}")));
        Map<String, Object> params = loadParams();
        params.put("timeout", "PT1S");
        try (BigqueryConnectionRegistry registry = registry(null)) {
            long start = System.nanoTime();

            assertThatThrownBy(() -> run(registry, BigqueryAction.LOAD, params))
                    .isInstanceOf(BigqueryConnectorException.class)
                    .hasMessageContaining("job " + job("l", "load-key", 0) + " did not finish within the job timeout")
                    .hasMessageContaining("the job was cancelled");

            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
        }
        wm.verify(1, postRequestedFor(urlPathMatching(JOBS + "/.*/cancel")));
    }

    @Test
    void aTimeoutAboveTheMaxCallDurationIsRefused() {
        Map<String, Object> params = loadParams();
        params.put("timeout", "PT11S");
        try (BigqueryConnectionRegistry registry = registry(null)) {
            assertThatThrownBy(() -> run(registry, BigqueryAction.LOAD, params))
                    .hasMessageContaining("timeout must be positive and at most max-call-duration (PT10S), was PT11S");
        }
        assertThat(wm.getAllServeEvents()).isEmpty();
    }

    // ------------------------------------------------------------------------------------------ result reading

    @Test
    void resultValuesOfEveryTypeBecomeJavaValues() {
        wm.stubFor(createJob().willReturn(createdJob("DONE", "query", queryStatistics(), null)));
        String schema = "{\"name\":\"i\",\"type\":\"INTEGER\"},{\"name\":\"f\",\"type\":\"FLOAT\"},"
                + "{\"name\":\"b\",\"type\":\"BOOLEAN\"},{\"name\":\"s\",\"type\":\"STRING\"},"
                + "{\"name\":\"n\",\"type\":\"NUMERIC\"},{\"name\":\"t1\",\"type\":\"TIMESTAMP\"},"
                + "{\"name\":\"t2\",\"type\":\"TIMESTAMP\"},{\"name\":\"d\",\"type\":\"DATE\"},"
                + "{\"name\":\"y\",\"type\":\"BYTES\"},{\"name\":\"nul\",\"type\":\"STRING\"},"
                + "{\"name\":\"arr\",\"type\":\"INTEGER\",\"mode\":\"REPEATED\"},"
                + "{\"name\":\"rec\",\"type\":\"RECORD\",\"fields\":[{\"name\":\"a\",\"type\":\"INTEGER\"},"
                + "{\"name\":\"tags\",\"type\":\"STRING\",\"mode\":\"REPEATED\"}]}";
        String row =
                "{\"f\":[{\"v\":\"9007199254740993\"},{\"v\":\"2.5\"},{\"v\":\"true\"},{\"v\":\"a \\\"quoted\\\" line\\n\"},"
                        + "{\"v\":\"12345678901234567890.123456789\"},{\"v\":\"1772600767000000\"},{\"v\":\"1.772600767123456E9\"},"
                        + "{\"v\":\"2026-03-04\"},{\"v\":\"AQID\"},{\"v\":null},"
                        + "{\"v\":[{\"v\":\"1\"},{\"v\":\"2\"}]},"
                        + "{\"v\":{\"f\":[{\"v\":\"7\"},{\"v\":[{\"v\":\"x\"},{\"v\":\"y\"}]}]}}]}";
        wm.stubFor(queryResults().willReturn(results("1", schema, row)));
        try (BigqueryConnectionRegistry registry = registry(null)) {
            Map<String, Object> result = run(registry, BigqueryAction.QUERY, Map.of("query", "SELECT ..."));

            assertThat(result.get("rowsJson"))
                    .isEqualTo("[{\"i\":9007199254740993,\"f\":2.5,\"b\":true,\"s\":\"a \\\"quoted\\\" line\\n\","
                            + "\"n\":\"12345678901234567890.123456789\",\"t1\":\"2026-03-04T05:06:07Z\","
                            + "\"t2\":\"2026-03-04T05:06:07.123456Z\",\"d\":\"2026-03-04\",\"y\":\"AQID\",\"nul\":null,"
                            + "\"arr\":[1,2],\"rec\":{\"a\":7,\"tags\":[\"x\",\"y\"]}}]");
        }
    }

    @Test
    void theResultAnswerCapIsExactAtTheBoundary() {
        wm.stubFor(createJob().willReturn(createdJob("DONE", "query", queryStatistics(), null)));
        String head = "{\"jobComplete\":true,\"totalRows\":\"0\",\"pad\":\"";
        String tail = "\"}";
        long cap = 16L << 20;
        int padAtCap = (int) (cap - head.length() - tail.length());
        try (BigqueryConnectionRegistry registry = registry(null)) {
            wm.stubFor(queryResults().willReturn(json(200, head + "x".repeat(padAtCap) + tail)));
            assertThat(run(registry, BigqueryAction.QUERY, Map.of("query", "SELECT 1"))
                            .get("rowCount"))
                    .isEqualTo(0);

            wm.stubFor(queryResults().willReturn(json(200, head + "x".repeat(padAtCap + 1) + tail)));
            assertThatThrownBy(() -> run(registry, BigqueryAction.QUERY, Map.of("query", "SELECT 1")))
                    .hasMessageContaining("is longer than " + cap + " bytes");
        }
    }

    @Test
    void anErrorWhileReadingTheResultNamesTheJob() {
        wm.stubFor(createJob().willReturn(createdJob("DONE", "query", queryStatistics(), null)));
        wm.stubFor(queryResults().willReturn(error(404, "notFound", "Not found: Job " + PROJECT + ":EU.x")));
        try (BigqueryConnectionRegistry registry = registry(null)) {
            assertThatThrownBy(() -> run(registry, BigqueryAction.QUERY, Map.of("query", "SELECT 1")))
                    .hasMessageContaining("reading the result rows of job operaton-q-")
                    .hasMessageContaining("HTTP 404 reason=notFound");
        }
    }

    @Test
    void theRowLimitIsExactAtTheBoundaryOverTheWire() {
        wm.stubFor(createJob().willReturn(createdJob("DONE", "query", queryStatistics(), null)));
        wm.stubFor(queryResults()
                .willReturn(results(
                        "3",
                        "{\"name\":\"n\",\"type\":\"INTEGER\"}",
                        "{\"f\":[{\"v\":\"1\"}]},{\"f\":[{\"v\":\"2\"}]},{\"f\":[{\"v\":\"3\"}]}")));
        try (BigqueryConnectionRegistry registry = registry(null)) {
            Map<String, Object> three = new HashMap<>();
            three.put("query", "SELECT n");
            three.put("maxRows", 3);
            assertThat(run(registry, BigqueryAction.QUERY, three).get("rowCount"))
                    .isEqualTo(3);

            Map<String, Object> two = new HashMap<>(three);
            two.put("maxRows", 2);
            assertThatThrownBy(() -> run(registry, BigqueryAction.QUERY, two))
                    .hasMessageContaining("returned more than 2 rows (3 in total)");
            two.put("truncate", true);
            Map<String, Object> truncated = run(registry, BigqueryAction.QUERY, two);
            assertThat(truncated.get("rowsJson")).isEqualTo("[{\"n\":1},{\"n\":2}]");
            assertThat(truncated.get("truncated")).isEqualTo(true);
            assertThat(truncated.get("totalRows")).isEqualTo(3L);
        }
    }
}
