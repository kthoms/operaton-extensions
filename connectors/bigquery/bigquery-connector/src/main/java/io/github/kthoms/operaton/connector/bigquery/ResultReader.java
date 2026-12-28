/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery;

import com.google.api.client.http.GenericUrl;
import com.google.api.client.http.HttpRequest;
import com.google.api.client.http.HttpRequestFactory;
import com.google.api.client.http.HttpResponse;
import com.google.api.client.http.HttpTransport;
import com.google.auth.Credentials;
import com.google.auth.http.HttpCredentialsAdapter;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import io.github.kthoms.operaton.connector.bigquery.internal.Json;
import io.github.kthoms.operaton.connector.bigquery.internal.Rows;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Reads the rows of a finished query job through {@code jobs.getQueryResults} (documented at
 * https://cloud.google.com/bigquery/docs/reference/rest/v2/jobs/getQueryResults). The SDK's own reader needs the job's
 * anonymous destination table and holds a whole answer in memory; this one reads page by page, with an explicit
 * deadline, a cap on the answer text of all pages together and on the JSON of the rows kept (checked row by row, so
 * reading stops as soon as the result passes {@code max-result-bytes}), and works for queries without a destination
 * table (statements that return no rows, emulators). Thread-safe: it keeps no state between calls.
 */
final class ResultReader {

    private static final Logger LOG = LoggerFactory.getLogger(ResultReader.class);

    /** The most rows requested in one page. */
    private static final int MAX_PAGE_ROWS = 10_000;

    /** The smallest cap of the answer text of all pages of a result: 16 MiB, whatever the result cap is. */
    private static final long MIN_RESPONSE_BYTES = 16L << 20;

    private final HttpRequestFactory requests;
    private final String baseUrl;
    private final String project;
    private final BigqueryConnectionConfig config;

    ResultReader(
            HttpTransport transport,
            Credentials credentials /* null: none */,
            String baseUrl,
            BigqueryConnectionConfig config) {
        // no credentials (an emulator): no authorization header
        this.requests = credentials == null
                ? transport.createRequestFactory()
                : transport.createRequestFactory(new HttpCredentialsAdapter(credentials));
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.project = config.getProjectId();
        this.config = config;
    }

    /** What was read. */
    record Result(List<Map<String, Object>> rows, boolean more, Long totalRows) {}

    /**
     * Reads at most {@code rowLimit} rows, and finds out whether there are more.
     *
     * @param location the location of the job, or {@code null}
     * @param what the rows, for the message when their JSON passes {@code max-result-bytes}
     */
    Result read(String jobId, String location, int rowLimit, Deadline deadline, String what) {
        List<Map<String, Object>> rows = new ArrayList<>();
        List<Rows.Column> columns = null;
        Long totalRows = null;
        String pageToken = null;
        boolean more = false;
        long maxJson = config.getMaxResultBytes();
        long json = 2; // the JSON text of the rows kept so far: "[" and "]", and per row its text and a ","
        long[] answerBudget = {Math.max(MIN_RESPONSE_BYTES, maxJson * 4)};
        do {
            // every row's JSON is at least 3 bytes ("{}" and a ","), so no page asks for more rows than can still fit,
            // plus one to find out that the next one does not
            long fit = (maxJson - json) / 3 + 1;
            int want = (int) Math.max(1, Math.min(Math.min(MAX_PAGE_ROWS, rowLimit + 1L - rows.size()), fit));
            JsonObject page = page(jobId, location, want, pageToken, deadline, answerBudget);
            if (totalRows == null
                    && page.has("totalRows")
                    && !page.get("totalRows").isJsonNull()) {
                totalRows = Long.parseLong(page.get("totalRows").getAsString());
            }
            if (columns == null) {
                columns = Rows.columns(
                        page.has("schema") && page.get("schema").isJsonObject()
                                ? page.getAsJsonObject("schema")
                                : null);
            }
            if (page.has("rows") && page.get("rows").isJsonArray()) {
                for (JsonElement row : page.getAsJsonArray("rows")) {
                    if (rows.size() == rowLimit) {
                        more = true;
                        break;
                    }
                    Map<String, Object> converted = Rows.row(columns, row.getAsJsonObject(), rows.size());
                    json += Json.byteLength(converted, maxJson, what) + (rows.isEmpty() ? 0 : 1);
                    if (json > maxJson) {
                        throw new BigqueryConnectorException(
                                what + " exceed " + maxJson + " bytes of JSON (the configured cap)");
                    }
                    rows.add(converted);
                }
            }
            pageToken = page.has("pageToken") && !page.get("pageToken").isJsonNull()
                    ? page.get("pageToken").getAsString()
                    : null;
            deadline.check("query", jobId, "reading the result rows");
        } while (!more && pageToken != null && rows.size() <= rowLimit);
        return new Result(rows, more, totalRows);
    }

    /**
     * One page of the result.
     *
     * @param answerBudget the bytes of answer text the remaining pages may still have; lowered by this page's
     */
    private JsonObject page(
            String jobId, String location, int maxResults, String pageToken, Deadline deadline, long[] answerBudget) {
        StringBuilder url = new StringBuilder(baseUrl)
                .append("/bigquery/v2/projects/")
                .append(encode(project))
                .append("/queries/")
                .append(encode(jobId))
                .append("?maxResults=")
                .append(maxResults)
                .append("&formatOptions.useInt64Timestamp=true");
        if (location != null) {
            url.append("&location=").append(encode(location));
        }
        if (pageToken != null) {
            url.append("&pageToken=").append(encode(pageToken));
        }
        long cap = Math.max(MIN_RESPONSE_BYTES, config.getMaxResultBytes() * 4);
        int attempt = 0;
        while (true) {
            deadline.check("query", jobId, "reading the result rows");
            Duration remaining = deadline.remaining();
            String failure;
            boolean retryable;
            Duration retryAfter = null;
            try {
                HttpRequest request = requests.buildGetRequest(new GenericUrl(url.toString()));
                request.setThrowExceptionOnExecuteError(false);
                request.setNumberOfRetries(0);
                // at least 1 ms: 0 means no timeout to the HTTP client
                request.setConnectTimeout(
                        (int) Math.max(1, Math.min(config.getConnectTimeout().toMillis(), remaining.toMillis())));
                request.setReadTimeout(
                        (int) Math.max(1, Math.min(config.getReadTimeout().toMillis(), remaining.toMillis())));
                HttpResponse response = request.execute();
                try {
                    int status = response.getStatusCode();
                    String body = read(response, answerBudget[0], cap, jobId, deadline);
                    if (status / 100 == 2) {
                        answerBudget[0] -= body.getBytes(StandardCharsets.UTF_8).length;
                        return parse(body, jobId);
                    }
                    failure = "HTTP " + status + errorDetail(body);
                    retryable = BigqueryConnection.retryable(status, errorReason(body));
                    retryAfter = RetryAfter.parse(response.getHeaders().getFirstHeaderStringValue("Retry-After"));
                } finally {
                    response.disconnect();
                }
            } catch (IOException e) {
                failure = e.getClass().getSimpleName() + ": " + BigqueryConnection.redact(e.getMessage());
                retryable = true;
            }
            if (!retryable || attempt >= config.getMaxRetries()) {
                throw new BigqueryConnectorException(
                        "query: reading the result rows of job " + jobId + " failed: " + failure);
            }
            long delay = RetryAfter.checkFits(
                    RetryAfter.waitMillis(config.getRetryDelay(), attempt, retryAfter),
                    retryAfter,
                    config.getMaxRetryWait(),
                    deadline,
                    "query: reading the result rows of job " + jobId + " failed: " + failure);
            LOG.warn(
                    "BigQuery: reading the result rows of job {} failed ({}), attempt {} of {} after {} ms",
                    jobId,
                    BigqueryConnectorException.clean(failure),
                    attempt + 2,
                    config.getMaxRetries() + 1,
                    delay);
            attempt++;
            try {
                Thread.sleep(delay);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new BigqueryConnectorException(
                        "query: interrupted while reading the result rows of job " + jobId, e);
            }
        }
    }

    /**
     * Reads the whole answer, failing when it is longer than {@code budget} bytes, what is left of {@code cap} for
     * the answers of all pages, and when {@code deadline} (max-call-duration) passes between two chunks: a server that
     * trickles the body, each chunk inside the read timeout, still ends the call at the deadline.
     */
    private static String read(HttpResponse response, long budget, long cap, String jobId, Deadline deadline)
            throws IOException {
        try (InputStream in = response.getContent()) {
            if (in == null) {
                return "";
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            long total = 0;
            int n;
            while ((n = in.read(buffer)) >= 0) {
                deadline.check("query", jobId, "reading the result rows");
                total += n;
                if (total > budget) {
                    throw new BigqueryConnectorException("query: the answer text with result rows of job " + jobId
                            + " is longer than " + cap + " bytes over all its pages; lower maxRows or select fewer or"
                            + " smaller columns");
                }
                out.write(buffer, 0, n);
            }
            return out.toString(StandardCharsets.UTF_8);
        }
    }

    private static JsonObject parse(String body, String jobId) {
        try {
            JsonElement element = JsonParser.parseString(body);
            if (!element.isJsonObject()) {
                throw new BigqueryConnectorException(
                        "query: the answer with result rows of job " + jobId + " is not a JSON object");
            }
            JsonObject object = element.getAsJsonObject();
            if (object.has("jobComplete") && !object.get("jobComplete").getAsBoolean()) {
                throw new BigqueryConnectorException(
                        "query: BigQuery reports job " + jobId + " as not complete after it was done");
            }
            return object;
        } catch (JsonParseException | IllegalStateException e) {
            throw new BigqueryConnectorException(
                    "query: the answer with result rows of job " + jobId + " is not valid JSON ("
                            + e.getClass().getSimpleName() + "; the parser's text quotes the answer and is left out)");
        }
    }

    /** The first {@code reason} of a BigQuery error body, or {@code null}. */
    private static String errorReason(String body) {
        try {
            JsonObject error = JsonParser.parseString(body).getAsJsonObject().getAsJsonObject("error");
            if (error != null
                    && error.has("errors")
                    && error.getAsJsonArray("errors").size() > 0) {
                JsonObject first = error.getAsJsonArray("errors").get(0).getAsJsonObject();
                return first.has("reason") ? first.get("reason").getAsString() : null;
            }
            return null;
        } catch (RuntimeException e) {
            // not a BigQuery error body: the status alone decides (errorDetail says so in the message)
            return null;
        }
    }

    private static String errorDetail(String body) {
        try {
            JsonObject error = JsonParser.parseString(body).getAsJsonObject().getAsJsonObject("error");
            StringBuilder detail = new StringBuilder();
            if (error.has("errors") && error.getAsJsonArray("errors").size() > 0) {
                JsonObject first = error.getAsJsonArray("errors").get(0).getAsJsonObject();
                if (first.has("reason")) {
                    detail.append(" reason=").append(first.get("reason").getAsString());
                }
                if (first.has("location")) {
                    detail.append(" location=").append(first.get("location").getAsString());
                }
            }
            if (error.has("message")) {
                detail.append(": ")
                        .append(BigqueryConnection.redact(error.get("message").getAsString()));
            }
            return detail.toString();
        } catch (RuntimeException e) {
            return " (the error body is not a BigQuery error)";
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
