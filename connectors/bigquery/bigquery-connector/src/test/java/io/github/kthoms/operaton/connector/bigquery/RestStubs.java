/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.MappingBuilder;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;

/**
 * Stubs and bodies of the BigQuery REST API, in the shapes the API reference documents
 * (https://cloud.google.com/bigquery/docs/reference/rest/v2/jobs and .../tabledata/insertAll). Bodies are response
 * templates: the job id comes from the request, so a stub answers for whatever id the connector derived.
 */
final class RestStubs {

    static final String PROJECT = "test-project";
    static final String JOBS = "/bigquery/v2/projects/" + PROJECT + "/jobs";

    private RestStubs() {}

    /**
     * A started WireMock server (response templating on) on a free port, bound to the IPv4 loopback address only. A
     * server bound to the wildcard address can be handed a port on which another process on the machine (a
     * container's forwarded port, another build's server) already listens on 127.0.0.1 or ::1: the OS allows both, a
     * connection to localhost then reaches the other listener and the test sees its 404. Bound to 127.0.0.1 itself, a
     * taken port fails the start loudly, and the next free port is tried.
     */
    static WireMockServer startServer() {
        RuntimeException last = null;
        for (int attempt = 1; attempt <= 5; attempt++) {
            WireMockServer server = new WireMockServer(WireMockConfiguration.options()
                    .dynamicPort()
                    .bindAddress("127.0.0.1")
                    .globalTemplating(true)
                    // a gzip filter would hold a dribbled body back until it is complete
                    .gzipDisabled(true));
            try {
                server.start();
                return server;
            } catch (RuntimeException e) {
                last = e;
            }
        }
        throw new IllegalStateException("could not start a WireMock server on 127.0.0.1 in 5 attempts", last);
    }

    /** Fails when the server received a request no stub matched, then forgets stubs and requests. */
    static void verifyNoUnmatchedAndReset(WireMockServer server) {
        try {
            if (!server.findAllUnmatchedRequests().isEmpty()) {
                throw new AssertionError(
                        "WireMock received requests no stub matched: " + server.findAllUnmatchedRequests());
            }
        } finally {
            server.resetAll();
        }
    }

    /** A connection configuration pointing at the server; no retries, short waits. */
    static BigqueryConnectionConfig config(WireMockServer wm) {
        BigqueryConnectionConfig config = new BigqueryConnectionConfig();
        config.setProjectId(PROJECT);
        config.setLocation("EU");
        config.setEndpoint("http://127.0.0.1:" + wm.port());
        config.setAnonymous(true);
        config.setAllowInlineQueries(true);
        config.setMaxRetries(0);
        config.setRetryDelay(java.time.Duration.ofMillis(10));
        config.setJobTimeout(java.time.Duration.ofSeconds(5));
        config.setMaxCallDuration(java.time.Duration.ofSeconds(10));
        config.setReadTimeout(java.time.Duration.ofSeconds(10));
        return config;
    }

    static MappingBuilder createJob() {
        return post(urlPathEqualTo(JOBS));
    }

    static MappingBuilder createJobWithId(String jobId) {
        return post(urlPathEqualTo(JOBS))
                .withRequestBody(com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath(
                        "$.jobReference.jobId", com.github.tomakehurst.wiremock.client.WireMock.equalTo(jobId)));
    }

    static MappingBuilder getJob() {
        return get(urlPathMatching(JOBS + "/[^/]+"));
    }

    static MappingBuilder getJobWithId(String jobId) {
        return get(urlPathEqualTo(JOBS + "/" + jobId));
    }

    static MappingBuilder cancelJob() {
        return post(urlPathMatching(JOBS + "/[^/]+/cancel"));
    }

    static MappingBuilder queryResults() {
        return get(urlPathMatching("/bigquery/v2/projects/" + PROJECT + "/queries/[^/]+"));
    }

    static MappingBuilder insertAll(String dataset, String table) {
        return post(urlPathEqualTo(
                "/bigquery/v2/projects/" + PROJECT + "/datasets/" + dataset + "/tables/" + table + "/insertAll"));
    }

    /** A job resource answering a POST (id from the request body). */
    static ResponseDefinitionBuilder createdJob(String state, String type, String statistics, String error) {
        return json(200, job("{{jsonPath request.body '$.jobReference.jobId'}}", state, type, statistics, error));
    }

    /** A job resource answering a GET (id from the path). */
    static ResponseDefinitionBuilder foundJob(String state, String type, String statistics, String error) {
        return json(200, job("{{request.pathSegments.[5]}}", state, type, statistics, error));
    }

    static String job(String id, String state, String type, String statistics, String error) {
        String configuration = type.equals("load")
                ? "{\"load\":{\"destinationTable\":{\"projectId\":\"" + PROJECT
                        + "\",\"datasetId\":\"sales\",\"tableId\":\"orders\"},\"sourceUris\":[\"gs://bucket/o*.json\"],"
                        + "\"sourceFormat\":\"NEWLINE_DELIMITED_JSON\"}}"
                : "{\"query\":{\"query\":\"SELECT 1\",\"useLegacySql\":false}}";
        return "{\"kind\":\"bigquery#job\",\"jobReference\":{\"projectId\":\"" + PROJECT + "\",\"jobId\":\"" + id
                + "\",\"location\":\"EU\"},\"configuration\":" + configuration + ",\"status\":{\"state\":\"" + state
                + "\"" + (error != null ? "," + error : "") + "},\"statistics\":" + statistics + "}";
    }

    static String queryStatistics() {
        return "{\"creationTime\":\"1\",\"startTime\":\"2\",\"endTime\":\"3\",\"query\":{\"totalBytesProcessed\":\"1048576\","
                + "\"totalBytesBilled\":\"10485760\",\"cacheHit\":false,\"statementType\":\"SELECT\"}}";
    }

    static String loadStatistics() {
        return "{\"creationTime\":\"1\",\"startTime\":\"2\",\"endTime\":\"3\",\"load\":{\"outputRows\":\"7\","
                + "\"outputBytes\":\"700\",\"inputFileBytes\":\"1000\",\"inputFiles\":\"1\",\"badRecords\":\"0\"}}";
    }

    /** The {@code errorResult} and {@code errors} members of a job status. */
    static String jobError(String reason, String location, String message) {
        String error =
                "{\"reason\":\"" + reason + "\",\"location\":\"" + location + "\",\"message\":\"" + message + "\"}";
        return "\"errorResult\":" + error + ",\"errors\":[" + error + "]";
    }

    /** A {@code jobs.getQueryResults} answer. */
    static ResponseDefinitionBuilder results(String totalRows, String schemaFields, String rows) {
        return json(
                200,
                "{\"kind\":\"bigquery#getQueryResultsResponse\",\"jobReference\":{\"projectId\":\"" + PROJECT
                        + "\",\"jobId\":\"{{request.pathSegments.[5]}}\"},\"jobComplete\":true,\"totalRows\":\""
                        + totalRows + "\",\"schema\":{\"fields\":[" + schemaFields + "]},\"rows\":[" + rows + "]}");
    }

    static ResponseDefinitionBuilder error(int code, String reason, String message) {
        return json(
                code,
                "{\"error\":{\"code\":" + code + ",\"message\":\"" + message + "\",\"errors\":[{\"reason\":\"" + reason
                        + "\",\"message\":\"" + message + "\"}],\"status\":\"" + reason + "\"}}");
    }

    static ResponseDefinitionBuilder json(int status, String body) {
        return aResponse()
                .withStatus(status)
                .withHeader("Content-Type", "application/json; charset=UTF-8")
                .withBody(body);
    }
}
