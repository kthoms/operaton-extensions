/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery.internal;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.cloud.bigquery.JobInfo;
import io.github.kthoms.operaton.connector.bigquery.BigqueryConnection;
import io.github.kthoms.operaton.connector.bigquery.BigqueryConnectionConfig;
import io.github.kthoms.operaton.connector.bigquery.BigqueryConnectionRegistry;
import io.github.kthoms.operaton.connector.bigquery.BigqueryConnectorException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The three operations, shared by the connectors and the delegates: request parameters in, response parameters out.
 * Not API; the parameters and results are documented in the README.
 */
public enum BigqueryAction {
    QUERY(
            "bigquery-query",
            Set.of(
                    "connection",
                    "query",
                    "queryName",
                    "parameters",
                    "maxRows",
                    "truncate",
                    "timeout",
                    "maximumBytesBilled",
                    "idempotencyKey")) {
        @Override
        Map<String, Object> run(BigqueryConnection connection, BigqueryParams p, CallContext context) {
            BigqueryConnectionConfig config = connection.config();
            String queryName = p.string("queryName");
            String query = p.string("query");
            if ((queryName == null) == (query == null)) {
                throw new BigqueryConnectorException(
                        id + ": give exactly one of 'queryName' (a query of the configuration) and 'query' (SQL text)");
            }
            String sql;
            if (queryName != null) {
                sql = config.getQueries().get(queryName);
                if (sql == null) {
                    throw new BigqueryConnectorException(id + ": unknown queryName '" + queryName
                            + "' on connection '" + connection.name() + "'; configured: "
                            + config.getQueries().keySet());
                }
            } else {
                if (!config.isAllowInlineQueries()) {
                    throw new BigqueryConnectorException(id + ": connection '" + connection.name()
                            + "' does not allow inline queries (allow-inline-queries=false); name a query of the"
                            + " configuration with 'queryName'");
                }
                sql = query;
            }
            return connection.query(
                    sql,
                    QueryParameters.of(id, p.raw("parameters")),
                    p.intValue("maxRows"),
                    p.bool("truncate", false),
                    p.duration("timeout"),
                    p.longValue("maximumBytesBilled"),
                    // a statement that may change data (DML, DDL, a script) is a write: it needs a key, like the others
                    key(
                            p,
                            context,
                            readsOnly(sql)
                                    ? null
                                    : "the SQL is not a single SELECT or WITH statement, so it counts as a write"));
        }
    },
    INSERT("bigquery-insert", Set.of("connection", "dataset", "table", "rows", "idempotencyKey")) {
        @Override
        Map<String, Object> run(BigqueryConnection connection, BigqueryParams p, CallContext context) {
            return connection.insert(
                    p.requiredString("dataset"),
                    p.requiredString("table"),
                    rows(p, connection.config()),
                    key(p, context, "it writes"));
        }
    },
    LOAD(
            "bigquery-load",
            Set.of(
                    "connection",
                    "dataset",
                    "table",
                    "sourceUris",
                    "format",
                    "writeDisposition",
                    "createDisposition",
                    "autodetect",
                    "skipLeadingRows",
                    "maxBadRecords",
                    "timeout",
                    "idempotencyKey")) {
        @Override
        Map<String, Object> run(BigqueryConnection connection, BigqueryParams p, CallContext context) {
            return connection.load(
                    p.requiredString("dataset"),
                    p.requiredString("table"),
                    uris(p),
                    p.string("format") != null ? p.string("format").toUpperCase(Locale.ROOT) : "NEWLINE_DELIMITED_JSON",
                    enumValue(
                            p,
                            "writeDisposition",
                            JobInfo.WriteDisposition.class,
                            JobInfo.WriteDisposition.WRITE_APPEND),
                    enumValue(
                            p,
                            "createDisposition",
                            JobInfo.CreateDisposition.class,
                            JobInfo.CreateDisposition.CREATE_NEVER),
                    p.bool("autodetect", false),
                    p.intValue("skipLeadingRows"),
                    p.intValue("maxBadRecords"),
                    p.duration("timeout"),
                    key(p, context, "it writes"));
        }
    };

    private static final ObjectMapper MAPPER = new ObjectMapper();

    final String id;
    private final Set<String> parameterNames;

    BigqueryAction(String id, Set<String> parameterNames) {
        this.id = id;
        this.parameterNames = parameterNames;
    }

    /** The connector id, for example {@code bigquery-query}. */
    public String id() {
        return id;
    }

    /**
     * Whether the operation changes data in BigQuery (insert, load); a query may, when its SQL is a DML statement, and
     * then needs a key as well (see {@link #readsOnly(String)}).
     */
    public boolean writes() {
        return this != QUERY;
    }

    /** The action behind a connector id. */
    public static BigqueryAction byId(String id) {
        for (BigqueryAction action : values()) {
            if (action.id.equals(id)) {
                return action;
            }
        }
        throw new IllegalArgumentException("Unknown BigQuery connector id '" + id + "'");
    }

    /** Runs the action against the registry of the current engine, as a connector (unknown parameters fail). */
    public Map<String, Object> execute(Map<String, Object> parameters) {
        BigqueryConnectionRegistry registry = BigqueryConnectionRegistry.current();
        return execute(registry, parameters, CallContext.fromEngine(registry.callPasses()), true);
    }

    /**
     * Runs the action against {@code registry}; the connection comes from the {@code connection} parameter.
     *
     * @param strict whether a parameter the operation does not know fails the call (connectors) or is left alone
     *     (delegates, which read their parameters from the local variables of a scope)
     */
    public Map<String, Object> execute(
            BigqueryConnectionRegistry registry, Map<String, Object> parameters, CallContext context, boolean strict) {
        BigqueryParams params = new BigqueryParams(id, parameters);
        if (strict) {
            params.rejectUnknown(parameterNames);
        }
        return run(registry.connection(params.string("connection")), params, context);
    }

    abstract Map<String, Object> run(BigqueryConnection connection, BigqueryParams params, CallContext context);

    /**
     * The idempotency key: the one the call gives, else the one derived from the job and activity, else (a query
     * only) none, which gives the job a random id. A write without a key fails before anything is sent.
     */
    private static String key(BigqueryParams p, CallContext context, String requiredBecause /* null: optional */) {
        String explicit = p.string("idempotencyKey");
        if (explicit != null) {
            return explicit;
        }
        String derived = context.idempotencyKey();
        if (derived == null && requiredBecause != null) {
            throw new BigqueryConnectorException("The call needs an idempotency key (" + requiredBecause + ") so that"
                    + " a job retry does not repeat it, and none can be derived: " + context.missingKeyReason()
                    + ". Set the parameter 'idempotencyKey' or run the step in a job.");
        }
        return derived;
    }

    /**
     * Whether the SQL is certainly one statement that only reads: after comments, whitespace and opening parentheses
     * it starts with {@code SELECT} or {@code WITH} (in GoogleSQL a {@code WITH} clause leads only a query), and it has
     * no {@code ;} other than one at its end (a script could hold a DML statement). Anything else (DML, DDL, {@code
     * EXPORT DATA}, a script, or a {@code ;} inside a literal) counts as a write; the cost of a wrong "write" is only
     * that the call needs a key.
     */
    static boolean readsOnly(String sql) {
        int i = 0;
        int n = sql.length();
        while (i < n) {
            char c = sql.charAt(i);
            if (Character.isWhitespace(c) || c == '(') {
                i++;
            } else if (sql.startsWith("--", i) || c == '#') {
                int end = sql.indexOf('\n', i);
                i = end < 0 ? n : end + 1;
            } else if (sql.startsWith("/*", i)) {
                int end = sql.indexOf("*/", i + 2);
                i = end < 0 ? n : end + 2;
            } else {
                break;
            }
        }
        String rest = sql.substring(i);
        String keyword = rest.split("[^A-Za-z]", 2)[0].toUpperCase(Locale.ROOT);
        if (!keyword.equals("SELECT") && !keyword.equals("WITH")) {
            return false;
        }
        String body = rest.stripTrailing();
        if (body.endsWith(";")) {
            body = body.substring(0, body.length() - 1);
        }
        return body.indexOf(';') < 0;
    }

    private static List<Map<String, Object>> rows(BigqueryParams p, BigqueryConnectionConfig config) {
        Object raw = p.raw("rows");
        if (raw == null || raw.toString().isBlank()) {
            throw new BigqueryConnectorException("bigquery-insert: parameter 'rows' is required");
        }
        if (raw instanceof CharSequence text) {
            if (text.length() > config.getMaxInsertBytes()) {
                throw new BigqueryConnectorException("bigquery-insert: the JSON text of 'rows' is longer than"
                        + " max-insert-bytes (" + config.getMaxInsertBytes() + ")");
            }
            try {
                return MAPPER.readValue(text.toString(), new TypeReference<List<Map<String, Object>>>() {});
            } catch (JsonProcessingException e) {
                throw new BigqueryConnectorException(
                        "bigquery-insert: 'rows' is text but not a JSON array of objects: " + e.getOriginalMessage(),
                        e);
            }
        }
        Collection<?> items = raw instanceof Map<?, ?>
                ? List.of(raw)
                : raw instanceof Collection<?> c ? c : raw instanceof Object[] a ? Arrays.asList(a) : null;
        if (items == null) {
            throw new BigqueryConnectorException("bigquery-insert: parameter 'rows' must be a list of maps, a map (one"
                    + " row) or a JSON array text, was " + raw.getClass().getName());
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (Object item : items) {
            if (!(item instanceof Map<?, ?> map)) {
                throw new BigqueryConnectorException(
                        "bigquery-insert: every row must be a map of column names to values, found "
                                + (item == null ? "null" : item.getClass().getName()));
            }
            Map<String, Object> row = new java.util.LinkedHashMap<>();
            map.forEach((k, v) -> row.put(String.valueOf(k), v));
            result.add(row);
        }
        return result;
    }

    private static List<String> uris(BigqueryParams p) {
        Object raw = p.raw("sourceUris");
        if (raw instanceof CharSequence text && !text.toString().isBlank()) {
            return List.of(text.toString().trim());
        }
        if (raw instanceof Collection<?> c) {
            return c.stream().map(String::valueOf).toList();
        }
        if (raw instanceof Object[] a) {
            return Arrays.stream(a).map(String::valueOf).toList();
        }
        throw new BigqueryConnectorException(
                "bigquery-load: parameter 'sourceUris' is required: a gs:// URI or a list of them");
    }

    private static <E extends Enum<E>> E enumValue(BigqueryParams p, String name, Class<E> type, E defaultValue) {
        String text = p.string(name);
        if (text == null) {
            return defaultValue;
        }
        try {
            return Enum.valueOf(type, text.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new BigqueryConnectorException("bigquery-load: parameter '" + name + "' must be one of "
                    + Arrays.toString(type.getEnumConstants()) + ", was '" + text + "'");
        }
    }

    @Override
    public String toString() {
        return id.toLowerCase(Locale.ROOT);
    }
}
