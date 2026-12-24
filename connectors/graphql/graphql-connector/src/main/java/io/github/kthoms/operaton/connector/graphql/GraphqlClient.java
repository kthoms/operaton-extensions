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

        // GraphQL over HTTP: the answer of a request that was executed (2xx) or rejected as invalid (400, and
        // 422 as some servers answer) is a GraphQL response; any other status is a failure of the endpoint or
        // the gateway in front of it, whatever its body says
        boolean graphqlStatus = (status >= 200 && status <= 299) || status == 400 || status == 422;
        Map<String, Object> answer = graphqlStatus ? answer(response) : null;
        List<Object> errors = errors(answer);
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

        Object data = answer.get("data");
        if (data != null && !(data instanceof Map)) {
            throw new GraphqlException("GraphQL endpoint '" + name
                    + "': the answer's 'data' is neither null nor an object (not a GraphQL response)");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", status);
        result.put("hasErrors", !errors.isEmpty());
        result.put("data", data);
        result.put("dataJson", data == null ? null : Json.write(data));
        result.put("errors", errors);
        result.put("errorsJson", Json.write(errors));
        // a null data (the request failed before execution) has nothing to point into: the values are null
        Object pointed = null;
        if (resultPointer != null && data != null) {
            pointed = resultPointer.resolve(data, "graphql: 'resultPointer'");
        }
        result.put("result", pointed);
        result.put("resultJson", resultPointer == null || data == null ? null : Json.write(pointed));
        Map<String, Object> mapped = new LinkedHashMap<>();
        mappings.forEach((key, pointer) ->
                mapped.put(key, data == null ? null : pointer.resolve(data, "graphql: mapping '" + key + "'")));
        result.put("mapped", mapped);
        Map<String, Object> mappedJson = new LinkedHashMap<>();
        mapped.forEach((key, value) ->
                mappedJson.put(key, value instanceof Map || value instanceof List ? Json.write(value) : value));
        result.put("mappedJson", mappedJson);
        if (!errors.isEmpty()) {
            LOG.info(
                    "GraphQL endpoint '{}' answered HTTP {} with {} error(s){}",
                    name,
                    status,
                    errors.size(),
                    data == null ? "" : " and partial data");
        }
        return result;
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
     * The message of the BPMN error: the error list as JSON when it fits the {@code
     * string-variable-limit} (a boundary event stores the message in a string variable), else a
     * summary that names the count and cuts the first message.
     */
    private String errorMessage(List<Object> errors) {
        String json = Json.write(errors);
        int limit = config.getStringVariableLimit();
        if (json.length() <= limit) {
            return json;
        }
        Object first = ((Map<?, ?>) errors.get(0)).get("message");
        String prefix = errors.size() + " GraphQL error(s), the list is longer than the string-variable-limit " + limit
                + " (use bpmnErrorOn without ERRORS and read 'errors'); first message: ";
        String text = first instanceof CharSequence message ? message.toString() : "(none)";
        String summary = prefix + text;
        return summary.length() <= limit ? summary : summary.substring(0, limit);
    }

    @Override
    public void close() {
        http.close();
    }
}
