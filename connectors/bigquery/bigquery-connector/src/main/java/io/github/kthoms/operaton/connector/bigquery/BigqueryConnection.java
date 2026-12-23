/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery;

import com.google.api.gax.retrying.RetrySettings;
import com.google.auth.Credentials;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.cloud.NoCredentials;
import com.google.cloud.ServiceOptions;
import com.google.cloud.bigquery.BigQuery;
import com.google.cloud.bigquery.BigQueryError;
import com.google.cloud.bigquery.BigQueryException;
import com.google.cloud.bigquery.BigQueryOptions;
import com.google.cloud.bigquery.CsvOptions;
import com.google.cloud.bigquery.DatasetId;
import com.google.cloud.bigquery.FormatOptions;
import com.google.cloud.bigquery.InsertAllRequest;
import com.google.cloud.bigquery.InsertAllResponse;
import com.google.cloud.bigquery.Job;
import com.google.cloud.bigquery.JobId;
import com.google.cloud.bigquery.JobInfo;
import com.google.cloud.bigquery.JobStatistics;
import com.google.cloud.bigquery.JobStatus;
import com.google.cloud.bigquery.LoadJobConfiguration;
import com.google.cloud.bigquery.QueryJobConfiguration;
import com.google.cloud.bigquery.QueryParameterValue;
import com.google.cloud.bigquery.TableId;
import com.google.cloud.http.HttpTransportOptions;
import io.github.kthoms.operaton.connector.bigquery.internal.Decimals;
import io.github.kthoms.operaton.connector.bigquery.internal.Json;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.TemporalAccessor;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.Date;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One configured BigQuery connection: runs parameterised queries, streams rows into tables and starts load jobs, each
 * bounded by the limits of its {@link BigqueryConnectionConfig}. Thread-safe: the SDK client is, and a call keeps its
 * state in local variables.
 *
 * <p>Every job gets an id derived from the idempotency key of the call (see the README), so the repeat of a failed
 * Operaton job finds the BigQuery job of the first run instead of starting a second one; streamed rows carry insert
 * ids derived from the same key, which BigQuery uses to drop duplicates (best effort, for about one minute).
 */
public final class BigqueryConnection {

    private static final Logger LOG = LoggerFactory.getLogger(BigqueryConnection.class);

    /** How many job ids of one idempotency key are tried before the call gives up. */
    static final int MAX_JOB_ATTEMPTS = 10;

    private static final Pattern SECRET = Pattern.compile(
            "(access_token[\"']?\\s*[:=]\\s*[\"']?|Bearer\\s+|private_key[\"']?\\s*[:=]\\s*[\"']?)[^&;\\s\"']+",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern PRIVATE_KEY = Pattern.compile(
            "-----BEGIN [A-Z ]*PRIVATE KEY-----.*?(-----END [A-Z ]*PRIVATE KEY-----|$)", Pattern.DOTALL);
    private static final Pattern SOURCE_URI = Pattern.compile("gs://[a-z0-9][a-z0-9._-]{1,220}/[^\\r\\n]{1,1024}");
    private static final int MAX_MESSAGE = 1000;
    private static final int MAX_SOURCE_URIS = 100;

    private final String name;
    private final BigqueryConnectionConfig config;
    private final BigQuery bigquery;
    private final ResultReader results;

    BigqueryConnection(String name, BigqueryConnectionConfig config) {
        this.name = name;
        this.config = config;
        Credentials credentials = credentialsOf(name, config);
        RetrySettings retry = ServiceOptions.getDefaultRetrySettings().toBuilder()
                // the connector retries itself (retrying(...)): a retry policy in the SDK as well would multiply the
                // attempts
                .setMaxAttempts(1)
                .setInitialRetryDelayDuration(config.getRetryDelay())
                .setRetryDelayMultiplier(2.0)
                .setMaxRetryDelayDuration(max(config.getRetryDelay(), Duration.ofSeconds(10)))
                .setTotalTimeoutDuration(config.getMaxCallDuration())
                .build();
        HttpTransportOptions transport = HttpTransportOptions.newBuilder()
                .setConnectTimeout(Math.toIntExact(config.getConnectTimeout().toMillis()))
                .setReadTimeout(Math.toIntExact(config.getReadTimeout().toMillis()))
                .build();
        BigQueryOptions.Builder builder = BigQueryOptions.newBuilder()
                .setProjectId(config.getProjectId())
                .setCredentials(credentials)
                .setTransportOptions(transport)
                .setRetrySettings(retry);
        if (config.getLocation() != null) {
            builder.setLocation(config.getLocation());
        }
        if (config.getEndpoint() != null) {
            builder.setHost(config.getEndpoint());
        }
        BigQueryOptions options = builder.build();
        this.bigquery = options.getService();
        String base = config.getEndpoint() != null ? config.getEndpoint() : "https://bigquery.googleapis.com";
        this.results = new ResultReader(
                transport.getHttpTransportFactory().create(),
                credentials instanceof NoCredentials ? null : options.getScopedCredentials(),
                base,
                config);
    }

    /** The name this connection is configured under. */
    public String name() {
        return name;
    }

    /** The configuration this connection was built from (a snapshot). */
    public BigqueryConnectionConfig config() {
        return config;
    }

    // ------------------------------------------------------------------------------------------ query

    /**
     * Runs a query with named parameters and returns its rows.
     *
     * @param sql the SQL text, from the configuration or (when allowed) the call
     * @param parameters the named query parameters
     * @param maxRows the most rows to return, or {@code null} for the connection's default
     * @param truncate whether a result with more rows than {@code maxRows} is cut instead of failing the call
     * @param timeout how long the job may run, or {@code null} for the connection's {@code job-timeout}
     * @param maximumBytesBilled a cost cap below the connection's, or {@code null}
     * @param idempotencyKey the key the job id derives from, or {@code null} for a random job id
     */
    public Map<String, Object> query(
            String sql,
            Map<String, QueryParameterValue> parameters,
            Integer maxRows,
            boolean truncate,
            Duration timeout,
            Long maximumBytesBilled,
            String idempotencyKey) {
        Deadline overall = new Deadline(config.getMaxCallDuration());
        int rowLimit = maxRows != null ? maxRows : config.getDefaultRowLimit();
        if (rowLimit < 1 || rowLimit > config.getMaxRowLimit()) {
            throw new BigqueryConnectorException("query: maxRows must be between 1 and " + config.getMaxRowLimit()
                    + " (max-row-limit), was " + rowLimit);
        }
        long billed = config.getMaximumBytesBilled();
        if (maximumBytesBilled != null) {
            if (maximumBytesBilled < 1 || maximumBytesBilled > billed) {
                throw new BigqueryConnectorException("query: maximumBytesBilled must be between 1 and the connection's"
                        + " maximum-bytes-billed (" + billed + "), was " + maximumBytesBilled);
            }
            billed = maximumBytesBilled;
        }
        Duration jobTimeout = effectiveTimeout("query", timeout);
        QueryJobConfiguration.Builder job = QueryJobConfiguration.newBuilder(sql)
                .setUseLegacySql(false)
                .setMaximumBytesBilled(billed)
                .setJobTimeoutMs(jobTimeout.toMillis());
        if (!parameters.isEmpty()) {
            job.setNamedParameters(parameters);
        }
        if (config.getDefaultDataset() != null) {
            job.setDefaultDataset(DatasetId.of(config.getProjectId(), config.getDefaultDataset()));
        }
        JobRun run = runJob("query", job.build(), "q", idempotencyKey, jobTimeout, overall);

        ResultReader.Result result;
        try {
            result = results.read(
                    run.job().getJobId().getJob(), run.job().getJobId().getLocation(), rowLimit, overall);
        } catch (BigqueryConnectorException e) {
            throw e;
        } catch (RuntimeException e) {
            throw failure("query", run.job().getJobId().getJob(), e);
        }
        List<Map<String, Object>> rows = result.rows();
        boolean more = result.more();
        Long totalRows = result.totalRows();
        if (more && !truncate) {
            throw new BigqueryConnectorException(
                    "query: job " + run.job().getJobId().getJob() + " returned more than "
                            + rowLimit + " rows" + (totalRows != null ? " (" + totalRows + " in total)" : "")
                            + "; raise maxRows (at most " + config.getMaxRowLimit() + "), narrow the query, or set"
                            + " truncate=true to accept the first " + rowLimit + " rows");
        }
        String rowsJson = Json.write(
                rows,
                config.getMaxResultBytes(),
                "query: the result rows of job " + run.job().getJobId().getJob() + " (max-result-bytes)");

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("rows", rows);
        out.put("rowsJson", rowsJson);
        out.put("rowCount", rows.size());
        out.put("truncated", more);
        if (totalRows != null) {
            out.put("totalRows", totalRows);
        }
        jobFacts(out, run);
        queryStatistics(out, run.job());
        return out;
    }

    // ------------------------------------------------------------------------------------------ insert

    /**
     * Streams rows into a table (the {@code insertAll} API). Each row carries an insert id derived from the
     * idempotency key and its position, so a repeated call does not duplicate rows BigQuery still remembers.
     *
     * @param idempotencyKey the key the insert ids derive from; required
     */
    public Map<String, Object> insert(
            String dataset, String table, List<Map<String, Object>> rows, String idempotencyKey) {
        TableId tableId = tableId("insert", dataset, table);
        if (idempotencyKey == null) {
            throw new BigqueryConnectorException("insert: an idempotency key is required to derive the insert ids");
        }
        if (rows == null || rows.isEmpty()) {
            throw new BigqueryConnectorException("insert: parameter 'rows' must contain at least one row");
        }
        if (rows.size() > config.getMaxInsertRows()) {
            throw new BigqueryConnectorException("insert: " + rows.size() + " rows exceed max-insert-rows ("
                    + config.getMaxInsertRows() + "); split the rows over several calls");
        }
        List<Map<String, Object>> normalized = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            Map<String, Object> row = rows.get(i);
            if (row == null || row.isEmpty()) {
                throw new BigqueryConnectorException("insert: row " + i + " is empty");
            }
            normalized.add(normalizedRow(i, row));
        }
        Json.write(normalized, config.getMaxInsertBytes(), "insert: the rows to insert (max-insert-bytes)");
        String prefix = hash(idempotencyKey).substring(0, 32);
        InsertAllRequest.Builder request =
                InsertAllRequest.newBuilder(tableId).setSkipInvalidRows(false).setIgnoreUnknownValues(false);
        for (int i = 0; i < normalized.size(); i++) {
            request.addRow(prefix + "-" + i, normalized.get(i));
        }
        InsertAllResponse response;
        InsertAllRequest built = request.build();
        try {
            response = retrying(
                    "insert into " + dataset + "." + table,
                    new Deadline(config.getMaxCallDuration()),
                    () -> bigquery.insertAll(built));
        } catch (BigQueryException e) {
            throw failure("insert into " + dataset + "." + table, null, e);
        }
        if (response.hasErrors()) {
            throw insertFailure(dataset, table, response);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("insertedRows", normalized.size());
        out.put("insertIdPrefix", prefix);
        out.put("dataset", dataset);
        out.put("table", table);
        return out;
    }

    private static BigqueryJobException insertFailure(String dataset, String table, InsertAllResponse response) {
        StringBuilder message = new StringBuilder("insert into " + dataset + "." + table + " failed: "
                + response.getInsertErrors().size() + " row(s) were rejected, nothing is inserted from them");
        String firstReason = null;
        String firstLocation = null;
        int shown = 0;
        for (Map.Entry<Long, List<BigQueryError>> entry :
                response.getInsertErrors().entrySet()) {
            for (BigQueryError error : entry.getValue()) {
                if (firstReason == null) {
                    firstReason = error.getReason();
                    firstLocation = error.getLocation();
                }
                if (shown++ < 5) {
                    message.append("; row ")
                            .append(entry.getKey())
                            .append(": reason=")
                            .append(error.getReason())
                            .append(" location=")
                            .append(error.getLocation())
                            .append(" message=")
                            .append(error.getMessage());
                }
            }
        }
        return new BigqueryJobException(redact(message.toString()), null, firstReason, firstLocation);
    }

    // ------------------------------------------------------------------------------------------ load

    /**
     * Starts a load job from Cloud Storage and waits for it.
     *
     * @param sourceUris {@code gs://bucket/object} URIs; one {@code *} wildcard per URI is allowed
     * @param format {@code CSV}, {@code NEWLINE_DELIMITED_JSON}, {@code PARQUET}, {@code AVRO} or {@code ORC}
     * @param idempotencyKey the key the job id derives from; required
     */
    public Map<String, Object> load(
            String dataset,
            String table,
            List<String> sourceUris,
            String format,
            JobInfo.WriteDisposition writeDisposition,
            JobInfo.CreateDisposition createDisposition,
            boolean autodetect,
            Integer skipLeadingRows,
            Integer maxBadRecords,
            Duration timeout,
            String idempotencyKey) {
        Deadline overall = new Deadline(config.getMaxCallDuration());
        TableId tableId = tableId("load", dataset, table);
        if (idempotencyKey == null) {
            throw new BigqueryConnectorException("load: an idempotency key is required to derive the job id");
        }
        if (sourceUris == null || sourceUris.isEmpty() || sourceUris.size() > MAX_SOURCE_URIS) {
            throw new BigqueryConnectorException(
                    "load: parameter 'sourceUris' must hold 1 to " + MAX_SOURCE_URIS + " gs:// URIs");
        }
        for (String uri : sourceUris) {
            if (!SOURCE_URI.matcher(uri).matches()
                    || uri.chars().filter(c -> c == '*').count() > 1) {
                throw new BigqueryConnectorException("load: '" + uri + "' is not a Cloud Storage URI of the form"
                        + " gs://bucket/object with at most one '*'");
            }
        }
        FormatOptions formatOptions;
        switch (format) {
            case "CSV" -> {
                CsvOptions.Builder csv = CsvOptions.newBuilder();
                if (skipLeadingRows != null) {
                    csv.setSkipLeadingRows(skipLeadingRows.longValue());
                }
                formatOptions = csv.build();
            }
            case "NEWLINE_DELIMITED_JSON", "PARQUET", "AVRO", "ORC" -> formatOptions = FormatOptions.of(format);
            default ->
                throw new BigqueryConnectorException("load: format must be CSV, NEWLINE_DELIMITED_JSON, PARQUET,"
                        + " AVRO or ORC, was '" + format + "'");
        }
        if (skipLeadingRows != null && !format.equals("CSV")) {
            throw new BigqueryConnectorException("load: skipLeadingRows applies to CSV only, the format is " + format);
        }
        if (skipLeadingRows != null && skipLeadingRows < 0) {
            throw new BigqueryConnectorException("load: skipLeadingRows must not be negative, was " + skipLeadingRows);
        }
        if (maxBadRecords != null && maxBadRecords < 0) {
            throw new BigqueryConnectorException("load: maxBadRecords must not be negative, was " + maxBadRecords);
        }
        Duration jobTimeout = effectiveTimeout("load", timeout);
        LoadJobConfiguration.Builder job = LoadJobConfiguration.newBuilder(tableId, sourceUris, formatOptions)
                .setWriteDisposition(writeDisposition)
                .setCreateDisposition(createDisposition)
                .setAutodetect(autodetect);
        if (maxBadRecords != null) {
            job.setMaxBadRecords(maxBadRecords);
        }
        JobRun run = runJob("load", job.build(), "l", idempotencyKey, jobTimeout, overall);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("dataset", dataset);
        out.put("table", table);
        jobFacts(out, run);
        // the load happened; reading its statistics must not fail the step (a retry would repeat nothing, but would
        // fail the same way), so an unreadable statistic is logged and its variable stays unset
        try {
            if (run.job().getStatistics() instanceof JobStatistics.LoadStatistics load) {
                putIfPresent(out, "outputRows", load.getOutputRows());
                putIfPresent(out, "outputBytes", load.getOutputBytes());
                putIfPresent(out, "inputBytes", load.getInputBytes());
                putIfPresent(out, "badRecords", load.getBadRecords());
            } else {
                LOG.warn(
                        "BigQuery connection '{}': load job {} finished without load statistics; outputRows,"
                                + " outputBytes, inputBytes and badRecords stay unset",
                        name,
                        run.job().getJobId().getJob());
            }
        } catch (RuntimeException e) {
            LOG.warn(
                    "BigQuery connection '{}': cannot read the statistics of load job {}; outputRows, outputBytes,"
                            + " inputBytes and badRecords stay unset: {}",
                    name,
                    run.job().getJobId().getJob(),
                    redact(e.toString()));
        }
        return out;
    }

    // ------------------------------------------------------------------------------------------ jobs

    private record JobRun(Job job, boolean reused) {}

    /**
     * Creates the job (or finds the job of an earlier run of the same idempotency key), waits for it within the
     * deadlines and fails with reason and location when it ended with an error.
     */
    private JobRun runJob(
            String operation,
            com.google.cloud.bigquery.JobConfiguration configuration,
            String kind,
            String idempotencyKey,
            Duration jobTimeout,
            Deadline overall) {
        Deadline waitDeadline = new Deadline(jobTimeout);
        String base = idempotencyKey == null ? null : jobIdBase(kind, idempotencyKey);
        int attempts = base == null ? 1 : MAX_JOB_ATTEMPTS;
        for (int attempt = 0; attempt < attempts; attempt++) {
            String jobName = base == null ? "operaton-" + kind + "-" + UUID.randomUUID() : base + "-" + attempt;
            JobId jobId = JobId.newBuilder()
                    .setProject(config.getProjectId())
                    .setLocation(config.getLocation())
                    .setJob(jobName)
                    .build();
            Job job;
            boolean created = true;
            try {
                job = retrying(operation, overall, () -> bigquery.create(JobInfo.of(jobId, configuration)));
            } catch (BigQueryException e) {
                if (e.getCode() != 409 || base == null) {
                    throw failure(operation, jobName, e);
                }
                try {
                    job = retrying(operation, overall, () -> bigquery.getJob(jobId));
                } catch (BigQueryException again) {
                    throw failure(operation, jobName, again);
                }
                if (job == null) {
                    throw failure(operation, jobName, e);
                }
                created = false;
                LOG.info(
                        "BigQuery connection '{}': job {} exists from an earlier run of this step, using it instead of"
                                + " starting another",
                        name,
                        jobName);
            }
            job = awaitDone(operation, job, waitDeadline, overall);
            BigQueryError error =
                    job.getStatus() == null ? null : job.getStatus().getError();
            if (error == null) {
                return new JobRun(job, !created);
            }
            if (created) {
                throw jobFailure(operation, job);
            }
            LOG.info(
                    "BigQuery connection '{}': job {} of an earlier run ended with an error ({}), starting the next job"
                            + " id of this key",
                    name,
                    jobName,
                    redact(String.valueOf(error.getReason())));
        }
        throw new BigqueryConnectorException(operation + ": the " + MAX_JOB_ATTEMPTS
                + " job ids of this idempotency key all ended with an error; the earlier jobs' errors are in the"
                + " BigQuery job history (job ids start with " + base + ")");
    }

    /**
     * Runs one call to BigQuery and repeats it, up to {@code max-retries} times and within the call deadline, when
     * BigQuery or the network says the call may be repeated (HTTP 408, 429, 5xx, the reasons {@code rateLimitExceeded},
     * {@code backendError} and {@code internalError}, and I/O failures). Every call repeated here is safe to repeat: a
     * job is created under a fixed id (a duplicate answers 409 and is handled by the caller), and streamed rows carry
     * insert ids.
     */
    private <T> T retrying(String operation, Deadline deadline, java.util.function.Supplier<T> call) {
        for (int attempt = 0; ; attempt++) {
            try {
                return call.get();
            } catch (BigQueryException e) {
                if (!retryable(e) || attempt >= config.getMaxRetries() || deadline.expired()) {
                    throw e;
                }
                long delay = Math.min(
                        config.getRetryDelay().toMillis() << Math.min(attempt, 10),
                        Math.max(1, deadline.remaining().toMillis() - 1));
                LOG.warn(
                        "BigQuery connection '{}': {} failed (HTTP {} {}), attempt {} of {} after {} ms",
                        name,
                        operation,
                        e.getCode(),
                        e.getReason(),
                        attempt + 2,
                        config.getMaxRetries() + 1,
                        delay);
                try {
                    Thread.sleep(delay);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new BigqueryConnectorException(
                            operation + ": interrupted while waiting to retry", interrupted);
                }
            }
        }
    }

    private static boolean retryable(BigQueryException e) {
        int code = e.getCode();
        if (code == 408 || code == 429 || code >= 500 && code < 600) {
            return true;
        }
        String reason = e.getReason();
        return "rateLimitExceeded".equals(reason)
                || "backendError".equals(reason)
                || "internalError".equals(reason)
                || e.getCode() == BigQueryException.UNKNOWN_CODE && e.getCause() instanceof java.io.IOException;
    }

    private Job awaitDone(String operation, Job start, Deadline waitDeadline, Deadline overall) {
        Job job = start;
        long delayMillis = 100;
        try {
            // not Job.isDone(): it asks BigQuery and drops the answer, so the statistics of the finished job would be
            // lost
            while (job.getStatus() == null || job.getStatus().getState() != JobStatus.State.DONE) {
                if (waitDeadline.expired() || overall.expired()) {
                    throw timeout(operation, job, waitDeadline.expired() ? "the job timeout" : "max-call-duration");
                }
                long sleep = Math.min(
                        delayMillis,
                        Math.max(
                                1,
                                Math.min(
                                        waitDeadline.remaining().toMillis(),
                                        overall.remaining().toMillis())));
                Thread.sleep(sleep);
                delayMillis = Math.min(delayMillis * 2, 2000);
                final Job current = job;
                Job fresh = retrying(operation, overall, () -> current.reload());
                if (fresh == null) {
                    throw new BigqueryConnectorException(
                            operation + ": job " + job.getJobId().getJob() + " disappeared while it was awaited");
                }
                job = fresh;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BigqueryConnectorException(
                    operation + ": interrupted while waiting for job "
                            + job.getJobId().getJob(),
                    e);
        } catch (BigQueryException e) {
            throw failure(operation, job.getJobId().getJob(), e);
        }
        return job;
    }

    private BigqueryConnectorException timeout(String operation, Job job, String limit) {
        String jobName = job.getJobId().getJob();
        String cancellation;
        try {
            cancellation = bigquery.cancel(job.getJobId())
                    ? "the job was cancelled"
                    : "BigQuery did not find the job to cancel it";
        } catch (BigQueryException e) {
            cancellation = "cancelling the job failed too: " + redact(e.getMessage());
        }
        return new BigqueryConnectorException(
                operation + ": job " + jobName + " did not finish within " + limit + "; " + cancellation);
    }

    private void jobFacts(Map<String, Object> out, JobRun run) {
        out.put("jobId", run.job().getJobId().getJob());
        out.put("jobReused", run.reused());
        if (run.job().getJobId().getLocation() != null) {
            out.put("location", run.job().getJobId().getLocation());
        }
    }

    /**
     * The statistics of a finished query. The rows are read already, so a statistic that cannot be read is logged and
     * its variable stays unset instead of failing the step.
     */
    private void queryStatistics(Map<String, Object> out, Job job) {
        try {
            if (job.getStatistics() instanceof JobStatistics.QueryStatistics stats) {
                putIfPresent(out, "bytesProcessed", stats.getTotalBytesProcessed());
                putIfPresent(out, "bytesBilled", stats.getTotalBytesBilled());
                putIfPresent(out, "cacheHit", stats.getCacheHit());
                putIfPresent(out, "numDmlAffectedRows", stats.getNumDmlAffectedRows());
                if (stats.getStatementType() != null) {
                    out.put("statementType", String.valueOf(stats.getStatementType()));
                }
            } else {
                LOG.warn(
                        "BigQuery connection '{}': query job {} finished without query statistics; bytesProcessed,"
                                + " bytesBilled, cacheHit, numDmlAffectedRows and statementType stay unset",
                        name,
                        job.getJobId().getJob());
            }
        } catch (RuntimeException e) {
            LOG.warn(
                    "BigQuery connection '{}': cannot read the statistics of query job {}; bytesProcessed,"
                            + " bytesBilled, cacheHit, numDmlAffectedRows and statementType stay unset: {}",
                    name,
                    job.getJobId().getJob(),
                    redact(e.toString()));
        }
    }

    private static void putIfPresent(Map<String, Object> out, String key, Object value) {
        if (value != null) {
            out.put(key, value);
        }
    }

    private Duration effectiveTimeout(String operation, Duration requested) {
        Duration timeout = requested != null ? requested : config.getJobTimeout();
        if (timeout.isZero() || timeout.isNegative() || timeout.compareTo(config.getMaxCallDuration()) > 0) {
            throw new BigqueryConnectorException(
                    operation + ": timeout must be positive and at most max-call-duration ("
                            + config.getMaxCallDuration() + "), was " + timeout);
        }
        return timeout;
    }

    private TableId tableId(String operation, String dataset, String table) {
        if (dataset == null
                || !BigqueryConnectionConfig.IDENTIFIER.matcher(dataset).matches()) {
            throw new BigqueryConnectorException(
                    operation + ": dataset must consist of letters, digits, '_' and '-'," + " was '" + dataset + "'");
        }
        if (table == null || !BigqueryConnectionConfig.IDENTIFIER.matcher(table).matches()) {
            throw new BigqueryConnectorException(
                    operation + ": table must consist of letters, digits, '_' and '-'," + " was '" + table + "'");
        }
        if (!config.getAllowedDatasets().isEmpty()
                && !config.getAllowedDatasets().contains(dataset)) {
            throw new BigqueryConnectorException(operation + ": dataset '" + dataset + "' is not in allowed-datasets "
                    + config.getAllowedDatasets() + " of connection '" + name + "'");
        }
        return TableId.of(config.getProjectId(), dataset, table);
    }

    // ------------------------------------------------------------------------------------------ rows to insert

    private static Map<String, Object> normalizedRow(int index, Map<String, Object> row) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : row.entrySet()) {
            if (entry.getKey() == null || entry.getKey().isBlank()) {
                throw new BigqueryConnectorException("insert: row " + index + " has a column without a name");
            }
            result.put(entry.getKey(), normalized(index, entry.getKey(), entry.getValue(), 0));
        }
        return result;
    }

    private static Object normalized(int index, String column, Object value, int depth) {
        if (depth > Json.MAX_DEPTH) {
            throw new BigqueryConnectorException(
                    "insert: row " + index + ", column '" + column + "' nests deeper than " + Json.MAX_DEPTH);
        }
        if (value == null || value instanceof Boolean || value instanceof Number) {
            return value instanceof java.math.BigDecimal d ? Decimals.check(d).toPlainString() : value;
        }
        if (value instanceof CharSequence || value instanceof Character) {
            return value.toString();
        }
        if (value instanceof Instant || value instanceof OffsetDateTime) {
            return value.toString();
        }
        if (value instanceof Date date) {
            return date.toInstant().toString();
        }
        if (value instanceof TemporalAccessor) {
            return value.toString();
        }
        if (value instanceof byte[] bytes) {
            return Base64.getEncoder().encodeToString(bytes);
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> nested = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                nested.put(String.valueOf(entry.getKey()), normalized(index, column, entry.getValue(), depth + 1));
            }
            return nested;
        }
        if (value instanceof Collection<?> collection) {
            List<Object> list = new ArrayList<>();
            for (Object element : collection) {
                list.add(normalized(index, column, element, depth + 1));
            }
            return list;
        }
        throw new BigqueryConnectorException("insert: row " + index + ", column '" + column
                + "' has the unsupported type " + value.getClass().getName()
                + "; use text, numbers, booleans, dates, bytes, maps and lists");
    }

    // ------------------------------------------------------------------------------------------ failures

    private BigqueryJobException jobFailure(String operation, Job job) {
        BigQueryError error = job.getStatus().getError();
        StringBuilder message =
                new StringBuilder(operation + " failed: job " + job.getJobId().getJob()
                        + " ended with reason=" + error.getReason() + " location=" + error.getLocation() + " message="
                        + error.getMessage());
        List<BigQueryError> executionErrors = job.getStatus().getExecutionErrors();
        if (executionErrors != null) {
            int shown = 0;
            for (BigQueryError more : executionErrors) {
                if (more.equals(error) || shown++ >= 5) {
                    continue;
                }
                message.append("; also reason=")
                        .append(more.getReason())
                        .append(" location=")
                        .append(more.getLocation())
                        .append(" message=")
                        .append(more.getMessage());
            }
        }
        return new BigqueryJobException(
                truncate(redact(message.toString())), job.getJobId().getJob(), error.getReason(), error.getLocation());
    }

    private static BigqueryConnectorException failure(String operation, String jobName, Exception cause) {
        String detail;
        if (cause instanceof BigQueryException bq) {
            detail = "HTTP " + bq.getCode() + (bq.getReason() != null ? " reason=" + bq.getReason() : "")
                    + (bq.getLocation() != null ? " location=" + bq.getLocation() : "") + ": " + bq.getMessage();
        } else {
            detail = cause.getClass().getSimpleName() + ": " + cause.getMessage();
        }
        String message = truncate(
                redact(operation + " failed" + (jobName != null ? " (job " + jobName + ")" : "") + ": " + detail));
        return new BigqueryConnectorException(message, sanitized(cause));
    }

    private static String truncate(String message) {
        return message.length() > MAX_MESSAGE ? message.substring(0, MAX_MESSAGE) + "..." : message;
    }

    // ------------------------------------------------------------------------------------------ helpers

    /** The base of the job ids of one idempotency key, {@code operaton-<kind>-<hash>}; a letter-digit-dash id. */
    static String jobIdBase(String kind, String idempotencyKey) {
        return "operaton-" + kind + "-" + hash(idempotencyKey).substring(0, 40);
    }

    private static String hash(String text) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by the Java platform", e);
        }
    }

    private static Duration max(Duration a, Duration b) {
        return a.compareTo(b) >= 0 ? a : b;
    }

    private static Credentials credentialsOf(String name, BigqueryConnectionConfig config) {
        try {
            if (config.getCredentialsFile() != null) {
                Path file = Path.of(config.getCredentialsFile());
                try (InputStream in = Files.newInputStream(file)) {
                    return GoogleCredentials.fromStream(in);
                } catch (NoSuchFileException e) {
                    throw new BigqueryConnectorException(
                            "BigQuery connection '" + name + "': credentials-file " + file + " does not exist");
                }
            }
            if (config.getCredentialsJson() != null) {
                try (InputStream in =
                        new ByteArrayInputStream(config.getCredentialsJson().getBytes(StandardCharsets.UTF_8))) {
                    return GoogleCredentials.fromStream(in);
                }
            }
            if (config.isAnonymous()) {
                return NoCredentials.getInstance();
            }
            return GoogleCredentials.getApplicationDefault();
        } catch (IOException | RuntimeException e) {
            if (e instanceof BigqueryConnectorException b) {
                throw b;
            }
            String source = config.getCredentialsFile() != null
                    ? "credentials-file"
                    : config.getCredentialsJson() != null ? "credentials-json" : "Application Default Credentials";
            throw new BigqueryConnectorException(
                    redact("BigQuery connection '" + name + "': cannot load the credentials (" + source + "): "
                            + e.getMessage()),
                    sanitized(e));
        }
    }

    /** Releases the SDK client; the HTTP client holds no connection that needs closing, so this only marks it. */
    void close() {
        LOG.debug("BigQuery connection '{}' closed", name);
    }

    /** Replaces bearer tokens and private keys in {@code text}; {@code null} stays {@code null}. */
    static String redact(String text) {
        if (text == null) {
            return null;
        }
        String withoutKeys = PRIVATE_KEY.matcher(text).replaceAll("-----REDACTED PRIVATE KEY-----");
        return SECRET.matcher(withoutKeys).replaceAll("$1REDACTED");
    }

    /**
     * A copy of the exception chain without secrets: an SDK exception may carry a token. It keeps the original class
     * name, the redacted message and the stack trace.
     */
    static Throwable sanitized(Throwable original) {
        if (original == null) {
            return null;
        }
        Throwable cause = original.getCause() == original ? null : original.getCause();
        Throwable copy =
                new RedactedException(original.getClass().getName(), redact(original.getMessage()), sanitized(cause));
        copy.setStackTrace(original.getStackTrace());
        return copy;
    }

    /** Stands in for an exception whose message could have carried a secret. */
    private static final class RedactedException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        RedactedException(String originalClass, String message, Throwable cause) {
            super(originalClass + (message == null ? "" : ": " + message), cause);
        }
    }
}
