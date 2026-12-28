/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.influxdb;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The calls to one InfluxDB instance over the documented v2 HTTP API: {@code /api/v2/write},
 * {@code /api/v2/query} and {@code /api/v2/delete}, with the plain JDK {@link HttpClient}. Every
 * call has one deadline that covers sending the request and reading the whole answer
 * ({@code request-timeout}); answers are read size-bounded; redirects are never followed, so the
 * token goes to the configured host only. No call is retried here: the engine's job retry repeats a
 * failed step.
 *
 * <p>Thread-safe: the settings are an immutable copy and the {@link HttpClient} is thread-safe.
 */
final class InfluxdbClient {

    private static final Logger LOG = LoggerFactory.getLogger(InfluxdbClient.class);

    /** How much of an error answer is read; it is only inspected for its error code. */
    private static final int ERROR_BODY_LIMIT = 64 * 1024;

    /** The longest Flux script accepted, in characters. */
    static final int MAX_QUERY_LENGTH = 256 * 1024;

    private static final Set<String> WRITE_KEYS = Set.of("connection", "bucket", "points", "precision");
    private static final Set<String> QUERY_KEYS = Set.of("connection", "query", "params", "maxRows", "truncate");
    private static final Set<String> DELETE_KEYS =
            Set.of("connection", "bucket", "start", "stop", "predicate", "measurement", "tags", "deleteAll");

    /** The error codes InfluxDB documents; any other value of an error body is not copied. */
    private static final Set<String> ERROR_CODES = Set.of(
            "internal error",
            "not found",
            "conflict",
            "invalid",
            "unprocessable entity",
            "empty value",
            "unavailable",
            "forbidden",
            "too many requests",
            "unauthorized",
            "method not allowed",
            "request too large",
            "unsupported media type");

    private static final Pattern ERROR_CODE = Pattern.compile("\"code\"\\s*:\\s*\"([a-z ]{1,32})\"");
    private static final Pattern SERVER_VERSION = Pattern.compile("[A-Za-z0-9._+-]{1,64}");
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,63}");
    private static final Pattern TAG_KEY = Pattern.compile("[A-Za-z_][A-Za-z0-9_.-]{0,127}");

    private final String name;
    private final InfluxdbInstance settings;
    private final HttpClient http;

    InfluxdbClient(String name, InfluxdbInstance settings) {
        this.name = name;
        this.settings = settings;
        HttpClient.Builder builder = HttpClient.newBuilder()
                .connectTimeout(settings.getConnectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .version(HttpClient.Version.HTTP_1_1);
        if (settings.getCaCertificateFile() != null) {
            builder.sslContext(trusting(name, Path.of(settings.getCaCertificateFile())));
        }
        this.http = builder.build();
    }

    /** An SSL context that trusts exactly the certificates of a PEM file. */
    private static SSLContext trusting(String name, Path pem) {
        try (InputStream in = Files.newInputStream(pem)) {
            Collection<? extends Certificate> certificates =
                    CertificateFactory.getInstance("X.509").generateCertificates(in);
            if (certificates.isEmpty()) {
                throw new InfluxdbException(
                        "connection '" + name + "': ca-certificate-file holds no certificate: " + pem);
            }
            KeyStore store = KeyStore.getInstance("PKCS12");
            store.load(null, null);
            int index = 0;
            for (Certificate certificate : certificates) {
                store.setCertificateEntry("ca-" + index++, certificate);
            }
            TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            factory.init(store);
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(null, factory.getTrustManagers(), null);
            return context;
        } catch (IOException | GeneralSecurityException e) {
            throw new InfluxdbException(
                    "connection '" + name + "': ca-certificate-file cannot be read as PEM certificates: " + pem, e);
        }
    }

    /**
     * Closes the HTTP client where the JDK has it closeable (Java 21 and newer); older JDKs hold nothing to close.
     * A failure is logged, never silent. On Java 21 and newer {@code HttpClient.close()} waits for running requests,
     * and none runs longer than {@code request-timeout} (plus the connect timeout), so closing is bounded by that.
     */
    void close() {
        if (http instanceof AutoCloseable closeable) {
            try {
                closeable.close();
            } catch (Exception e) {
                LOG.warn(
                        "closing the HTTP client of connection '{}' failed: {}",
                        name,
                        e.getClass().getSimpleName());
            }
        }
    }

    /**
     * Runs one operation.
     *
     * @param operation the operation
     * @param parameters the call parameters
     * @return the result values
     */
    Map<String, Object> execute(InfluxdbOperation operation, Map<String, Object> parameters) {
        Params params = new Params(parameters, operation.connectorId());
        return switch (operation) {
            case WRITE -> write(params);
            case QUERY -> query(params);
            case DELETE -> delete(params);
        };
    }

    private Map<String, Object> write(Params params) {
        params.requireKnown(WRITE_KEYS);
        String bucket = bucket(params);
        String givenPrecision = params.string("precision");
        LineProtocol.Precision precision =
                givenPrecision == null ? LineProtocol.Precision.MS : LineProtocol.Precision.parse(givenPrecision);
        List<Map<String, Object>> points = params.mapList("points");
        if (points == null) {
            throw new InfluxdbException(params.operation() + ": parameter 'points' is required");
        }
        byte[] body;
        try {
            body = LineProtocol.build(points, precision, settings.getMaxPoints(), settings.getMaxWriteBytes());
        } catch (InfluxdbException e) {
            throw located(params.operation(), e);
        }
        HttpRequest request = request(
                        "/api/v2/write", "org", settings.getOrg(), "bucket", bucket, "precision", precision.wire())
                .header("Content-Type", "text/plain; charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                .build();
        Reply reply = send(params.operation(), request, 0);
        Map<String, Object> result = confirmed(params.operation(), reply);
        result.put("pointCount", points.size());
        return result;
    }

    private Map<String, Object> query(Params params) {
        params.requireKnown(QUERY_KEYS);
        String flux = params.required("query");
        if (flux.length() > MAX_QUERY_LENGTH) {
            throw new InfluxdbException(
                    params.operation() + ": parameter 'query' is longer than " + MAX_QUERY_LENGTH + " characters");
        }
        Integer requested = params.integer("maxRows", 1, settings.getMaxRows());
        int maxRows = requested == null ? settings.getMaxRows() : requested;
        boolean truncate = params.bool("truncate");
        Map<String, Object> extern = fluxExtern(params);

        Map<String, Object> dialect = new LinkedHashMap<>();
        dialect.put("annotations", List.of("datatype"));
        dialect.put("header", true);
        dialect.put("delimiter", ",");
        dialect.put("dateTimeFormat", "RFC3339Nano");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("query", flux);
        body.put("type", "flux");
        body.put("dialect", dialect);
        if (extern != null) {
            body.put("extern", extern);
        }
        HttpRequest request = request("/api/v2/query", "org", settings.getOrg())
                .header("Content-Type", "application/json")
                .header("Accept", "application/csv")
                .POST(HttpRequest.BodyPublishers.ofString(Json.write(body)))
                .build();
        Reply reply = send(params.operation(), request, settings.getMaxResponseBytes());
        FluxCsv.Rows rows;
        try {
            rows = FluxCsv.parse(new String(reply.body.bytes(), StandardCharsets.UTF_8), maxRows, truncate);
        } catch (InfluxdbException e) {
            throw located(params.operation(), e);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("rows", rows.rows());
        result.put("rowCount", rows.rows().size());
        result.put("truncated", rows.truncated());
        return result;
    }

    /**
     * The values of {@code params} as the Flux AST of one statement, {@code params = {name: value, ...}}, for the
     * {@code extern} field of the query request. InfluxDB 2.7 has no {@code params} field in its query API (the
     * answer is {@code undefined identifier params}); an {@code extern} file is the documented way to hand a query
     * typed values that never pass through the query text, and the query reads them as {@code params.name}.
     */
    private Map<String, Object> fluxExtern(Params params) {
        Map<String, Object> given = params.map("params");
        if (given == null || given.isEmpty()) {
            return null;
        }
        List<Object> properties = new ArrayList<>();
        given.forEach((key, value) -> {
            if (!IDENTIFIER.matcher(key).matches()) {
                throw new InfluxdbException(params.operation() + ": a params key"
                        + " is not a Flux identifier (letters, digits and underscore, not starting with a digit)");
            }
            Map<String, Object> property = new LinkedHashMap<>();
            property.put("type", "Property");
            property.put("key", node("Identifier", "name", key));
            property.put("value", fluxLiteral(params.operation(), key, value, 0));
            properties.add(property);
        });
        Map<String, Object> assignment = new LinkedHashMap<>();
        assignment.put("type", "VariableAssignment");
        assignment.put("id", node("Identifier", "name", "params"));
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("type", "ObjectExpression");
        record.put("properties", properties);
        assignment.put("init", record);
        Map<String, Object> file = new LinkedHashMap<>();
        file.put("type", "File");
        file.put("package", null);
        file.put("imports", null);
        file.put("body", List.of(assignment));
        return file;
    }

    private static Map<String, Object> node(String type, String field, Object value) {
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("type", type);
        node.put(field, value);
        return node;
    }

    private static Map<String, Object> fluxLiteral(String operation, String key, Object value, int depth) {
        if (value instanceof CharSequence text) {
            return node("StringLiteral", "value", text.toString());
        }
        if (value instanceof Boolean) {
            return node("BooleanLiteral", "value", value);
        }
        if (value instanceof Byte
                || value instanceof Short
                || value instanceof Integer
                || value instanceof Long
                || value instanceof java.math.BigInteger) {
            try {
                return node(
                        "IntegerLiteral",
                        "value",
                        Long.toString(new java.math.BigInteger(value.toString()).longValueExact()));
            } catch (ArithmeticException e) {
                throw new InfluxdbException(operation + ": a params value does not fit a 64-bit integer", e);
            }
        }
        if (value instanceof Number number) {
            double d = number.doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) {
                throw new InfluxdbException(operation + ": a params value is NaN or infinite");
            }
            return node("FloatLiteral", "value", d);
        }
        if (value instanceof Instant instant) {
            return node("DateTimeLiteral", "value", instant.toString());
        }
        if (value instanceof Date date) {
            return node("DateTimeLiteral", "value", date.toInstant().toString());
        }
        if (value instanceof OffsetDateTime offset) {
            return node("DateTimeLiteral", "value", offset.toInstant().toString());
        }
        if (value instanceof ZonedDateTime zoned) {
            return node("DateTimeLiteral", "value", zoned.toInstant().toString());
        }
        if (value instanceof Iterable<?> list && depth == 0) {
            List<Object> elements = new ArrayList<>();
            for (Object element : list) {
                elements.add(fluxLiteral(operation, key, element, depth + 1));
            }
            return node("ArrayExpression", "elements", elements);
        }
        throw new InfluxdbException(operation + ": a params value"
                + " must be text, a number, a boolean, a date or a list of those, was " + Params.typeName(value));
    }

    private Map<String, Object> delete(Params params) {
        params.requireKnown(DELETE_KEYS);
        String bucket = bucket(params);
        Instant start = instant(params, "start");
        Instant stop = instant(params, "stop");
        if (!start.isBefore(stop)) {
            throw new InfluxdbException(params.operation() + ": 'start' must be before 'stop'");
        }
        String predicate = predicate(params);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("start", start.toString());
        body.put("stop", stop.toString());
        if (predicate != null) {
            body.put("predicate", predicate);
        }
        HttpRequest request = request("/api/v2/delete", "org", settings.getOrg(), "bucket", bucket)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(Json.write(body)))
                .build();
        return confirmed(params.operation(), send(params.operation(), request, 0));
    }

    /** The delete predicate: the raw {@code predicate}, or one built from {@code measurement} and {@code tags}. */
    private static String predicate(Params params) {
        String raw = params.string("predicate");
        String measurement = params.string("measurement");
        Map<String, Object> tags = params.map("tags");
        boolean deleteAll = params.bool("deleteAll");
        if (tags != null && tags.isEmpty()) {
            // an empty map would widen the delete to the whole measurement or, alone, to a predicate-less delete
            // that only deleteAll may ask for
            throw new InfluxdbException(params.operation() + ": parameter 'tags' must not be empty");
        }
        boolean structured = measurement != null || tags != null;
        if (raw != null && structured) {
            throw new InfluxdbException(
                    params.operation() + ": give either 'predicate' or 'measurement' and 'tags', not both");
        }
        if (deleteAll && (raw != null || structured)) {
            throw new InfluxdbException(
                    params.operation() + ": 'deleteAll' cannot be combined with a predicate, a measurement or tags");
        }
        if (raw == null && !structured) {
            if (!deleteAll) {
                throw new InfluxdbException(params.operation() + ": a predicate, a measurement or tags is required;"
                        + " to delete every series in the time range set deleteAll=true");
            }
            return null;
        }
        if (raw != null) {
            return raw;
        }
        List<String> clauses = new ArrayList<>();
        if (measurement != null) {
            clauses.add("_measurement=" + literal(params.operation(), "measurement", measurement));
        }
        if (tags != null) {
            for (Map.Entry<String, Object> tag : tags.entrySet()) {
                if (!TAG_KEY.matcher(tag.getKey()).matches() || tag.getKey().startsWith("_")) {
                    throw new InfluxdbException(params.operation() + ": a tag key"
                            + " is not accepted in a predicate (letters, digits, '_', '.', '-'; no leading '_')");
                }
                Object value = tag.getValue();
                if (!(value instanceof CharSequence) && !(value instanceof Number) && !(value instanceof Boolean)) {
                    throw new InfluxdbException(
                            params.operation() + ": a tag" + " must be a scalar, was " + Params.typeName(value));
                }
                clauses.add(tag.getKey() + "=" + literal(params.operation(), "a tag value", value.toString()));
            }
        }
        if (clauses.isEmpty()) {
            throw new InfluxdbException(params.operation() + ": the delete predicate would be empty");
        }
        return String.join(" AND ", clauses);
    }

    /** A double-quoted predicate string; a quote, a backslash or a control character is refused. */
    private static String literal(String operation, String what, String value) {
        if (value.isEmpty()) {
            throw new InfluxdbException(operation + ": " + what + " must not be empty");
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '"' || c == '\\' || c < 0x20) {
                throw new InfluxdbException(operation + ": " + what
                        + " contains a quote, a backslash or a control character, which a delete predicate cannot"
                        + " carry safely; use the raw 'predicate' parameter if you must");
            }
        }
        return "\"" + value + "\"";
    }

    private static Instant instant(Params params, String name) {
        Object value = params.raw(name);
        if (value == null
                || value instanceof CharSequence text && text.toString().isBlank()) {
            throw new InfluxdbException(params.operation() + ": parameter '" + name + "' is required");
        }
        if (value instanceof Instant instant) {
            return instant;
        }
        if (value instanceof Date date) {
            return date.toInstant();
        }
        if (value instanceof OffsetDateTime offset) {
            return offset.toInstant();
        }
        if (value instanceof ZonedDateTime zoned) {
            return zoned.toInstant();
        }
        if (value instanceof CharSequence text) {
            try {
                return LineProtocol.parseInstant(name, text.toString());
            } catch (InfluxdbException e) {
                throw new InfluxdbException(params.operation() + ": " + e.getMessage(), e);
            }
        }
        throw new InfluxdbException(params.operation() + ": parameter '" + name
                + "' must be a date or an ISO-8601 instant, was " + Params.typeName(value));
    }

    private String bucket(Params params) {
        String bucket = params.string("bucket");
        if (bucket == null) {
            bucket = settings.getBucket();
        }
        if (bucket == null) {
            throw new InfluxdbException(params.operation() + ": no bucket: set the parameter 'bucket' or the"
                    + " default bucket of connection '" + name + "'");
        }
        return bucket;
    }

    private HttpRequest.Builder request(String path, String... queryPairs) {
        StringBuilder uri = new StringBuilder(settings.getUrl()).append(path);
        for (int i = 0; i < queryPairs.length; i += 2) {
            uri.append(i == 0 ? '?' : '&')
                    .append(queryPairs[i])
                    .append('=')
                    .append(URLEncoder.encode(queryPairs[i + 1], StandardCharsets.UTF_8));
        }
        return HttpRequest.newBuilder(URI.create(uri.toString()))
                .timeout(settings.getRequestTimeout())
                .header("Authorization", "Token " + settings.getToken());
    }

    /**
     * A received answer with a success status. {@code body} is {@code null} when the answer of a confirmed
     * call stalled after its 2xx status.
     */
    private record Reply(int status, HttpHeaders headers, BoundedBody.Body body) {}

    /**
     * Sends the request under the one deadline of the call.
     *
     * @param okLimit the size limit of a success answer read strictly, or {@code 0} for an answer that is
     *     only drained (a confirmed write or delete)
     * @throws InfluxdbApiException for a non-success status
     * @throws InfluxdbException for a transport failure, the deadline or an answer over the limit
     */
    private Reply send(String operation, HttpRequest request, int okLimit) {
        // the status and headers are seen before the body is read: a body that stalls after a confirmed 2xx must
        // not turn an accepted write or delete into a failure whose job retry repeats it (ERR-9)
        AtomicReference<HttpResponse.ResponseInfo> seen = new AtomicReference<>();
        CompletableFuture<HttpResponse<BoundedBody.Body>> future = http.sendAsync(request, info -> {
            seen.set(info);
            if (info.statusCode() / 100 != 2) {
                return new BoundedBody(ERROR_BODY_LIMIT, false);
            }
            return okLimit > 0 ? new BoundedBody(okLimit, true) : new BoundedBody(ERROR_BODY_LIMIT, false);
        });
        HttpResponse<BoundedBody.Body> response;
        try {
            response = future.get(settings.getRequestTimeout().toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            Reply confirmed = confirmedEarly(operation, okLimit, seen.get(), "did not finish within request-timeout");
            if (confirmed != null) {
                return confirmed;
            }
            throw new InfluxdbException(
                    operation + " on connection '" + name + "': no complete answer within" + " request-timeout ("
                            + settings.getRequestTimeout() + ")",
                    e);
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            Reply confirmed = confirmedEarly(operation, okLimit, seen.get(), "was interrupted");
            if (confirmed != null) {
                return confirmed;
            }
            throw new InfluxdbException(operation + " on connection '" + name + "' was interrupted", e);
        } catch (CancellationException e) {
            throw new InfluxdbException(operation + " on connection '" + name + "' was cancelled", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof InfluxdbException failure) {
                throw located(operation, failure);
            }
            throw new InfluxdbException(
                    operation + " on connection '" + name + "' failed: "
                            + cause.getClass().getSimpleName()
                            + " (the InfluxDB server is unreachable or the connection broke)",
                    cause);
        }
        int status = response.statusCode();
        if (status / 100 != 2) {
            String code = errorCode(response.body());
            throw new InfluxdbApiException(
                    operation + " on connection '" + name + "' failed: InfluxDB answered status " + status
                            + (code == null ? "" : " (" + code + ")")
                            + (status == 401 ? "; check the token of the connection" : ""),
                    status,
                    code);
        }
        return new Reply(status, response.headers(), response.body());
    }

    /** A failure of this connection's call, named by operation and connection; the message carries no values. */
    private InfluxdbException located(String operation, InfluxdbException failure) {
        return new InfluxdbException(operation + " on connection '" + name + "': " + failure.getMessage(), failure);
    }

    /**
     * The reply of a write or delete whose 2xx status was seen before its answer could be finished (a stall or an
     * interrupt), or {@code null} when nothing was confirmed: a retry would repeat the accepted change (ERR-9).
     */
    private Reply confirmedEarly(String operation, int okLimit, HttpResponse.ResponseInfo info, String reason) {
        if (okLimit != 0 || info == null || info.statusCode() / 100 != 2) {
            return null;
        }
        LOG.warn(
                "{} on connection '{}' was confirmed by InfluxDB (status {}), but its answer {}; the step completes"
                        + " and the result 'serverVersion' is null",
                operation,
                name,
                info.statusCode(),
                reason);
        return new Reply(info.statusCode(), info.headers(), null);
    }

    private static String errorCode(BoundedBody.Body body) {
        var matcher = ERROR_CODE.matcher(new String(body.bytes(), StandardCharsets.UTF_8));
        if (matcher.find() && ERROR_CODES.contains(matcher.group(1))) {
            return matcher.group(1);
        }
        return null;
    }

    /**
     * Handles the answer of a call whose effect InfluxDB confirmed (ERR-9): a retry would repeat the
     * write or delete, so nothing after the confirmation fails the call. An answer body that cannot
     * be read is logged and the result values that depend on it stay unset.
     */
    private Map<String, Object> confirmed(String operation, Reply reply) {
        // null, not absent: a model that maps ${serverVersion} after a confirmed call must not fail on a missing name
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("serverVersion", null);
        BoundedBody.Body body = reply.body();
        if (body == null) {
            // the stalled answer was logged where the deadline fired
            return result;
        }
        if (body.failure() != null) {
            LOG.warn(
                    "{} on connection '{}' was confirmed by InfluxDB (status {}), but reading the answer failed ({});"
                            + " the step completes and the result 'serverVersion' is null",
                    operation,
                    name,
                    reply.status(),
                    body.failure().getClass().getSimpleName());
            return result;
        }
        reply.headers().firstValue("X-Influxdb-Version").ifPresent(id -> {
            if (SERVER_VERSION.matcher(id).matches()) {
                result.put("serverVersion", id);
            } else {
                LOG.warn(
                        "{} on connection '{}' was confirmed by InfluxDB, but its version header is not"
                                + " a plain version text; the result 'serverVersion' is null",
                        operation,
                        name);
            }
        });
        return result;
    }
}
