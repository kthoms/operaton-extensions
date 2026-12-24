/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.graphql;

import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.operaton.bpm.engine.delegate.BpmnError;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One named GraphQL endpoint: sends a query or mutation with variables and maps the answer. The
 * rules of GraphQL over HTTP that matter here: the request is a JSON object with {@code query},
 * {@code variables} and {@code operationName}; the answer is a JSON object with {@code data} and/or
 * {@code errors}; an {@code errors} list can come with a 2xx status, with partial {@code data}, or
 * with a 4xx or 5xx status.
 *
 * <p>Thread-safe: the configuration is a copy, the HTTP client is thread-safe.
 */
public final class GraphqlClient implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(GraphqlClient.class);

    /** The BPMN error code of a GraphQL answer with errors ({@code bpmnErrorOn} entry {@code ERRORS}). */
    public static final String ERRORS_ERROR_CODE = "GRAPHQL_ERRORS";

    /** The values of {@code bpmnErrorOn}: {@code ERRORS} plus the short names of HTTP failures. */
    static final Set<String> ERROR_KINDS = Set.of("ERRORS", "BAD_REQUEST", "FORBIDDEN", "NOT_FOUND", "UNPROCESSABLE");

    /** What a call without {@code bpmnErrorOn} turns into a BPMN error. */
    private static final Set<String> DEFAULT_BPMN_ERROR_ON = Set.of("ERRORS");

    private static final Set<String> PARAMETERS =
            Set.of("endpoint", "query", "variables", "operationName", "resultPointer", "mappings", "bpmnErrorOn");

    private final String name;
    private final GraphqlEndpointConfig config;
    private final GraphqlHttp http;

    GraphqlClient(String name, GraphqlEndpointConfig config, Sleeper sleeper, Clock clock) {
        this.name = name;
        this.config = config;
        this.http = new GraphqlHttp(name, config, sleeper, clock);
    }

    /** The configured name of this endpoint. */
    public String name() {
        return name;
    }

    /** The {@code string-variable-limit} of this endpoint. */
    public int stringVariableLimit() {
        return config.getStringVariableLimit();
    }

    /**
     * Runs one call.
     *
     * @param parameters the call parameters; see the README
     * @param strict whether a parameter the connector does not know fails the call; the connector
     *     is strict, the delegate reads all local variables and is not
     * @return the result values, never {@code null}; every documented key is present
     * @throws GraphqlException for invalid parameters, configuration, an answer that is not a
     *     GraphQL response, or transport problems
     * @throws GraphqlApiException when the endpoint answers with an error status and no GraphQL errors
     * @throws BpmnError when the failure is listed in {@code bpmnErrorOn} (by default: GraphQL errors)
     */
    public Map<String, Object> execute(Map<String, Object> parameters, boolean strict) {
        Params params = new Params(parameters, "graphql");
        params.requireNoCredentials();
        if (strict) {
            params.requireKnown(PARAMETERS);
        }
        String query = params.required("query");
        Map<String, Object> variables = params.map("variables");
        String operationName = params.string("operationName");
        if (operationName != null && !Names.GRAPHQL_NAME.matcher(operationName).matches()) {
            throw new GraphqlException(
                    "graphql: 'operationName' is not a GraphQL name (letters, digits and '_', not starting with a digit)");
        }
        String resultPointerText = params.string("resultPointer");
        JsonPointer resultPointer =
                resultPointerText == null ? null : JsonPointer.parse(resultPointerText, "graphql: 'resultPointer'");
        Map<String, JsonPointer> mappings = mappings(params);
        Set<String> bpmnErrorOn = bpmnErrorOn(params);

        // the values are JSON members of the request body, never pasted into the query text
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("query", query);
        if (variables != null) {
            body.put("variables", variables);
        }
        if (operationName != null) {
            body.put("operationName", operationName);
        }
        long deadline = System.nanoTime() + config.getMaxCallDuration().toNanos();
        GraphqlHttp.Response response = http.post(Json.write(body), deadline);
        int status = response.status();

        // ERR-9: after a 2xx answer to a mutation the remote system has (probably) applied the change, so a
        // failure to read or map the answer must not fail the job (a retry would repeat the change): the
        // affected result values are left out and a WARN names them. Everything before this point, and every
        // non-2xx answer, stays loud; so does a query, whose retry is harmless.
        boolean confirmed = status >= 200 && status <= 299 && mayMutate(query);

        // GraphQL over HTTP: the answer of a request that was executed (2xx) or rejected as invalid (400, and
        // 422 as some servers answer) is a GraphQL response; any other status is a failure of the endpoint or
        // the gateway in front of it, whatever its body says
        boolean graphqlStatus = (status >= 200 && status <= 299) || status == 400 || status == 422;
        Map<String, Object> answer = null;
        if (graphqlStatus) {
            Object read = attempt(confirmed, status, "the answer body", () -> answer(response));
            if (read == UNSET) {
                Map<String, Object> onlyStatus = new LinkedHashMap<>();
                onlyStatus.put("status", status);
                onlyStatus.put("mapped", new LinkedHashMap<String, Object>());
                onlyStatus.put("mappedJson", new LinkedHashMap<String, Object>());
                return onlyStatus;
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> readAnswer = (Map<String, Object>) read;
            answer = readAnswer;
        }
        final Map<String, Object> graphqlAnswer = answer;
        Object errorsValue = attempt(confirmed, status, "'errors'", () -> errors(graphqlAnswer));
        boolean errorsKnown = errorsValue != UNSET;
        @SuppressWarnings("unchecked")
        List<Object> errors = errorsKnown ? (List<Object>) errorsValue : List.of();
        if (answer == null || (status >= 400 && errors.isEmpty())) {
            GraphqlApiException failure = new GraphqlApiException(
                    "GraphQL endpoint '" + name + "' answered HTTP " + status
                            + (graphqlStatus ? " without a GraphQL error list" : ""),
                    status,
                    null);
            String kind = failure.errorKind();
            if (kind != null && bpmnErrorOn.contains(kind)) {
                throw new BpmnError(failure.bpmnErrorCode(), failure.getMessage(), failure);
            }
            throw failure;
        }
        if (!errors.isEmpty() && bpmnErrorOn.contains("ERRORS")) {
            throw new BpmnError(
                    ERRORS_ERROR_CODE,
                    errorMessage(errors),
                    new GraphqlException(
                            "GraphQL endpoint '" + name + "' answered " + errors.size() + " error(s), HTTP " + status));
        }

        Object rawData = answer.get("data");
        Object data = attempt(confirmed, status, "'data'", () -> {
            if (rawData != null && !(rawData instanceof Map)) {
                throw new GraphqlException("GraphQL endpoint '" + name
                        + "': the answer's 'data' is neither null nor an object (not a GraphQL response)");
            }
            return rawData;
        });
        boolean dataKnown = data != UNSET;
        Object document = dataKnown ? data : null;
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", status);
        if (errorsKnown) {
            result.put("hasErrors", !errors.isEmpty());
            result.put("errors", errors);
            putJson(result, "errorsJson", errors, confirmed, status);
        }
        if (dataKnown) {
            result.put("data", document);
            if (document == null) {
                result.put("dataJson", null);
            } else {
                putJson(result, "dataJson", document, confirmed, status);
            }
            // a null data (the request failed before execution) has nothing to point into: the values are null
            if (resultPointer != null && document != null) {
                Object pointed = attempt(
                        confirmed,
                        status,
                        "'resultPointer'",
                        () -> resultPointer.resolve(document, "graphql: 'resultPointer'"));
                if (pointed != UNSET) {
                    result.put("result", pointed);
                    putJson(result, "resultJson", pointed, confirmed, status);
                }
            } else {
                result.put("result", null);
                result.put("resultJson", null);
            }
        }
        Map<String, Object> mapped = new LinkedHashMap<>();
        Map<String, Object> mappedJson = new LinkedHashMap<>();
        if (dataKnown) {
            mappings.forEach((key, pointer) -> {
                Object value = document == null
                        ? null
                        : attempt(
                                confirmed,
                                status,
                                "mapping '" + key + "'",
                                () -> pointer.resolve(document, "graphql: mapping '" + key + "'"));
                if (value == UNSET) {
                    return;
                }
                mapped.put(key, value);
                if (value instanceof Map || value instanceof List) {
                    Object json = attempt(confirmed, status, "mapping '" + key + "' as JSON", () -> Json.write(value));
                    if (json != UNSET) {
                        mappedJson.put(key, json);
                    }
                } else {
                    mappedJson.put(key, value);
                }
            });
        }
        result.put("mapped", mapped);
        result.put("mappedJson", mappedJson);
        if (!errors.isEmpty()) {
            LOG.info(
                    "GraphQL endpoint '{}' answered HTTP {} with {} error(s){}",
                    name,
                    status,
                    errors.size(),
                    document == null ? "" : " and partial data");
        }
        return result;
    }

    /** Marks a value that could not be produced after a confirmed call; never a legal result value. */
    private static final Object UNSET = new Object();

    private static final Pattern MUTATION = Pattern.compile("\\bmutation\\b");

    /**
     * Whether the document can contain a mutation: it has the word {@code mutation}. A superset of the
     * documents that do (the word can also be in a comment or a string), never a subset: a document without
     * the keyword cannot define a mutation operation.
     */
    public static boolean mayMutate(Object query) {
        return query instanceof CharSequence text && MUTATION.matcher(text).find();
    }

    /**
     * Runs one step of reading the answer. A failure is rethrown, unless the call is confirmed (a 2xx answer
     * to a mutation): then it is logged as a WARN with the endpoint, the status and the member, never a
     * value, and {@link #UNSET} says that the member's result values are left out.
     */
    private Object attempt(boolean confirmed, int status, String member, Supplier<Object> step) {
        try {
            return step.get();
        } catch (RuntimeException e) {
            // ERR-9: any failure after a confirmed mutation, not only a GraphqlException, must not fail the task
            if (!confirmed) {
                throw e;
            }
            LOG.warn(
                    "GraphQL endpoint '{}' answered HTTP {} to a call that may contain a mutation; the result of {}"
                            + " is left unset and the task completes (a retry would repeat the change): {}{}",
                    name,
                    status,
                    member,
                    e.getClass().getName(),
                    e instanceof GraphqlException ? ": " + e.getMessage() : " (details at DEBUG)");
            LOG.debug("cause of the unset result of {}", member, e);
            return UNSET;
        }
    }

    private void putJson(Map<String, Object> result, String key, Object value, boolean confirmed, int status) {
        Object json = attempt(confirmed, status, "'" + key + "'", () -> Json.write(value));
        if (json != UNSET) {
            result.put(key, json);
        }
    }

    private Map<String, JsonPointer> mappings(Params params) {
        Map<String, Object> raw = params.map("mappings");
        Map<String, JsonPointer> mappings = new LinkedHashMap<>();
        if (raw == null) {
            return mappings;
        }
        raw.forEach((key, value) -> {
            if (!Names.MAPPING_NAME.matcher(key).matches()) {
                throw new GraphqlException("graphql: a 'mappings' name must be 1 to 64 letters, digits or '_',"
                        + " starting with a letter (it becomes part of a variable name)");
            }
            if (!(value instanceof CharSequence pointer)) {
                throw new GraphqlException(
                        "graphql: mapping '" + key + "' must be a JSON pointer text, was " + Params.typeName(value));
            }
            mappings.put(key, JsonPointer.parse(pointer.toString(), "graphql: mapping '" + key + "'"));
        });
        return mappings;
    }

    private static Set<String> bpmnErrorOn(Params params) {
        if (params.raw("bpmnErrorOn") == null) {
            return DEFAULT_BPMN_ERROR_ON;
        }
        Set<String> kinds = new LinkedHashSet<>();
        for (String kind : params.strings("bpmnErrorOn")) {
            String upper = kind.toUpperCase(Locale.ROOT);
            if (!ERROR_KINDS.contains(upper)) {
                throw new GraphqlException(
                        "graphql: 'bpmnErrorOn' lists an unknown failure; valid: " + new TreeSet<>(ERROR_KINDS));
            }
            kinds.add(upper);
        }
        return kinds;
    }

    /** The answer as a JSON object, or {@code null} when a non-2xx answer is not one. */
    private Map<String, Object> answer(GraphqlHttp.Response response) {
        boolean success = response.status() >= 200 && response.status() <= 299;
        Object parsed;
        try {
            parsed = Json.read(response.text());
        } catch (GraphqlException e) {
            if (success) {
                throw new GraphqlException(
                        "GraphQL endpoint '" + name + "' answered HTTP " + response.status()
                                + " with a body that is not valid JSON (" + e.getMessage()
                                + "); is the url a GraphQL endpoint?",
                        e);
            }
            return null;
        }
        if (!(parsed instanceof Map<?, ?> map)) {
            if (success) {
                throw new GraphqlException("GraphQL endpoint '" + name + "' answered HTTP " + response.status()
                        + " with JSON that is not an object (not a GraphQL response)");
            }
            return null;
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> object = (Map<String, Object>) map;
        if (success && !object.containsKey("data") && !object.containsKey("errors")) {
            throw new GraphqlException("GraphQL endpoint '" + name + "' answered HTTP " + response.status()
                    + " with a JSON object that has neither 'data' nor 'errors' (not a GraphQL response)");
        }
        return object;
    }

    /** The {@code errors} of the answer; empty when it has none; fails when the member is not a list of objects. */
    private List<Object> errors(Map<String, Object> answer) {
        if (answer == null || !answer.containsKey("errors") || answer.get("errors") == null) {
            return List.of();
        }
        Object errors = answer.get("errors");
        if (!(errors instanceof List<?> list)) {
            throw new GraphqlException(
                    "GraphQL endpoint '" + name + "': the answer's 'errors' is not a list (not a GraphQL response)");
        }
        List<Object> copy = new ArrayList<>();
        for (Object error : list) {
            if (!(error instanceof Map)) {
                throw new GraphqlException("GraphQL endpoint '" + name
                        + "': an entry of the answer's 'errors' is not an object (not a GraphQL response)");
            }
            copy.add(error);
        }
        return copy;
    }

    /**
     * The message of the BPMN error: a summary, {@code "<N> GraphQL error(s); first: <first message>"}, cut to
     * the {@code string-variable-limit} (a boundary event stores the message in a string variable). The error
     * list itself is never part of it: servers echo variable values and put arbitrary data in {@code
     * extensions}, and the message ends up in runtime and history tables. Whoever needs the list sets {@code
     * bpmnErrorOn} without {@code ERRORS} and reads {@code errors} / {@code errorsJson}.
     */
    private String errorMessage(List<Object> errors) {
        Object first = ((Map<?, ?>) errors.get(0)).get("message");
        String text = first instanceof CharSequence message ? message.toString() : "(none)";
        String summary = errors.size() + " GraphQL error(s); first: " + text;
        int limit = config.getStringVariableLimit();
        return summary.length() <= limit ? summary : summary.substring(0, limit);
    }

    @Override
    public void close() {
        http.close();
    }
}
