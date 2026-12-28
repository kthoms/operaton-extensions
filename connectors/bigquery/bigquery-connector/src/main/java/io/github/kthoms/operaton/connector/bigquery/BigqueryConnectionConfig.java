/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Configuration of one named BigQuery connection (a project, with the limits that bound every call). A plain
 * mutable bean so it binds from Spring Boot properties, XML or code; {@link BigqueryConnectionRegistry} validates it
 * at startup and works on a copy afterwards. Secrets never appear in {@link #toString()}.
 *
 * <p>At most one way to authenticate is configured:
 *
 * <ul>
 *   <li>{@code credentialsFile}: the path of a service account key file (JSON);
 *   <li>{@code credentialsJson}: the content of a service account key (JSON), for example from a secret;
 *   <li>{@code anonymous}: no credentials, for an emulator ({@code endpoint});
 *   <li>none of them: Application Default Credentials (environment variable {@code GOOGLE_APPLICATION_CREDENTIALS},
 *       gcloud user credentials, workload identity, the metadata server).
 * </ul>
 */
public class BigqueryConnectionConfig {

    private static final Logger LOG = LoggerFactory.getLogger(BigqueryConnectionConfig.class);

    /** Default {@code maximum-bytes-billed}: 1 GiB (1,073,741,824 bytes), about 0.006 USD of on-demand analysis. */
    public static final long DEFAULT_MAXIMUM_BYTES_BILLED = 1L << 30;

    /** Default row limit of a query. */
    public static final int DEFAULT_ROW_LIMIT = 1000;

    /** The largest row limit that can be configured or passed to a call. */
    public static final int ROW_LIMIT_CEILING = 1_000_000;

    /** Default cap of the JSON text of a query result: 1 MiB. */
    public static final long DEFAULT_MAX_RESULT_BYTES = 1L << 20;

    /** The largest result cap that can be configured: 64 MiB, the text is held in memory. */
    public static final long MAX_BYTES_CEILING = 64L << 20;

    /**
     * Ceiling of {@code max-insert-bytes}: the request size limit of {@code tabledata.insertAll}, see
     * https://cloud.google.com/bigquery/quotas#streaming_inserts.
     */
    public static final long MAX_INSERT_BYTES_CEILING = 10L << 20;

    /** Ceiling of the HTTP timeouts, which the HTTP client takes as an int of milliseconds (about 24 days). */
    static final Duration MAX_HTTP_TIMEOUT = Duration.ofMillis(Integer.MAX_VALUE);

    /** Ceiling of {@code max-retry-wait}: 5 minutes. */
    static final Duration MAX_RETRY_WAIT_CEILING = Duration.ofMinutes(5);

    /** Ceiling of {@code retry-delay}: 5 minutes (the backoff doubles it up to 1024 times). */
    static final Duration RETRY_DELAY_CEILING = Duration.ofMinutes(5);

    /** Ceiling of {@code job-timeout} and {@code max-call-duration}: 24 hours. */
    static final Duration CALL_DURATION_CEILING = Duration.ofHours(24);

    /** The most rows one insert call may carry (the limit of the streaming API is 50,000 rows per request). */
    public static final int MAX_INSERT_ROWS_CEILING = 10_000;

    /** Names of datasets and tables: letters, digits, underscore, dash; at most 1024 characters. */
    static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z0-9_-]{1,1024}");

    /** A Cloud Storage bucket name. */
    static final Pattern BUCKET = Pattern.compile("[a-z0-9][a-z0-9._-]{1,220}[a-z0-9]");

    private static final Pattern PROJECT = Pattern.compile("[a-z][a-z0-9.:-]{4,60}[a-z0-9]");
    private static final Pattern LOCATION = Pattern.compile("[A-Za-z0-9-]{2,40}");

    private String projectId;
    private String location;
    private String endpoint;
    private String credentialsFile;
    private String credentialsJson;
    private boolean anonymous;
    private String defaultDataset;
    private Map<String, String> queries = new LinkedHashMap<>();
    private boolean allowInlineQueries;
    private List<String> allowedDatasets = new ArrayList<>();
    private List<String> allowedSourceBuckets = new ArrayList<>();
    private boolean allowWriteTruncate;
    private long maximumBytesBilled = DEFAULT_MAXIMUM_BYTES_BILLED;
    private int defaultRowLimit = DEFAULT_ROW_LIMIT;
    private int maxRowLimit = 100_000;
    private long maxResultBytes = DEFAULT_MAX_RESULT_BYTES;
    private int maxInsertRows = 1000;
    private long maxInsertBytes = 1L << 20;
    private Duration jobTimeout = Duration.ofSeconds(60);
    private Duration maxCallDuration = Duration.ofSeconds(120);
    private Duration connectTimeout = Duration.ofSeconds(10);
    private Duration readTimeout = Duration.ofSeconds(60);
    private int maxRetries = 3;
    private Duration retryDelay = Duration.ofMillis(500);
    private Duration maxRetryWait = Duration.ofSeconds(10);
    private boolean allowInsecureHttp;

    /** The Google Cloud project that runs and bills the jobs and holds the tables; required. */
    public String getProjectId() {
        return projectId;
    }

    public void setProjectId(String projectId) {
        this.projectId = blankToNull(projectId);
    }

    /** The location (region) jobs run in, for example {@code EU}; defaults to the location of the datasets. */
    public String getLocation() {
        return location;
    }

    public void setLocation(String location) {
        this.location = blankToNull(location);
    }

    /** Service endpoint, for example {@code http://127.0.0.1:9050} (the BigQuery emulator); defaults to Google's. */
    public String getEndpoint() {
        return endpoint;
    }

    public void setEndpoint(String endpoint) {
        this.endpoint = blankToNull(endpoint);
    }

    /** Path of a service account key file; exclusive with {@code credentialsJson} and {@code anonymous}. */
    public String getCredentialsFile() {
        return credentialsFile;
    }

    public void setCredentialsFile(String credentialsFile) {
        this.credentialsFile = blankToNull(credentialsFile);
    }

    /** Content of a service account key; exclusive with {@code credentialsFile} and {@code anonymous}. */
    public String getCredentialsJson() {
        return credentialsJson;
    }

    public void setCredentialsJson(String credentialsJson) {
        this.credentialsJson = blankToNull(credentialsJson);
    }

    /** No credentials, for an emulator; requires {@code endpoint}. */
    public boolean isAnonymous() {
        return anonymous;
    }

    public void setAnonymous(boolean anonymous) {
        this.anonymous = anonymous;
    }

    /** Dataset that unqualified table names in queries resolve to; optional. */
    public String getDefaultDataset() {
        return defaultDataset;
    }

    public void setDefaultDataset(String defaultDataset) {
        this.defaultDataset = blankToNull(defaultDataset);
    }

    /** Named queries (name to SQL text) that a call selects with {@code queryName}; the SQL is configuration, not input. */
    public Map<String, String> getQueries() {
        return queries;
    }

    public void setQueries(Map<String, String> queries) {
        this.queries = queries == null ? new LinkedHashMap<>() : new LinkedHashMap<>(queries);
    }

    /**
     * Allows a call to pass the SQL text itself ({@code query}). Off by default: then only the named
     * {@code queries} of the configuration run, and nobody who can edit a process model can run SQL of their own
     * choosing with the credentials of the connection.
     */
    public boolean isAllowInlineQueries() {
        return allowInlineQueries;
    }

    public void setAllowInlineQueries(boolean allowInlineQueries) {
        this.allowInlineQueries = allowInlineQueries;
    }

    /** The datasets that insert and load calls may write to; empty means any dataset of the project. */
    public List<String> getAllowedDatasets() {
        return allowedDatasets;
    }

    public void setAllowedDatasets(List<String> allowedDatasets) {
        this.allowedDatasets = allowedDatasets == null ? new ArrayList<>() : new ArrayList<>(allowedDatasets);
    }

    /**
     * Cloud Storage buckets a load may read from; empty (the default) means any bucket the service account can read.
     */
    public List<String> getAllowedSourceBuckets() {
        return allowedSourceBuckets;
    }

    public void setAllowedSourceBuckets(List<String> allowedSourceBuckets) {
        this.allowedSourceBuckets =
                allowedSourceBuckets == null ? new ArrayList<>() : new ArrayList<>(allowedSourceBuckets);
    }

    /** Whether a load may use {@code writeDisposition=WRITE_TRUNCATE}, which replaces the table; default false. */
    public boolean isAllowWriteTruncate() {
        return allowWriteTruncate;
    }

    public void setAllowWriteTruncate(boolean allowWriteTruncate) {
        this.allowWriteTruncate = allowWriteTruncate;
    }

    /** The most bytes a query may bill; BigQuery fails a job that would bill more, without running it. A call may only lower it. */
    public long getMaximumBytesBilled() {
        return maximumBytesBilled;
    }

    public void setMaximumBytesBilled(long maximumBytesBilled) {
        this.maximumBytesBilled = maximumBytesBilled;
    }

    /** Rows a query returns when the call gives no {@code maxRows}. */
    public int getDefaultRowLimit() {
        return defaultRowLimit;
    }

    public void setDefaultRowLimit(int defaultRowLimit) {
        this.defaultRowLimit = defaultRowLimit;
    }

    /** The most rows a call may ask for with {@code maxRows}. */
    public int getMaxRowLimit() {
        return maxRowLimit;
    }

    public void setMaxRowLimit(int maxRowLimit) {
        this.maxRowLimit = maxRowLimit;
    }

    /** Cap, in UTF-8 bytes, of the JSON text of the result rows; a larger result fails the call. */
    public long getMaxResultBytes() {
        return maxResultBytes;
    }

    public void setMaxResultBytes(long maxResultBytes) {
        this.maxResultBytes = maxResultBytes;
    }

    /** The most rows one insert call may carry. */
    public int getMaxInsertRows() {
        return maxInsertRows;
    }

    public void setMaxInsertRows(int maxInsertRows) {
        this.maxInsertRows = maxInsertRows;
    }

    /** Cap, in UTF-8 bytes, of the JSON of the rows of one insert call. */
    public long getMaxInsertBytes() {
        return maxInsertBytes;
    }

    public void setMaxInsertBytes(long maxInsertBytes) {
        this.maxInsertBytes = maxInsertBytes;
    }

    /** Default time a query or load job may run; BigQuery cancels the job after it, and so does the connector. */
    public Duration getJobTimeout() {
        return jobTimeout;
    }

    public void setJobTimeout(Duration jobTimeout) {
        this.jobTimeout = jobTimeout;
    }

    /**
     * Upper bound of one whole connector call: creating the job, waiting for it, reading the result and every retry
     * and wait in between. At least {@code jobTimeout}; a call's own {@code timeout} cannot exceed it.
     */
    public Duration getMaxCallDuration() {
        return maxCallDuration;
    }

    public void setMaxCallDuration(Duration maxCallDuration) {
        this.maxCallDuration = maxCallDuration;
    }

    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    /** Timeout of each read on the HTTP connection, one request. */
    public Duration getReadTimeout() {
        return readTimeout;
    }

    public void setReadTimeout(Duration readTimeout) {
        this.readTimeout = readTimeout;
    }

    /** How often a request that failed with a connection error, 408, 429 or 5xx is repeated (0 to 10). */
    public int getMaxRetries() {
        return maxRetries;
    }

    public void setMaxRetries(int maxRetries) {
        this.maxRetries = maxRetries;
    }

    /** Base delay of the exponential backoff between repeated requests. */
    public Duration getRetryDelay() {
        return retryDelay;
    }

    public void setRetryDelay(Duration retryDelay) {
        this.retryDelay = retryDelay;
    }

    /**
     * The longest wait BigQuery may ask for with {@code Retry-After} that the connector honours (default 10 s, at most 5
     * minutes). A longer requested wait fails the call at once, so the engine's job retry takes over instead of the job
     * thread sleeping.
     */
    public Duration getMaxRetryWait() {
        return maxRetryWait;
    }

    public void setMaxRetryWait(Duration maxRetryWait) {
        this.maxRetryWait = maxRetryWait;
    }

    /**
     * Allows an {@code http://} endpoint that is not a loopback address. Off by default: with it off, a bearer token
     * never travels in clear text to another host.
     */
    public boolean isAllowInsecureHttp() {
        return allowInsecureHttp;
    }

    public void setAllowInsecureHttp(boolean allowInsecureHttp) {
        this.allowInsecureHttp = allowInsecureHttp;
    }

    /** An independent copy: the registry works on a snapshot that later setter calls cannot change. */
    BigqueryConnectionConfig copy() {
        BigqueryConnectionConfig c = new BigqueryConnectionConfig();
        c.projectId = projectId;
        c.location = location;
        c.endpoint = endpoint;
        c.credentialsFile = credentialsFile;
        c.credentialsJson = credentialsJson;
        c.anonymous = anonymous;
        c.defaultDataset = defaultDataset;
        c.queries = new LinkedHashMap<>(queries);
        c.allowInlineQueries = allowInlineQueries;
        c.allowedDatasets = new ArrayList<>(allowedDatasets);
        c.allowedSourceBuckets = new ArrayList<>(allowedSourceBuckets);
        c.allowWriteTruncate = allowWriteTruncate;
        c.maximumBytesBilled = maximumBytesBilled;
        c.defaultRowLimit = defaultRowLimit;
        c.maxRowLimit = maxRowLimit;
        c.maxResultBytes = maxResultBytes;
        c.maxInsertRows = maxInsertRows;
        c.maxInsertBytes = maxInsertBytes;
        c.jobTimeout = jobTimeout;
        c.maxCallDuration = maxCallDuration;
        c.connectTimeout = connectTimeout;
        c.readTimeout = readTimeout;
        c.maxRetries = maxRetries;
        c.retryDelay = retryDelay;
        c.maxRetryWait = maxRetryWait;
        c.allowInsecureHttp = allowInsecureHttp;
        return c;
    }

    /** Checks the configuration; throws {@link BigqueryConnectorException} naming the connection and the property. */
    void validate(String connectionName) {
        String where = "BigQuery connection '" + connectionName + "': ";
        if (projectId == null) {
            throw new BigqueryConnectorException(where + "project-id is required");
        }
        if (!PROJECT.matcher(projectId).matches()) {
            throw new BigqueryConnectorException(
                    where + "project-id is not a Google Cloud project id (6 to 63 lower-case letters, digits, '-', '.',"
                            + " ':'), was '" + projectId + "'");
        }
        if (location != null && !LOCATION.matcher(location).matches()) {
            throw new BigqueryConnectorException(
                    where + "location must be a BigQuery location such as EU or europe-west3, was '" + location + "'");
        }
        checkEndpoint(where);
        int credentials = (credentialsFile != null ? 1 : 0) + (credentialsJson != null ? 1 : 0) + (anonymous ? 1 : 0);
        if (credentials > 1) {
            throw new BigqueryConnectorException(
                    where + "credentials-file, credentials-json and anonymous are mutually exclusive");
        }
        if (anonymous && endpoint == null) {
            throw new BigqueryConnectorException(where
                    + "anonymous requires an endpoint (an emulator); against BigQuery itself use credentials or leave"
                    + " the credentials unset for Application Default Credentials");
        }
        if (defaultDataset != null) {
            checkIdentifier(where, "default-dataset", defaultDataset);
        }
        queries.forEach((name, sql) -> {
            if (name == null || !IDENTIFIER.matcher(name).matches()) {
                throw new BigqueryConnectorException(where
                        + "the name of a query under queries must be letters, digits, '_' or '-', was '" + name + "'");
            }
            if (sql == null || sql.isBlank()) {
                throw new BigqueryConnectorException(where + "query '" + name + "' has no SQL text");
            }
        });
        for (String dataset : allowedDatasets) {
            checkIdentifier(where, "allowed-datasets", dataset);
        }
        for (String bucket : allowedSourceBuckets) {
            if (bucket == null || !BUCKET.matcher(bucket).matches()) {
                throw new BigqueryConnectorException(where + "allowed-source-buckets must hold bucket names (lower-case"
                        + " letters, digits, '.', '_' and '-', 3 to 222 characters), one was '" + bucket + "'");
            }
        }
        if (maximumBytesBilled < 1) {
            throw new BigqueryConnectorException(
                    where + "maximum-bytes-billed must be at least 1, was " + maximumBytesBilled);
        }
        if (defaultRowLimit < 1 || defaultRowLimit > ROW_LIMIT_CEILING) {
            throw new BigqueryConnectorException(where + "default-row-limit must be between 1 and " + ROW_LIMIT_CEILING
                    + ", was " + defaultRowLimit);
        }
        if (maxRowLimit < defaultRowLimit || maxRowLimit > ROW_LIMIT_CEILING) {
            throw new BigqueryConnectorException(where + "max-row-limit must be between default-row-limit ("
                    + defaultRowLimit + ") and " + ROW_LIMIT_CEILING + ", was " + maxRowLimit);
        }
        checkBytes(where, "max-result-bytes", maxResultBytes);
        if (maxInsertBytes < 1 || maxInsertBytes > MAX_INSERT_BYTES_CEILING) {
            throw new BigqueryConnectorException(where + "max-insert-bytes must be between 1 and "
                    + MAX_INSERT_BYTES_CEILING + " (the 10 MB request limit of insertAll), was " + maxInsertBytes);
        }
        if (maxInsertRows < 1 || maxInsertRows > MAX_INSERT_ROWS_CEILING) {
            throw new BigqueryConnectorException(where + "max-insert-rows must be between 1 and "
                    + MAX_INSERT_ROWS_CEILING + ", was " + maxInsertRows);
        }
        checkPositive(where, "job-timeout", jobTimeout);
        checkPositive(where, "max-call-duration", maxCallDuration);
        checkPositive(where, "connect-timeout", connectTimeout);
        checkPositive(where, "read-timeout", readTimeout);
        checkPositive(where, "retry-delay", retryDelay);
        checkPositive(where, "max-retry-wait", maxRetryWait);
        checkAtMost(where, "retry-delay", retryDelay, RETRY_DELAY_CEILING);
        checkAtMost(where, "job-timeout", jobTimeout, CALL_DURATION_CEILING);
        checkAtMost(where, "max-call-duration", maxCallDuration, CALL_DURATION_CEILING);
        if (maxRetryWait.compareTo(MAX_RETRY_WAIT_CEILING) > 0) {
            throw new BigqueryConnectorException(
                    where + "max-retry-wait must be at most " + MAX_RETRY_WAIT_CEILING + ", was " + maxRetryWait);
        }
        if (connectTimeout.compareTo(MAX_HTTP_TIMEOUT) > 0) {
            throw new BigqueryConnectorException(where + "connect-timeout must be at most " + MAX_HTTP_TIMEOUT
                    + " (2147483647 ms), was " + connectTimeout);
        }
        if (readTimeout.compareTo(MAX_HTTP_TIMEOUT) > 0) {
            throw new BigqueryConnectorException(where + "read-timeout must be at most " + MAX_HTTP_TIMEOUT
                    + " (2147483647 ms), was " + readTimeout);
        }
        if (readTimeout.compareTo(maxCallDuration) > 0) {
            throw new BigqueryConnectorException(where + "read-timeout (" + readTimeout
                    + ") must be at most max-call-duration (" + maxCallDuration
                    + "), or one request could outlast the call");
        }
        if (maxCallDuration.compareTo(jobTimeout) < 0) {
            throw new BigqueryConnectorException(where + "max-call-duration (" + maxCallDuration
                    + ") must be at least job-timeout (" + jobTimeout + ")");
        }
        if (maxRetries < 0 || maxRetries > 10) {
            throw new BigqueryConnectorException(where + "max-retries must be between 0 and 10, was " + maxRetries);
        }
    }

    /** Logs, once per connection at startup, that {@code allow-insecure-http} lets credentials travel in clear text. */
    void warnAboutInsecureHttp(String connectionName) {
        if (allowInsecureHttp && endpoint != null) {
            URI uri = URI.create(endpoint);
            if ("http".equalsIgnoreCase(uri.getScheme()) && !isLoopback(uri.getHost())) {
                LOG.warn(
                        "BigQuery connection '{}': allow-insecure-http is set and the endpoint {} uses plain http for a"
                                + " host that is not a loopback address; credentials travel in clear text",
                        connectionName,
                        endpoint);
            }
        }
    }

    private void checkEndpoint(String where) {
        if (endpoint == null) {
            return;
        }
        URI uri;
        try {
            uri = URI.create(endpoint);
            if (uri.getScheme() == null || uri.getHost() == null) {
                throw new IllegalArgumentException("scheme and host are required");
            }
            if (!uri.getScheme().equalsIgnoreCase("http") && !uri.getScheme().equalsIgnoreCase("https")) {
                throw new IllegalArgumentException("the scheme must be http or https");
            }
        } catch (IllegalArgumentException e) {
            // neither the value nor the parser's text (which quotes it) nor the cause: the endpoint may carry a
            // password
            String problem = e.getCause() instanceof java.net.URISyntaxException syntax
                    ? "syntax error at index " + syntax.getIndex() + ": " + syntax.getReason()
                    : e.getMessage();
            throw new BigqueryConnectorException(where + "endpoint is not a valid URL (" + problem + "; the value is"
                    + " left out of this message)");
        }
        if (uri.getRawQuery() != null || uri.getUserInfo() != null) {
            throw new BigqueryConnectorException(where + "endpoint must not contain a query or credentials");
        }
        if ("http".equalsIgnoreCase(uri.getScheme()) && !allowInsecureHttp && !isLoopback(uri.getHost())) {
            throw new BigqueryConnectorException(where + "endpoint " + endpoint
                    + " uses plain http for a host that is not a loopback address; use https or set"
                    + " allow-insecure-http (credentials would travel in clear text)");
        }
    }

    private static boolean isLoopback(String host) {
        if (host == null) {
            return false;
        }
        String h = host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
        return h.equalsIgnoreCase("localhost")
                || h.toLowerCase(Locale.ROOT).endsWith(".localhost")
                || h.equals("::1")
                || h.matches("127(\\.\\d{1,3}){3}");
    }

    private static void checkIdentifier(String where, String property, String value) {
        if (value == null || !IDENTIFIER.matcher(value).matches()) {
            throw new BigqueryConnectorException(where + property
                    + " must consist of letters, digits, '_' and '-' (1 to 1024 characters), was '" + value + "'");
        }
    }

    private static void checkBytes(String where, String property, long value) {
        if (value < 1 || value > MAX_BYTES_CEILING) {
            throw new BigqueryConnectorException(
                    where + property + " must be between 1 and " + MAX_BYTES_CEILING + ", was " + value);
        }
    }

    private static void checkPositive(String where, String property, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new BigqueryConnectorException(where + property + " must be a positive duration, was " + value);
        }
    }

    private static void checkAtMost(String where, String property, Duration value, Duration ceiling) {
        if (value.compareTo(ceiling) > 0) {
            throw new BigqueryConnectorException(where + property + " must be at most " + ceiling + ", was " + value);
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    @Override
    public String toString() {
        String credentials = credentialsFile != null
                ? "credentials-file"
                : credentialsJson != null
                        ? "credentials-json"
                        : anonymous ? "anonymous" : "application-default-credentials";
        return "BigqueryConnectionConfig[project=" + projectId + ", location=" + location + ", endpoint=" + endpoint
                + ", credentials=" + credentials + "]";
    }
}
