/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.influxdb;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The settings of one named InfluxDB instance: URL, token, organisation, default bucket, timeouts,
 * TLS and the size limits of a call. A plain mutable bean so it binds from Spring Boot properties,
 * XML or code; {@link InfluxdbRegistry} validates a copy at startup and never mutates it
 * afterwards.
 *
 * <p>The token is only ever read from configuration, never from a process variable, and it does
 * not appear in {@link #toString()}, logs or exception messages.
 */
public class InfluxdbInstance {

    private static final Logger LOG = LoggerFactory.getLogger(InfluxdbInstance.class);

    /** The default number of rows a query returns at most. */
    public static final int DEFAULT_MAX_ROWS = 10_000;

    /** The largest allowed {@code max-rows}. */
    public static final int MAX_MAX_ROWS = 1_000_000;

    /** The default size limit of an answer, in bytes (16 MiB). */
    public static final int DEFAULT_MAX_RESPONSE_BYTES = 16 * 1024 * 1024;

    /** The largest allowed {@code max-response-bytes} (256 MiB). */
    public static final int MAX_MAX_RESPONSE_BYTES = 256 * 1024 * 1024;

    /** The default size limit of a write request body, in bytes (5 MiB). */
    public static final int DEFAULT_MAX_WRITE_BYTES = 5 * 1024 * 1024;

    /** The largest allowed {@code max-write-bytes} (25 MiB, the default request limit of InfluxDB). */
    public static final int MAX_MAX_WRITE_BYTES = 25 * 1024 * 1024;

    /** The default number of points a write sends at most. */
    public static final int DEFAULT_MAX_POINTS = 10_000;

    /** The largest allowed {@code max-points}. */
    public static final int MAX_MAX_POINTS = 1_000_000;

    private String url;
    private String token;
    private String org;
    private String bucket;
    private Duration connectTimeout = Duration.ofSeconds(10);
    private Duration requestTimeout = Duration.ofSeconds(30);
    private int maxResponseBytes = DEFAULT_MAX_RESPONSE_BYTES;
    private int maxRows = DEFAULT_MAX_ROWS;
    private int maxPoints = DEFAULT_MAX_POINTS;
    private int maxWriteBytes = DEFAULT_MAX_WRITE_BYTES;
    private boolean allowInsecureHttp;
    private String caCertificateFile;

    public String getUrl() {
        return url;
    }

    public void setUrl(String url) {
        String text = url == null || url.isBlank() ? null : url.trim();
        while (text != null && text.endsWith("/")) {
            text = text.substring(0, text.length() - 1);
        }
        this.url = text;
    }

    public String getToken() {
        return token;
    }

    public void setToken(String token) {
        this.token = token == null || token.isBlank() ? null : token.trim();
    }

    public String getOrg() {
        return org;
    }

    public void setOrg(String org) {
        this.org = org == null || org.isBlank() ? null : org.trim();
    }

    public String getBucket() {
        return bucket;
    }

    public void setBucket(String bucket) {
        this.bucket = bucket == null || bucket.isBlank() ? null : bucket.trim();
    }

    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    public Duration getRequestTimeout() {
        return requestTimeout;
    }

    public void setRequestTimeout(Duration requestTimeout) {
        this.requestTimeout = requestTimeout;
    }

    public int getMaxResponseBytes() {
        return maxResponseBytes;
    }

    public void setMaxResponseBytes(int maxResponseBytes) {
        this.maxResponseBytes = maxResponseBytes;
    }

    public int getMaxRows() {
        return maxRows;
    }

    public void setMaxRows(int maxRows) {
        this.maxRows = maxRows;
    }

    public int getMaxPoints() {
        return maxPoints;
    }

    public void setMaxPoints(int maxPoints) {
        this.maxPoints = maxPoints;
    }

    public int getMaxWriteBytes() {
        return maxWriteBytes;
    }

    public void setMaxWriteBytes(int maxWriteBytes) {
        this.maxWriteBytes = maxWriteBytes;
    }

    public boolean isAllowInsecureHttp() {
        return allowInsecureHttp;
    }

    public void setAllowInsecureHttp(boolean allowInsecureHttp) {
        this.allowInsecureHttp = allowInsecureHttp;
    }

    public String getCaCertificateFile() {
        return caCertificateFile;
    }

    public void setCaCertificateFile(String caCertificateFile) {
        this.caCertificateFile =
                caCertificateFile == null || caCertificateFile.isBlank() ? null : caCertificateFile.trim();
    }

    /** A field-wise copy; every field is an immutable value. */
    InfluxdbInstance copy() {
        InfluxdbInstance copy = new InfluxdbInstance();
        copy.url = url;
        copy.token = token;
        copy.org = org;
        copy.bucket = bucket;
        copy.connectTimeout = connectTimeout;
        copy.requestTimeout = requestTimeout;
        copy.maxResponseBytes = maxResponseBytes;
        copy.maxRows = maxRows;
        copy.maxPoints = maxPoints;
        copy.maxWriteBytes = maxWriteBytes;
        copy.allowInsecureHttp = allowInsecureHttp;
        copy.caCertificateFile = caCertificateFile;
        return copy;
    }

    /**
     * Checks the settings.
     *
     * @param name the name of the instance, for the messages
     * @throws InfluxdbException naming the property that is missing or invalid
     */
    void validate(String name) {
        String where = "connection '" + name + "': ";
        if (url == null) {
            throw new InfluxdbException(where + "url is required");
        }
        checkUrl(where, url, allowInsecureHttp);
        if (token == null) {
            throw new InfluxdbException(where + "token is required (an InfluxDB API token, from the environment)");
        }
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            if (c <= ' ' || c > '~') {
                throw new InfluxdbException(
                        where + "token must consist of printable ASCII characters without spaces, was invalid");
            }
        }
        if (org == null) {
            throw new InfluxdbException(where + "org is required (the organisation name or id)");
        }
        checkPositive(where, "connect-timeout", connectTimeout);
        checkPositive(where, "request-timeout", requestTimeout);
        checkRange(where, "max-response-bytes", maxResponseBytes, 1024, MAX_MAX_RESPONSE_BYTES);
        checkRange(where, "max-rows", maxRows, 1, MAX_MAX_ROWS);
        checkRange(where, "max-points", maxPoints, 1, MAX_MAX_POINTS);
        checkRange(where, "max-write-bytes", maxWriteBytes, 1024, MAX_MAX_WRITE_BYTES);
        if (caCertificateFile != null && !Files.isReadable(Path.of(caCertificateFile))) {
            throw new InfluxdbException(where + "ca-certificate-file is not a readable file: " + caCertificateFile);
        }
    }

    private static void checkUrl(String where, String value, boolean allowInsecureHttp) {
        try {
            URI uri = URI.create(value);
            String host = uri.getHost();
            boolean https = "https".equals(uri.getScheme());
            boolean http = "http".equals(uri.getScheme());
            boolean loopback =
                    host != null && (host.equals("localhost") || host.equals("127.0.0.1") || host.equals("[::1]"));
            if (host == null
                    || !(https || http)
                    || uri.getRawQuery() != null
                    || uri.getRawFragment() != null
                    || uri.getRawUserInfo() != null) {
                throw new IllegalArgumentException("an absolute http(s) URL is required");
            }
            if (http && !loopback && !allowInsecureHttp) {
                throw new InfluxdbException(where + "url uses http for a host that is not loopback: use https, or set"
                        + " allow-insecure-http=true to accept that the token and the data travel unencrypted");
            }
            if (http && !loopback) {
                // the host only, never the URL
                LOG.warn("{}allow-insecure-http is set: requests to {} are sent without TLS", where, host);
            }
        } catch (IllegalArgumentException e) {
            // not chained: the JDK puts the whole URL, user info included, into the message of the cause
            throw new InfluxdbException(
                    where + "url is not a valid absolute http(s) URL without user info, query or fragment");
        }
    }

    private static void checkPositive(String where, String property, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new InfluxdbException(where + property + " must be a positive duration, was " + value);
        }
    }

    private static void checkRange(String where, String property, int value, int min, int max) {
        if (value < min || value > max) {
            throw new InfluxdbException(
                    where + property + " must be between " + min + " and " + max + ", was " + value);
        }
    }

    @Override
    public String toString() {
        return "InfluxdbInstance[url=" + url + ", org=" + org + ", bucket=" + bucket + ", connectTimeout="
                + connectTimeout + ", requestTimeout=" + requestTimeout + ", maxResponseBytes=" + maxResponseBytes
                + ", maxRows=" + maxRows + ", maxPoints=" + maxPoints + ", maxWriteBytes=" + maxWriteBytes
                + ", allowInsecureHttp=" + allowInsecureHttp + ", caCertificateFile=" + caCertificateFile
                + ", token hidden]";
    }
}
