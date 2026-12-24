/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.JOBS;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.PROJECT;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.cancelJob;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.config;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.createJob;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.createJobWithId;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.createdJob;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.error;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.foundJob;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.getJob;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.getJobWithId;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.insertAll;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.jobError;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.json;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.loadStatistics;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.queryResults;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.queryStatistics;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.results;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.startServer;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.verifyNoUnmatchedAndReset;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import io.github.kthoms.operaton.connector.bigquery.internal.BigqueryAction;
import io.github.kthoms.operaton.connector.bigquery.internal.CallContext;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The connector against a protocol-level stub of the BigQuery REST API (WireMock, TEST-6): what the emulator does not
 * offer (load jobs from Cloud Storage, job conflicts, quota and server errors, stalls, the request bodies) with
 * fixtures written from the API reference.
 */
class RestContractTest {

    static final WireMockServer wm = startServer();

    private static final String MINIMAL = "{\"creationTime\":\"1\"}";

    @AfterEach
    void reset() {
        verifyNoUnmatchedAndReset(wm);
    }

    @AfterAll
    static void stop() {
        wm.stop();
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

    /** The fingerprint of {@link #loadParams()}: the documented defaults. */
    private static final String DEFAULT_LOAD = BigqueryConnection.loadFingerprint(
            com.google.cloud.bigquery.TableId.of(PROJECT, "sales", "orders"),
            List.of("gs://bucket/o*.json"),
            "NEWLINE_DELIMITED_JSON",
            null,
            com.google.cloud.bigquery.JobInfo.WriteDisposition.WRITE_APPEND,
            com.google.cloud.bigquery.JobInfo.CreateDisposition.CREATE_NEVER,
            false,
            null);

    private static String job(String kind, String key, String fingerprint, int attempt) {
        return BigqueryConnection.jobIdBase(kind, key, fingerprint) + "-" + attempt;
    }

    private static String loadJob(int attempt) {
        return job("l", "load-key", DEFAULT_LOAD, attempt);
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
        String q1 = job(
                "q",
                "q1",
                BigqueryConnection.queryFingerprint(
                        (String) params.get("query"),
                        io.github.kthoms.operaton.connector.bigquery.internal.QueryParameters.of(
                                "bigquery-query", params.get("parameters")),
                        "sales"),
                0);
        try (BigqueryConnectionRegistry registry = registry(c -> c.setDefaultDataset("sales"))) {
            Map<String, Object> result = run(registry, BigqueryAction.QUERY, params);

            assertThat(result.get("rowsJson")).isEqualTo("[{\"n\":1}]");
            assertThat(result.get("jobId")).isEqualTo(q1);
            assertThat(result.get("bytesProcessed")).isEqualTo(1048576L);
            assertThat(result.get("bytesBilled")).isEqualTo(10485760L);
            assertThat(result.get("cacheHit")).isEqualTo(false);
            assertThat(result.get("statementType")).isEqualTo("SELECT");
        }

        wm.verify(postRequestedFor(urlPathEqualTo(JOBS))
                .withRequestBody(matchingJsonPath("$.jobReference.jobId", equalTo(q1)))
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
        String csvJob = job(
                "l",
                "load-key",
                BigqueryConnection.loadFingerprint(
                        com.google.cloud.bigquery.TableId.of(PROJECT, "sales", "orders"),
                        List.of("gs://bucket/o*.json"),
                        "CSV",
                        1,
                        com.google.cloud.bigquery.JobInfo.WriteDisposition.WRITE_TRUNCATE,
                        com.google.cloud.bigquery.JobInfo.CreateDisposition.CREATE_IF_NEEDED,
                        true,
                        2),
                0);
        assertThat(csvJob).isNotEqualTo(loadJob(0));
        try (BigqueryConnectionRegistry registry = registry(c -> c.setAllowWriteTruncate(true))) {
            Map<String, Object> result = run(registry, BigqueryAction.LOAD, params);

            assertThat(result.get("jobId")).isEqualTo(csvJob);
            assertThat(result.get("outputRows")).isEqualTo(7L);
            assertThat(result.get("outputBytes")).isEqualTo(700L);
            assertThat(result.get("badRecords")).isEqualTo(0L);
            assertThat(result.get("jobReused")).isEqualTo(false);
        }

        wm.verify(postRequestedFor(urlPathEqualTo(JOBS))
                .withRequestBody(matchingJsonPath("$.jobReference.jobId", equalTo(csvJob)))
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
                        assertThat(e.getJobId()).isEqualTo(loadJob(0));
                        assertThat(e.getReason()).isEqualTo("invalid");
                        assertThat(e.getErrorLocation()).isEqualTo("gs://bucket/o1.json");
                        assertThat(e.getMessage())
                                .contains("load failed: job " + loadJob(0))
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

            assertThat(result.get("jobId")).isEqualTo(loadJob(0));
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
        String id = loadJob(0);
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
        String first = loadJob(0);
        String second = loadJob(1);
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
            assertThat(insertIds(posts.get(0))).hasSize(2).allMatch(id -> id.matches(prefix + "-[0-9a-f]{24}-[01]"));
            assertThat(posts.get(0).getBodyAsString())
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
                    .hasMessageContaining("load failed (job " + loadJob(0) + ")")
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
                    .hasMessageContaining("job " + loadJob(0) + " did not finish within the job timeout")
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

    // ------------------------------------------------------------------------------------------ request fingerprints

    private static Map<String, Object> customerQuery(int customer) {
        Map<String, Object> params = new HashMap<>();
        params.put("query", "SELECT total FROM sales.totals WHERE customer = @customer");
        params.put("parameters", Map.of("customer", customer));
        params.put("idempotencyKey", "month-2026-01");
        return params;
    }

    private static com.github.tomakehurst.wiremock.client.MappingBuilder queryResultsOf(String jobId) {
        return get(urlPathEqualTo("/bigquery/v2/projects/" + PROJECT + "/queries/" + jobId));
    }

    @Test
    void theSameKeyWithTheSameRequestReusesTheJobAndWithOtherParametersStartsItsOwn() {
        String schema = "{\"name\":\"total\",\"type\":\"INTEGER\"}";
        try (BigqueryConnectionRegistry registry = registry(null)) {
            wm.stubFor(createJob().willReturn(createdJob("DONE", "query", queryStatistics(), null)));
            wm.stubFor(queryResults().willReturn(results("1", schema, "{\"f\":[{\"v\":\"100\"}]}")));
            Map<String, Object> first = run(registry, BigqueryAction.QUERY, customerQuery(1));
            String firstJob = (String) first.get("jobId");
            assertThat(first.get("jobReused")).isEqualTo(false);
            assertThat(first.get("rowsJson")).isEqualTo("[{\"total\":100}]");

            // BigQuery now knows the first job: a create with its id answers 409, any other id creates a new job
            wm.resetAll();
            wm.stubFor(createJob().willReturn(createdJob("DONE", "query", queryStatistics(), null)));
            wm.stubFor(createJobWithId(firstJob).willReturn(error(409, "duplicate", "Already Exists: Job x")));
            wm.stubFor(getJobWithId(firstJob).willReturn(foundJob("DONE", "query", queryStatistics(), null)));
            wm.stubFor(queryResults().willReturn(results("1", schema, "{\"f\":[{\"v\":\"200\"}]}")));
            wm.stubFor(queryResultsOf(firstJob).willReturn(results("1", schema, "{\"f\":[{\"v\":\"100\"}]}")));

            Map<String, Object> retry = run(registry, BigqueryAction.QUERY, customerQuery(1));
            assertThat(retry.get("jobId")).isEqualTo(firstJob);
            assertThat(retry.get("jobReused")).isEqualTo(true);
            assertThat(retry.get("rowsJson")).isEqualTo("[{\"total\":100}]");

            Map<String, Object> other = run(registry, BigqueryAction.QUERY, customerQuery(2));
            assertThat((String) other.get("jobId"))
                    .isNotEqualTo(firstJob)
                    .startsWith(BigqueryConnection.jobIdKeyPrefix("q", "month-2026-01") + "-")
                    .endsWith("-0");
            assertThat(other.get("jobReused")).isEqualTo(false);
            assertThat(other.get("rowsJson")).isEqualTo("[{\"total\":200}]");
        }
        // the third call created its own job, the second created none
        assertThat(wm.findAll(postRequestedFor(urlPathEqualTo(JOBS)))).hasSize(2);
    }

    @Test
    void theSameKeyWithAnotherLoadRequestStartsItsOwnJob() {
        wm.stubFor(createJob().willReturn(createdJob("DONE", "load", loadStatistics(), null)));
        try (BigqueryConnectionRegistry registry = registry(c -> c.setAllowWriteTruncate(true))) {
            Map<String, Object> first = run(registry, BigqueryAction.LOAD, loadParams());
            Map<String, Object> same = run(registry, BigqueryAction.LOAD, loadParams());
            Map<String, Object> otherSource = loadParams();
            otherSource.put("sourceUris", "gs://bucket/other*.json");
            Map<String, Object> otherTable = loadParams();
            otherTable.put("table", "returns");
            Map<String, Object> truncating = loadParams();
            truncating.put("writeDisposition", "WRITE_TRUNCATE");

            assertThat(same.get("jobId")).isEqualTo(first.get("jobId")).isEqualTo(loadJob(0));
            assertThat(java.util.Set.of(
                            first.get("jobId"),
                            run(registry, BigqueryAction.LOAD, otherSource).get("jobId"),
                            run(registry, BigqueryAction.LOAD, otherTable).get("jobId"),
                            run(registry, BigqueryAction.LOAD, truncating).get("jobId")))
                    .hasSize(4);
        }
    }

    @Test
    void insertIdsDeriveFromTheRowContentSoOtherRowsUnderTheSameKeyAreNeverDeduplicated() {
        wm.stubFor(insertAll("sales", "orders")
                .willReturn(json(200, "{\"kind\":\"bigquery#tableDataInsertAllResponse\"}")));
        Map<String, Object> params = new HashMap<>();
        params.put("dataset", "sales");
        params.put("table", "orders");
        params.put("idempotencyKey", "insert-key");
        try (BigqueryConnectionRegistry registry = registry(null)) {
            params.put("rows", List.of(Map.of("id", 1, "amount", 10), Map.of("id", 2)));
            run(registry, BigqueryAction.INSERT, params);
            // the same content in another key order is the same row
            Map<String, Object> reordered = new java.util.LinkedHashMap<>();
            reordered.put("amount", 10);
            reordered.put("id", 1);
            params.put("rows", List.of(reordered, Map.of("id", 2)));
            run(registry, BigqueryAction.INSERT, params);
            params.put("rows", List.of(Map.of("id", 3), Map.of("id", 4)));
            run(registry, BigqueryAction.INSERT, params);
        }
        List<LoggedRequest> posts = wm.findAll(postRequestedFor(urlPathMatching(".*/insertAll")));
        assertThat(posts).hasSize(3);
        List<String> first = insertIds(posts.get(0));
        List<String> repeat = insertIds(posts.get(1));
        List<String> other = insertIds(posts.get(2));
        assertThat(repeat).isEqualTo(first);
        assertThat(first).doesNotHaveDuplicates();
        assertThat(other).hasSize(2).doesNotContainAnyElementsOf(first);
        assertThat(other.get(0)).endsWith("-0");
        assertThat(other.get(1)).endsWith("-1");
    }

    private static List<String> insertIds(LoggedRequest request) {
        List<String> ids = new java.util.ArrayList<>();
        for (com.google.gson.JsonElement row : com.google.gson.JsonParser.parseString(request.getBodyAsString())
                .getAsJsonObject()
                .getAsJsonArray("rows")) {
            ids.add(row.getAsJsonObject().get("insertId").getAsString());
        }
        return ids;
    }

    // ------------------------------------------------------------------------------------------ job location

    @Test
    void theReuseOfAnEarlierJobAsksForItInTheConfiguredLocation() {
        String id = loadJob(0);
        wm.stubFor(createJob().willReturn(error(409, "duplicate", "Already Exists: Job " + PROJECT + ":EU." + id)));
        wm.stubFor(getJobWithId(id).willReturn(foundJob("DONE", "load", loadStatistics(), null)));
        try (BigqueryConnectionRegistry registry = registry(null)) {
            assertThat(run(registry, BigqueryAction.LOAD, loadParams()).get("jobReused"))
                    .isEqualTo(true);
        }
        // every look-up of the job (the SDK's own after the conflict, and the connector's) names the location
        List<LoggedRequest> lookups = wm.findAll(getRequestedFor(urlPathEqualTo(JOBS + "/" + id)));
        assertThat(lookups).isNotEmpty();
        assertThat(lookups)
                .allSatisfy(r ->
                        assertThat(r.queryParameter("location").firstValue()).isEqualTo("EU"));
    }

    @Test
    void withoutAConfiguredLocationTheReuseTakesTheLocationFromBigQuerysConflictAnswer() {
        String id = loadJob(0);
        wm.stubFor(createJob()
                .willReturn(error(409, "duplicate", "Already Exists: Job " + PROJECT + ":europe-west3." + id)));
        wm.stubFor(getJobWithId(id).willReturn(foundJob("DONE", "load", loadStatistics(), null)));
        try (BigqueryConnectionRegistry registry = registry(c -> c.setLocation(null))) {
            assertThat(run(registry, BigqueryAction.LOAD, loadParams()).get("jobReused"))
                    .isEqualTo(true);
        }
        wm.verify(
                1,
                getRequestedFor(urlPathEqualTo(JOBS + "/" + id)).withQueryParam("location", equalTo("europe-west3")));
    }

    @Test
    void withoutAnyKnownLocationAnUnfoundEarlierJobNamesTheLocationSetting() {
        String id = loadJob(0);
        wm.stubFor(createJob().willReturn(error(409, "duplicate", "Already Exists")));
        wm.stubFor(getJobWithId(id).willReturn(error(404, "notFound", "Not found: Job " + id)));
        try (BigqueryConnectionRegistry registry = registry(c -> c.setLocation(null))) {
            assertThatThrownBy(() -> run(registry, BigqueryAction.LOAD, loadParams()))
                    .isInstanceOf(BigqueryConnectorException.class)
                    .hasMessageContaining("job " + id + " exists from an earlier run")
                    .hasMessageContaining("set 'location' of connection 'test'");
        }
    }

    @Test
    void aKeylessCreateRepeatedAfterALostAnswerReusesItsOwnJob() {
        wm.stubFor(createJob()
                .inScenario("lost")
                .whenScenarioStateIs(com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED)
                .willReturn(error(503, "backendError", "unavailable"))
                .willSetStateTo("created"));
        wm.stubFor(createJob()
                .inScenario("lost")
                .whenScenarioStateIs("created")
                .willReturn(error(409, "duplicate", "Already Exists: Job " + PROJECT + ":EU.x")));
        wm.stubFor(getJob().willReturn(foundJob("DONE", "query", queryStatistics(), null)));
        wm.stubFor(queryResults()
                .willReturn(results("1", "{\"name\":\"n\",\"type\":\"INTEGER\"}", "{\"f\":[{\"v\":\"1\"}]}")));
        try (BigqueryConnectionRegistry registry = registry(c -> c.setMaxRetries(1))) {
            Map<String, Object> result = run(registry, BigqueryAction.QUERY, Map.of("query", "SELECT 1 AS n"));

            assertThat(result.get("jobReused")).isEqualTo(true);
            assertThat(result.get("rowsJson")).isEqualTo("[{\"n\":1}]");
        }
        List<LoggedRequest> posts = wm.findAll(postRequestedFor(urlPathEqualTo(JOBS)));
        assertThat(posts).hasSize(2);
        assertThat(posts.get(1).getBodyAsString()).contains(jobIdOf(posts.get(0)));
    }

    private static String jobIdOf(LoggedRequest request) {
        java.util.regex.Matcher m =
                java.util.regex.Pattern.compile("\"jobId\":\"([^\"]+)\"").matcher(request.getBodyAsString());
        assertThat(m.find()).isTrue();
        return m.group(1);
    }

    @Test
    void aConflictWhoseJobIsNotFoundInTheKnownLocationSaysTheLocationMayBeWrong() {
        String id = loadJob(0);
        wm.stubFor(createJob().willReturn(error(409, "duplicate", "Already Exists: Job " + id)));
        wm.stubFor(getJobWithId(id).willReturn(error(404, "notFound", "Not found: Job " + id)));
        try (BigqueryConnectionRegistry registry = registry(null)) {
            assertThatThrownBy(() -> run(registry, BigqueryAction.LOAD, loadParams()))
                    .isInstanceOf(BigqueryConnectorException.class)
                    .hasMessageContaining("job " + id + " already exists")
                    .hasMessageContaining("may belong to another location");
        }
    }

    @Test
    void anAnswerWithResultRowsThatIsNotJsonOrNotAnObjectOrNotCompleteFailsNamingWhatWasWrong() {
        wm.stubFor(createJob().willReturn(createdJob("DONE", "query", queryStatistics(), null)));
        try (BigqueryConnectionRegistry registry = registry(null)) {
            wm.stubFor(queryResults().willReturn(json(200, "{\"jobComplete\": ")));
            assertThatThrownBy(() -> run(registry, BigqueryAction.QUERY, Map.of("query", "SELECT 1")))
                    .hasMessageContaining("is not valid JSON");

            wm.stubFor(queryResults().willReturn(json(200, "[1,2]")));
            assertThatThrownBy(() -> run(registry, BigqueryAction.QUERY, Map.of("query", "SELECT 1")))
                    .hasMessageContaining("is not a JSON object");

            wm.stubFor(queryResults().willReturn(json(200, "this is not json")));
            assertThatThrownBy(() -> run(registry, BigqueryAction.QUERY, Map.of("query", "SELECT 1")))
                    .hasMessageMatching("(?s).*is not (valid JSON|a JSON object).*");

            wm.stubFor(queryResults().willReturn(json(200, "{\"jobComplete\":false}")));
            assertThatThrownBy(() -> run(registry, BigqueryAction.QUERY, Map.of("query", "SELECT 1")))
                    .hasMessageContaining("reports job")
                    .hasMessageContaining("as not complete");
        }
    }

    // ------------------------------------------------------------------------------------------ Retry-After

    @Test
    void aJobCreateAnsweredWithRetryAfterWaitsThatLongThenSucceeds() {
        wm.stubFor(createJob()
                .inScenario("retry-after")
                .whenScenarioStateIs(com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED)
                .willReturn(
                        error(429, "rateLimitExceeded", "Exceeded rate limits").withHeader("Retry-After", "1"))
                .willSetStateTo("recovered"));
        wm.stubFor(createJob()
                .inScenario("retry-after")
                .whenScenarioStateIs("recovered")
                .willReturn(createdJob("DONE", "load", loadStatistics(), null)));
        try (BigqueryConnectionRegistry registry = registry(c -> c.setMaxRetries(1))) {
            long start = System.nanoTime();
            assertThat(run(registry, BigqueryAction.LOAD, loadParams()).get("outputRows"))
                    .isEqualTo(7L);
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThanOrEqualTo(Duration.ofMillis(950));
        }
    }

    @Test
    void aRetryAfterBeyondTheCallBudgetFailsFastInsteadOfSleeping() {
        wm.stubFor(createJob()
                .willReturn(
                        error(429, "rateLimitExceeded", "Exceeded rate limits").withHeader("Retry-After", "60")));
        try (BigqueryConnectionRegistry registry = registry(c -> {
            c.setMaxRetries(3);
            // above the Retry-After, so it is the call budget that refuses the wait
            c.setMaxRetryWait(Duration.ofMinutes(5));
        })) {
            long start = System.nanoTime();
            assertThatThrownBy(() -> run(registry, BigqueryAction.LOAD, loadParams()))
                    .isInstanceOf(BigqueryConnectorException.class)
                    .hasMessageContaining("load failed (HTTP 429 rateLimitExceeded)")
                    .hasMessageContaining("BigQuery asked to wait 60000 ms before the next attempt (Retry-After)")
                    .hasMessageContaining("so it is not retried");
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(3));
        }
        assertThat(wm.findAll(postRequestedFor(urlPathEqualTo(JOBS)))).hasSize(1);
    }

    @Test
    void aRetryAfterAtMaxRetryWaitIsHonouredAndOneSecondAboveItFailsAtOnce() {
        wm.stubFor(createJob()
                .inScenario("limit")
                .whenScenarioStateIs(com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED)
                .willReturn(
                        error(429, "rateLimitExceeded", "Exceeded rate limits").withHeader("Retry-After", "2"))
                .willSetStateTo("recovered"));
        wm.stubFor(createJob()
                .inScenario("limit")
                .whenScenarioStateIs("recovered")
                .willReturn(createdJob("DONE", "load", loadStatistics(), null)));
        try (BigqueryConnectionRegistry registry = registry(c -> {
            c.setMaxRetries(1);
            c.setMaxRetryWait(Duration.ofSeconds(2));
        })) {
            long start = System.nanoTime();
            assertThat(run(registry, BigqueryAction.LOAD, loadParams()).get("outputRows"))
                    .isEqualTo(7L);
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThanOrEqualTo(Duration.ofMillis(1950));
        }
        wm.resetAll();

        wm.stubFor(createJob()
                .willReturn(
                        error(429, "rateLimitExceeded", "Exceeded rate limits").withHeader("Retry-After", "3")));
        try (BigqueryConnectionRegistry registry = registry(c -> {
            c.setMaxRetries(3);
            c.setMaxRetryWait(Duration.ofSeconds(2));
        })) {
            long start = System.nanoTime();
            assertThatThrownBy(() -> run(registry, BigqueryAction.LOAD, loadParams()))
                    .isInstanceOf(BigqueryConnectorException.class)
                    .isNotInstanceOf(org.operaton.bpm.engine.delegate.BpmnError.class)
                    .hasMessageContaining("BigQuery asked to wait 3000 ms before the next attempt (Retry-After)")
                    .hasMessageContaining("more than max-retry-wait (2000 ms)");
            // no sleep: the job retry of the engine takes over
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(1500));
        }
        assertThat(wm.findAll(postRequestedFor(urlPathEqualTo(JOBS)))).hasSize(1);
    }

    @Test
    void aResultPageRetryAfterAboveMaxRetryWaitFailsAtOnce() {
        wm.stubFor(createJob().willReturn(createdJob("DONE", "query", queryStatistics(), null)));
        wm.stubFor(queryResults()
                .willReturn(error(503, "backendError", "Service unavailable").withHeader("Retry-After", "3")));
        try (BigqueryConnectionRegistry registry = registry(c -> {
            c.setMaxRetries(3);
            c.setMaxRetryWait(Duration.ofSeconds(2));
        })) {
            long start = System.nanoTime();
            assertThatThrownBy(() -> run(registry, BigqueryAction.QUERY, Map.of("query", "SELECT 1")))
                    .isInstanceOf(BigqueryConnectorException.class)
                    .hasMessageContaining("reading the result rows of job operaton-q-")
                    .hasMessageContaining("more than max-retry-wait (2000 ms)");
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(1500));
        }
        assertThat(wm.findAll(getRequestedFor(urlPathMatching(".*/queries/.*"))))
                .hasSize(1);
    }

    @Test
    void aBodyThatTricklesInEndsTheCallAtMaxCallDuration() {
        wm.stubFor(createJob().willReturn(createdJob("DONE", "query", queryStatistics(), null)));
        // forty chunks, one every 200 ms: each chunk is well inside the read timeout, the whole body takes 8 s
        wm.stubFor(queryResults()
                .willReturn(results("1", "{\"name\":\"n\",\"type\":\"INTEGER\"}", "{\"f\":[{\"v\":\"1\"}]}")
                        .withChunkedDribbleDelay(40, 8000)));
        try (BigqueryConnectionRegistry registry = registry(c -> {
            c.setJobTimeout(Duration.ofSeconds(1));
            c.setMaxCallDuration(Duration.ofSeconds(2));
            c.setReadTimeout(Duration.ofSeconds(2));
        })) {
            long start = System.nanoTime();
            assertThatThrownBy(() -> run(registry, BigqueryAction.QUERY, Map.of("query", "SELECT 1 AS n")))
                    .isInstanceOf(BigqueryConnectorException.class)
                    .hasMessageContaining("max-call-duration ran out while reading the result rows");
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
        }
    }

    @Test
    void aResultPageAnsweredWithRetryAfterWaitsThatLongThenSucceeds() {
        wm.stubFor(createJob().willReturn(createdJob("DONE", "query", queryStatistics(), null)));
        wm.stubFor(queryResults()
                .inScenario("page")
                .whenScenarioStateIs(com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED)
                .willReturn(
                        error(429, "rateLimitExceeded", "Exceeded rate limits").withHeader("Retry-After", "1"))
                .willSetStateTo("recovered"));
        wm.stubFor(queryResults()
                .inScenario("page")
                .whenScenarioStateIs("recovered")
                .willReturn(results("1", "{\"name\":\"n\",\"type\":\"INTEGER\"}", "{\"f\":[{\"v\":\"1\"}]}")));
        try (BigqueryConnectionRegistry registry = registry(c -> c.setMaxRetries(1))) {
            long start = System.nanoTime();
            assertThat(run(registry, BigqueryAction.QUERY, Map.of("query", "SELECT 1 AS n"))
                            .get("rowsJson"))
                    .isEqualTo("[{\"n\":1}]");
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThanOrEqualTo(Duration.ofMillis(950));
        }
    }

    @Test
    void aResultPageRetryAfterBeyondTheCallBudgetFailsFast() {
        wm.stubFor(createJob().willReturn(createdJob("DONE", "query", queryStatistics(), null)));
        wm.stubFor(queryResults()
                .willReturn(error(503, "backendError", "Service unavailable").withHeader("Retry-After", "120")));
        try (BigqueryConnectionRegistry registry = registry(c -> {
            c.setMaxRetries(3);
            // above the Retry-After, so it is the call budget that refuses the wait
            c.setMaxRetryWait(Duration.ofMinutes(5));
        })) {
            long start = System.nanoTime();
            assertThatThrownBy(() -> run(registry, BigqueryAction.QUERY, Map.of("query", "SELECT 1")))
                    .hasMessageContaining("reading the result rows of job operaton-q-")
                    .hasMessageContaining("HTTP 503")
                    .hasMessageContaining("BigQuery asked to wait 120000 ms before the next attempt (Retry-After)");
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(3));
        }
        assertThat(wm.findAll(getRequestedFor(urlPathMatching(".*/queries/.*"))))
                .hasSize(1);
    }

    @Test
    void aResultPageRefusedWithHttp403RateLimitExceededIsRetried() {
        wm.stubFor(createJob().willReturn(createdJob("DONE", "query", queryStatistics(), null)));
        wm.stubFor(queryResults()
                .inScenario("403")
                .whenScenarioStateIs(com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED)
                .willReturn(error(403, "rateLimitExceeded", "Exceeded rate limits: too many api requests"))
                .willSetStateTo("recovered"));
        wm.stubFor(queryResults()
                .inScenario("403")
                .whenScenarioStateIs("recovered")
                .willReturn(results("1", "{\"name\":\"n\",\"type\":\"INTEGER\"}", "{\"f\":[{\"v\":\"1\"}]}")));
        try (BigqueryConnectionRegistry registry = registry(c -> c.setMaxRetries(1))) {
            assertThat(run(registry, BigqueryAction.QUERY, Map.of("query", "SELECT 1 AS n"))
                            .get("rowCount"))
                    .isEqualTo(1);
        }
        assertThat(wm.findAll(getRequestedFor(urlPathMatching(".*/queries/.*"))))
                .hasSize(2);

        // a 403 for another reason is not retried
        wm.resetAll();
        wm.stubFor(createJob().willReturn(createdJob("DONE", "query", queryStatistics(), null)));
        wm.stubFor(queryResults().willReturn(error(403, "accessDenied", "Access Denied")));
        try (BigqueryConnectionRegistry registry = registry(c -> c.setMaxRetries(3))) {
            assertThatThrownBy(() -> run(registry, BigqueryAction.QUERY, Map.of("query", "SELECT 1")))
                    .hasMessageContaining("HTTP 403 reason=accessDenied");
        }
        assertThat(wm.findAll(getRequestedFor(urlPathMatching(".*/queries/.*"))))
                .hasSize(1);
    }

    // ------------------------------------------------------------------------------------------ result size

    @Test
    void readingStopsAtTheResultByteCapBeforeTheNextPage() {
        wm.stubFor(createJob().willReturn(createdJob("DONE", "query", queryStatistics(), null)));
        String row = "{\"f\":[{\"v\":\"" + "x".repeat(40) + "\"}]}";
        String rows = String.join(",", java.util.Collections.nCopies(5, row));
        wm.stubFor(queryResults()
                .willReturn(json(
                        200,
                        "{\"jobComplete\":true,\"totalRows\":\"1000\",\"pageToken\":\"next\",\"schema\":{\"fields\":["
                                + "{\"name\":\"s\",\"type\":\"STRING\"}]},\"rows\":[" + rows + "]}")));
        // a row is {"s":"x...x"}, 48 bytes: two fit in 100 bytes ([ + 48 + , + 48 + ] = 99), the third does not
        try (BigqueryConnectionRegistry registry = registry(c -> c.setMaxResultBytes(100))) {
            Map<String, Object> params = new HashMap<>();
            params.put("query", "SELECT s");
            params.put("maxRows", 1000);
            assertThatThrownBy(() -> run(registry, BigqueryAction.QUERY, params))
                    .isInstanceOf(BigqueryConnectorException.class)
                    .hasMessageContaining("(max-result-bytes) exceed 100 bytes of JSON");
        }
        List<LoggedRequest> pages = wm.findAll(getRequestedFor(urlPathMatching(".*/queries/.*")));
        // no second page was asked for, and the page asked for no more rows than can fit ((100 - 2) / 3 + 1)
        assertThat(pages).hasSize(1);
        assertThat(pages.get(0).queryParameter("maxResults").firstValue()).isEqualTo("33");
    }

    // ------------------------------------------------------------------------------------------ load format, DML

    @Test
    void theJavaApiDefaultsANullLoadFormatToNewlineDelimitedJson() {
        wm.stubFor(createJob().willReturn(createdJob("DONE", "load", loadStatistics(), null)));
        try (BigqueryConnectionRegistry registry = registry(null)) {
            Map<String, Object> result = registry.connection("test")
                    .load(
                            "sales",
                            "orders",
                            List.of("gs://bucket/o*.json"),
                            null,
                            com.google.cloud.bigquery.JobInfo.WriteDisposition.WRITE_APPEND,
                            com.google.cloud.bigquery.JobInfo.CreateDisposition.CREATE_NEVER,
                            false,
                            null,
                            null,
                            null,
                            "load-key");
            // the same job id as the connector's call with the format left out
            assertThat(result.get("jobId")).isEqualTo(loadJob(0));
        }
        wm.verify(postRequestedFor(urlPathEqualTo(JOBS))
                .withRequestBody(
                        matchingJsonPath("$.configuration.load.sourceFormat", equalTo("NEWLINE_DELIMITED_JSON"))));
    }

    @Test
    void aDmlQueryOutsideAJobWithoutAKeyIsRefusedBeforeAnythingIsSent() {
        try (BigqueryConnectionRegistry registry = registry(null)) {
            for (String sql : new String[] {
                "DELETE FROM sales.orders WHERE day < @day", "SELECT 1; UPDATE sales.orders SET a = 1 WHERE true"
            }) {
                assertThatThrownBy(() -> run(registry, BigqueryAction.QUERY, Map.of("query", sql)))
                        .isInstanceOf(BigqueryConnectorException.class)
                        .hasMessageContaining("needs an idempotency key (the SQL is not a single SELECT or WITH"
                                + " statement, so it counts as a write)");
            }
        }
        assertThat(wm.getAllServeEvents()).isEmpty();

        // with a key it runs, under a job id derived from it
        wm.stubFor(createJob().willReturn(createdJob("DONE", "query", queryStatistics(), null)));
        wm.stubFor(queryResults().willReturn(results("0", "", "")));
        try (BigqueryConnectionRegistry registry = registry(null)) {
            Map<String, Object> result = run(
                    registry,
                    BigqueryAction.QUERY,
                    Map.of("query", "DELETE FROM sales.orders WHERE true", "idempotencyKey", "purge"));
            assertThat((String) result.get("jobId")).startsWith(BigqueryConnection.jobIdKeyPrefix("q", "purge"));
        }
    }

    // ------------------------------------------------------------------------------------------ interruption

    @Test
    void anInterruptedWaitCancelsTheRunningJob() throws InterruptedException {
        wm.stubFor(createJob().willReturn(createdJob("RUNNING", "load", MINIMAL, null)));
        wm.stubFor(getJob().willReturn(foundJob("RUNNING", "load", MINIMAL, null)));
        wm.stubFor(cancelJob()
                .willReturn(json(
                        200,
                        "{\"kind\":\"bigquery#jobCancelResponse\",\"job\":"
                                + RestStubs.job("x", "RUNNING", "load", MINIMAL, null) + "}")));
        java.util.concurrent.atomic.AtomicReference<Throwable> failure =
                new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicBoolean flagSet = new java.util.concurrent.atomic.AtomicBoolean();
        try (BigqueryConnectionRegistry registry = registry(null)) {
            Thread worker = new Thread(() -> {
                try {
                    run(registry, BigqueryAction.LOAD, loadParams());
                } catch (Throwable t) {
                    failure.set(t);
                    flagSet.set(Thread.currentThread().isInterrupted());
                }
            });
            worker.start();
            // the worker is waiting for the job once it has polled it (the first poll follows a 100 ms backoff): an
            // interrupt now, in the wait or in the poll's I/O (the flag then ends the next wait), cancels the job
            await().atMost(Duration.ofSeconds(10))
                    .until(() -> !wm.findAll(getRequestedFor(urlPathMatching(JOBS + "/[^/]+")))
                            .isEmpty());
            worker.interrupt();
            worker.join(5000);
            assertThat(worker.isAlive()).isFalse();
        }
        assertThat(failure.get())
                .isInstanceOf(BigqueryConnectorException.class)
                .hasMessageContaining("interrupted while waiting for job " + loadJob(0))
                .hasMessageContaining("the job was cancelled");
        assertThat(flagSet.get()).isTrue();
        wm.verify(1, postRequestedFor(urlPathEqualTo(JOBS + "/" + loadJob(0) + "/cancel")));
    }

    // ------------------------------------------------------------------------------------------ insert failure size

    @Test
    void theMessageOfRejectedRowsIsCappedLikeEveryOtherMessage() {
        String longMessage = "x".repeat(800);
        StringBuilder errors = new StringBuilder();
        for (int i = 0; i < 5; i++) {
            errors.append(i == 0 ? "" : ",")
                    .append("{\"index\":")
                    .append(i)
                    .append(",\"errors\":[{\"reason\":\"invalid\",\"location\":\"a\",\"message\":\"")
                    .append(longMessage)
                    .append("\"}]}");
        }
        wm.stubFor(insertAll("sales", "orders")
                .willReturn(json(
                        200, "{\"kind\":\"bigquery#tableDataInsertAllResponse\",\"insertErrors\":[" + errors + "]}")));
        Map<String, Object> params = new HashMap<>();
        params.put("dataset", "sales");
        params.put("table", "orders");
        params.put("rows", List.of(Map.of("a", 1), Map.of("a", 2), Map.of("a", 3), Map.of("a", 4), Map.of("a", 5)));
        params.put("idempotencyKey", "k");
        try (BigqueryConnectionRegistry registry = registry(null)) {
            assertThatThrownBy(() -> run(registry, BigqueryAction.INSERT, params))
                    .isInstanceOf(BigqueryJobException.class)
                    .satisfies(e -> assertThat(e.getMessage())
                            .startsWith("insert into sales.orders failed: 5 row(s) were rejected")
                            .hasSize(1003)
                            .endsWith("..."));
        }
    }
}
