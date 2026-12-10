/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.odata;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.operaton.bpm.engine.delegate.BpmnError;

/**
 * One configured OData v4 service: runs the operations of the connector and the delegate against
 * its REST API: {@code read}, {@code query}, {@code create}, {@code update}, {@code delete}, {@code
 * action} and {@code function}. Parameters come in as a map, results go out as a map; both are
 * documented in the README.
 *
 * <p>Thread-safe: the operations are stateless and the HTTP layer synchronises its token caches.
 */
public final class ODataClient {

    /** The names of the failures that {@code bpmnErrorOn} can select. */
    static final Set<String> ERROR_KINDS = new TreeSet<>(
            Set.of("BAD_REQUEST", "FORBIDDEN", "NOT_FOUND", "CONFLICT", "PRECONDITION_FAILED", "UNPROCESSABLE"));

    private static final String CONTEXT = "@odata.context";
    private static final String NEXT_LINK = "@odata.nextLink";
    private static final String COUNT = "@odata.count";
    private static final String ETAG = "@odata.etag";
    private static final int MAX_PAGES = 100_000;
    private static final Pattern ETAG_VALUE = Pattern.compile("\\*|(W/)?\"[\\x21\\x23-\\x7E]*\"");
    private static final Set<String> COMMON = Set.of("operation", "service", "bpmnErrorOn");

    private enum Operation {
        READ("read", "entitySet", "key", "keyType", "navigation", "select", "expand"),
        QUERY(
                "query",
                "entitySet",
                "key",
                "keyType",
                "navigation",
                "filter",
                "filterParameters",
                "select",
                "expand",
                "orderBy",
                "top",
                "skip",
                "count",
                "pageSize",
                "maxResults"),
        CREATE("create", "entitySet", "entity"),
        UPDATE("update", "entitySet", "key", "keyType", "entity", "mode", "ifMatch"),
        DELETE("delete", "entitySet", "key", "keyType", "ifMatch"),
        ACTION("action", "action", "entitySet", "key", "keyType", "parameters"),
        FUNCTION("function", "function", "entitySet", "key", "keyType", "parameters", "parameterTypes");

        private final String id;
        private final Set<String> parameters;

        Operation(String id, String... parameters) {
            this.id = id;
            this.parameters =
                    Stream.concat(COMMON.stream(), Stream.of(parameters)).collect(Collectors.toUnmodifiableSet());
        }

        static Operation byId(String id) {
            for (Operation operation : values()) {
                if (operation.id.equals(id)) {
                    return operation;
                }
            }
            Set<String> ids = new TreeSet<>();
            for (Operation operation : values()) {
                ids.add(operation.id);
            }
            throw new ODataException("Unknown OData operation; valid operations: " + ids);
        }
    }

    private final String name;
    private final ODataServiceConfig config;
    private final ODataHttp http;

    ODataClient(String name, ODataServiceConfig config, Sleeper sleeper, Clock clock) {
        this.name = name;
        this.config = config;
        this.http = new ODataHttp(name, config, sleeper, clock);
    }

    /** Releases the HTTP client; later operations fail. */
    void close() {
        http.close();
    }

    /** Drops the cached access token; the next operation requests a new one. */
    void forgetToken() {
        http.forgetToken();
    }

    /** The service's {@code string-variable-limit}: the longest text the delegate stores as a string variable. */
    public int stringVariableLimit() {
        return config.getStringVariableLimit();
    }

    /** The configured name of the service. */
    public String name() {
        return name;
    }

    /**
     * Runs the operation named by {@code operation} in the parameters.
     *
     * @param parameters the call parameters; see the README
     * @param strict whether a parameter the operation does not know fails the call; the connector is
     *     strict, the delegate reads all local variables and is not
     * @return the result values, never {@code null}; every documented key of the operation is present
     * @throws ODataException for invalid parameters, configuration or transport problems
     * @throws ODataApiException when the service answers with an error status
     * @throws BpmnError when the failure is listed in {@code bpmnErrorOn}
     */
    public Map<String, Object> execute(Map<String, Object> parameters, boolean strict) {
        Params first = new Params(parameters, "odata");
        Operation operation = Operation.byId(first.required("operation"));
        Params params = new Params(parameters, "odata " + operation.id);
        if (strict) {
            params.requireKnown(operation.parameters);
        }
        Set<String> bpmnErrorOn = bpmnErrorOn(params);
        long deadline = System.nanoTime() + config.getOperationTimeout().toNanos();
        try {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("operation", operation.id);
            switch (operation) {
                case READ -> read(params, result, deadline);
                case QUERY -> query(params, result, deadline);
                case CREATE -> create(params, result, deadline);
                case UPDATE -> update(params, result, deadline);
                case DELETE -> delete(params, result, deadline);
                case ACTION -> action(params, result, deadline);
                case FUNCTION -> function(params, result, deadline);
            }
            return result;
        } catch (ODataApiException e) {
            String kind = e.errorKind();
            if (kind != null && bpmnErrorOn.contains(kind)) {
                throw new BpmnError(e.bpmnErrorCode(), e.getMessage(), e);
            }
            throw e;
        }
    }

    private static Set<String> bpmnErrorOn(Params params) {
        Set<String> kinds = new LinkedHashSet<>();
        for (String kind : params.strings("bpmnErrorOn")) {
            String upper = kind.toUpperCase(Locale.ROOT);
            if (!ERROR_KINDS.contains(upper)) {
                throw new ODataException(
                        params.operation() + ": 'bpmnErrorOn' lists an unknown failure; valid: " + ERROR_KINDS);
            }
            kinds.add(upper);
        }
        return kinds;
    }

    // --- operations ---------------------------------------------------------------------------

    private void read(Params params, Map<String, Object> result, long deadline) {
        String path = entityPath(params, true) + navigation(params);
        String query = options(params, false);
        ODataHttp.Response response =
                http.call("GET", uri(path, query), "read " + label(params), null, Map.of(), true, deadline);
        Map<String, Object> answer = answerObject(params, response);
        result.put("status", response.status());
        result.put("etag", etag(answer, response));
        Map<String, Object> entity = withoutContext(answer);
        result.put("entity", entity);
        result.put("entityJson", Json.write(entity));
    }

    private void query(Params params, Map<String, Object> result, long deadline) {
        Object key = params.raw("key");
        boolean hasKey = key != null
                && !(key instanceof CharSequence text && text.toString().isBlank());
        String navigation = navigation(params);
        if (hasKey && navigation.isEmpty()) {
            throw new ODataException(params.operation()
                    + ": 'key' selects the entity whose related entities are queried and needs 'navigation';"
                    + " to read one entity use the operation 'read'");
        }
        String path = entityPath(params, false) + navigation;
        StringBuilder query = new StringBuilder(options(params, true));
        String filter = params.string("filter");
        Map<String, Object> filterParameters = params.map("filterParameters");
        if (filter == null && filterParameters != null && !filterParameters.isEmpty()) {
            throw new ODataException(params.operation() + ": 'filterParameters' is given without a 'filter'");
        }
        if (filter != null) {
            String bound =
                    Literals.bind(params.operation(), filter, filterParameters == null ? Map.of() : filterParameters);
            prepend(query, "$filter=" + Literals.encodeValue(bound));
        }
        int maxResults = params.integer("maxResults", config.getMaxResults(), 1, config.getMaxResults());
        Integer pageSize = pageSize(params);
        Map<String, String> headers = pageSize == null ? Map.of() : Map.of("Prefer", "odata.maxpagesize=" + pageSize);
        boolean wantCount = params.bool("count", false);

        URI next = uri(path, query.toString());
        List<Map<String, Object>> entities = new ArrayList<>();
        Object totalCount = null;
        boolean truncated = false;
        int status;
        int pages = 0;
        Set<URI> seen = new LinkedHashSet<>(Set.of(next));
        while (true) {
            pages++;
            if (pages > MAX_PAGES) {
                throw new ODataException(params.operation() + ": the service returned more than " + MAX_PAGES
                        + " pages; narrow the query with $filter");
            }
            ODataHttp.Response response = http.call(
                    "GET", next, "query " + label(params) + " (page " + pages + ")", null, headers, true, deadline);
            status = response.status();
            Map<String, Object> answer = answerObject(params, response);
            if (pages == 1 && wantCount) {
                totalCount = count(params, answer.get(COUNT));
            }
            if (!(answer.get("value") instanceof List<?> pageEntities)) {
                throw new ODataException(params.operation() + ": the answer has no 'value' array");
            }
            for (Object entry : pageEntities) {
                if (!(entry instanceof Map<?, ?> map)) {
                    throw new ODataException(params.operation() + ": the answer has an entity that is not an object");
                }
                if (entities.size() == maxResults) {
                    truncated = true;
                    break;
                }
                entities.add(castMap(map));
            }
            Object link = answer.get(NEXT_LINK);
            if (truncated || link == null) {
                break;
            }
            if (!(link instanceof String text) || text.isBlank()) {
                throw new ODataException(params.operation() + ": the answer has an invalid " + NEXT_LINK);
            }
            // With exactly maxResults entities and a nextLink the next page is read too: only an entity on it
            // makes the result truncated (a service may send a link after its last full page).
            next = nextLink(params, next, text);
            if (!seen.add(next)) {
                throw new ODataException(params.operation() + ": the service repeats a " + NEXT_LINK
                        + " it has already given; paging would not end");
            }
        }
        result.put("status", status);
        result.put("entities", entities);
        result.put("entitiesJson", Json.write(entities));
        result.put("count", entities.size());
        result.put("totalCount", totalCount);
        result.put("truncated", truncated);
        result.put("pages", pages);
    }

    private void create(Params params, Map<String, Object> result, long deadline) {
        String path = entitySet(params);
        String body = Json.write(entity(params));
        ODataHttp.Response response = http.call(
                "POST",
                uri(path, ""),
                "create " + path,
                body,
                Map.of("Prefer", "return=representation"),
                false,
                deadline);
        result.put("status", response.status());
        Map<String, Object> answer = response.hasBody() ? answerObject(params, response) : null;
        String id = null;
        if (answer != null && answer.get("@odata.id") instanceof String text && !text.isBlank()) {
            id = text;
        }
        if (id == null) {
            id = response.headers().firstValue("OData-EntityId").orElse(null);
        }
        if (id == null) {
            id = response.headers().firstValue("Location").orElse(null);
        }
        result.put("id", id);
        result.put("entityKey", id == null ? null : entityKey(id));
        result.put(
                "etag", answer == null ? response.headers().firstValue("ETag").orElse(null) : etag(answer, response));
        Map<String, Object> entity = answer == null ? null : withoutContext(answer);
        result.put("entity", entity);
        result.put("entityJson", entity == null ? null : Json.write(entity));
    }

    private void update(Params params, Map<String, Object> result, long deadline) {
        String path = entityPath(params, true);
        String mode = params.string("mode");
        String method = mode == null ? "PATCH" : mode.toUpperCase(Locale.ROOT);
        if (!method.equals("PATCH") && !method.equals("PUT")) {
            throw new ODataException(params.operation() + ": 'mode' must be PATCH or PUT");
        }
        String body = Json.write(entity(params));
        Map<String, String> ifMatch = ifMatch(params);
        // With If-Match a repeat after HTTP 502, 503 or 504 cannot be told from a concurrent change (the first
        // attempt may have changed the ETag, so the repeat answers 412): not repeated. Without it the same body
        // gives the same entity.
        ODataHttp.Response response =
                http.call(method, uri(path, ""), "update " + label(params), body, ifMatch, ifMatch.isEmpty(), deadline);
        result.put("status", response.status());
        Map<String, Object> answer = response.hasBody() ? answerObject(params, response) : null;
        result.put(
                "etag", answer == null ? response.headers().firstValue("ETag").orElse(null) : etag(answer, response));
        Map<String, Object> entity = answer == null ? null : withoutContext(answer);
        result.put("entity", entity);
        result.put("entityJson", entity == null ? null : Json.write(entity));
    }

    private void delete(Params params, Map<String, Object> result, long deadline) {
        String path = entityPath(params, true);
        Map<String, String> ifMatch = ifMatch(params);
        // With If-Match a repeat after HTTP 502, 503 or 504 may answer 412 although the first attempt deleted
        // (the precondition is checked before the existence): not repeated, as for an update. Without it the
        // repeat finding the entity gone (404) is the delete having been done.
        ODataHttp.Response response = http.call(
                "DELETE", uri(path, ""), "delete " + label(params), null, ifMatch, ifMatch.isEmpty(), 404, deadline);
        result.put("status", response.status());
        // a 404 is only returned here when an earlier attempt of this delete was answered with 502/503/504
        result.put("alreadyDeleted", response.status() == 404);
    }

    private void action(Params params, Map<String, Object> result, long deadline) {
        String action = qualified(params, "action");
        String path = binding(params) + action;
        Map<String, Object> parameters = params.map("parameters");
        String body = null;
        if (parameters != null) {
            checkJsonNames(params, "parameters", parameters, 0);
            body = Json.write(parameters);
        }
        ODataHttp.Response response =
                http.call("POST", uri(path, ""), "action " + action, body, Map.of(), false, deadline);
        callResult(params, response, result);
    }

    private void function(Params params, Map<String, Object> result, long deadline) {
        String function = qualified(params, "function");
        Map<String, Object> parameters = params.map("parameters");
        Map<String, Object> types = params.map("parameterTypes");
        if (types != null) {
            for (String parameter : types.keySet()) {
                if (parameters == null || !parameters.containsKey(parameter)) {
                    throw new ODataException(params.operation() + ": 'parameterTypes' names '" + parameter
                            + "', which is not in 'parameters'");
                }
            }
        }
        StringBuilder call = new StringBuilder(binding(params)).append(function).append('(');
        if (parameters != null) {
            boolean first = true;
            for (Map.Entry<String, Object> entry : parameters.entrySet()) {
                if (!Names.IDENTIFIER.matcher(entry.getKey()).matches()) {
                    throw new ODataException(params.operation()
                            + ": the names in 'parameters' must be OData identifiers (letters, digits and '_')");
                }
                Object typeName = types == null ? null : types.get(entry.getKey());
                Literals.Type type = typeName == null
                        ? null
                        : Literals.Type.byId(
                                params.operation(),
                                "'parameterTypes' of '" + entry.getKey() + "'",
                                typeName.toString().trim().toLowerCase(Locale.ROOT));
                if (!first) {
                    call.append(',');
                }
                first = false;
                call.append(entry.getKey())
                        .append('=')
                        .append(Literals.encodeKeyLiteral(Literals.literal(
                                params.operation(),
                                "the function parameter '" + entry.getKey() + "'",
                                entry.getValue(),
                                type,
                                false)));
            }
        }
        call.append(')');
        ODataHttp.Response response =
                http.call("GET", uri(call.toString(), ""), "function " + function, null, Map.of(), true, deadline);
        callResult(params, response, result);
    }

    /** The result of an action or function: nothing (HTTP 204), or an entity, a complex value or {@code {"value": ...}}. */
    private void callResult(Params params, ODataHttp.Response response, Map<String, Object> result) {
        result.put("status", response.status());
        if (!response.hasBody()) {
            result.put("result", null);
            result.put("resultJson", null);
            result.put("value", null);
            result.put("valueJson", null);
            return;
        }
        Map<String, Object> answer = withoutContext(answerObject(params, response));
        Object value = answer.get("value");
        result.put("result", answer);
        result.put("resultJson", Json.write(answer));
        result.put("value", value);
        result.put("valueJson", value instanceof Map || value instanceof List ? Json.write(value) : null);
    }

    // --- request parts ------------------------------------------------------------------------

    private URI uri(String path, String query) {
        String url = http.root() + "/" + path + (query.isEmpty() ? "" : "?" + query);
        try {
            return URI.create(url);
        } catch (IllegalArgumentException e) {
            throw new ODataException(
                    "OData service '" + name + "': the request URL is not valid (a bug of the"
                            + " connector: names and values are encoded before they are added)",
                    e);
        }
    }

    /** A short description for labels and messages: the entity set (and the navigation), never a key or a value. */
    private static String label(Params params) {
        String set = params.string("entitySet");
        String navigation = params.string("navigation");
        return (set == null ? "" : set) + (navigation == null ? "" : "/" + navigation);
    }

    private static String entitySet(Params params) {
        String set = params.required("entitySet");
        if (!Names.IDENTIFIER.matcher(set).matches()) {
            throw new ODataException(
                    params.operation()
                            + ": 'entitySet' must be an OData identifier (letters, digits and '_', starting with a letter or '_')");
        }
        return set;
    }

    /** {@code Orders(42)}, or {@code Orders} when no key is required and none is given. */
    private static String entityPath(Params params, boolean keyRequired) {
        String set = entitySet(params);
        Object key = params.raw("key");
        if (key == null || (key instanceof CharSequence text && text.toString().isBlank())) {
            if (keyRequired) {
                throw new ODataException(params.operation() + ": parameter 'key' is required");
            }
            return set;
        }
        return set + Literals.keyPredicate(params.operation(), key, keyType(params));
    }

    private static Literals.Type keyType(Params params) {
        String type = params.string("keyType");
        return type == null ? null : Literals.Type.byId(params.operation(), "'keyType'", type.toLowerCase(Locale.ROOT));
    }

    /** {@code /Lines} for the navigation parameter, or the empty string. */
    private static String navigation(Params params) {
        String navigation = params.string("navigation");
        if (navigation == null) {
            return "";
        }
        if (!Names.PATH.matcher(navigation).matches()) {
            throw new ODataException(
                    params.operation() + ": 'navigation' must be navigation property names separated by '/'");
        }
        return "/" + navigation;
    }

    /** The binding of an action or function: nothing, the collection {@code Orders/} or the entity {@code Orders(42)/}. */
    private static String binding(Params params) {
        if (params.string("entitySet") == null) {
            if (params.raw("key") != null) {
                throw new ODataException(params.operation() + ": 'key' needs the 'entitySet' it belongs to");
            }
            return "";
        }
        return entityPath(params, false) + "/";
    }

    private static String qualified(Params params, String parameter) {
        String value = params.required(parameter);
        if (!Names.QUALIFIED.matcher(value).matches()) {
            throw new ODataException(params.operation() + ": '" + parameter
                    + "' must be an OData name such as Release or Sales.Release (letters, digits, '_' and '.')");
        }
        return value;
    }

    /** The query options {@code $select}, {@code $expand} and, for a query, {@code $orderby}, {@code $top}, {@code $skip}, {@code $count}. */
    private String options(Params params, boolean query) {
        StringBuilder out = new StringBuilder();
        List<String> select = names(params, "select", Names.SELECT_ITEM);
        if (!select.isEmpty()) {
            append(out, "$select=" + Literals.encodeValue(String.join(",", select)));
        }
        List<String> expand = names(params, "expand", Names.PATH);
        if (!expand.isEmpty()) {
            append(out, "$expand=" + Literals.encodeValue(String.join(",", expand)));
        }
        if (query) {
            List<String> order = names(params, "orderBy", Names.ORDER_ITEM);
            if (!order.isEmpty()) {
                append(out, "$orderby=" + Literals.encodeValue(String.join(",", order)));
            }
            int top = params.integer("top", -1, 0, 1_000_000);
            if (top >= 0) {
                append(out, "$top=" + top);
            }
            int skip = params.integer("skip", -1, 0, 100_000_000);
            if (skip >= 0) {
                append(out, "$skip=" + skip);
            }
            if (params.bool("count", false)) {
                append(out, "$count=true");
            }
        }
        return out.toString();
    }

    private static List<String> names(Params params, String parameter, Pattern shape) {
        List<String> names = params.strings(parameter);
        for (String item : names) {
            if (!shape.matcher(item).matches()) {
                throw new ODataException(params.operation() + ": '" + parameter + "' holds an entry that is not a"
                        + " property or navigation property name (names, paths separated by '/'"
                        + (parameter.equals("orderBy") ? ", an optional 'asc' or 'desc'" : "") + "; no expressions)");
            }
        }
        return names;
    }

    private static void append(StringBuilder out, String option) {
        if (out.length() > 0) {
            out.append('&');
        }
        out.append(option);
    }

    private static void prepend(StringBuilder out, String option) {
        out.insert(0, out.length() > 0 ? option + "&" : option);
    }

    private Integer pageSize(Params params) {
        int size = params.integer("pageSize", -1, 1, ODataServiceConfig.MAX_MAX_RESULTS);
        return size > 0 ? Integer.valueOf(size) : config.getMaxPageSize();
    }

    private static Map<String, Object> entity(Params params) {
        Map<String, Object> entity = params.map("entity");
        if (entity == null || entity.isEmpty()) {
            throw new ODataException(
                    params.operation() + ": parameter 'entity' is required: a map or JSON object of properties");
        }
        checkJsonNames(params, "entity", entity, 0);
        return entity;
    }

    /** The property names of a payload are never data: they must be identifiers (with an optional annotation). */
    private static void checkJsonNames(Params params, String parameter, Object value, int depth) {
        if (depth > 16) {
            throw new ODataException(params.operation() + ": '" + parameter + "' is nested deeper than 16 levels");
        }
        if (value instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String key)
                        || !Names.JSON_PROPERTY.matcher(key).matches()) {
                    throw new ODataException(params.operation() + ": '" + parameter
                            + "' has a property name that is not an OData identifier (letters, digits and '_',"
                            + " with an optional annotation such as Customer@odata.bind)");
                }
                checkJsonNames(params, parameter, entry.getValue(), depth + 1);
            }
        } else if (value instanceof Iterable<?> list) {
            for (Object element : list) {
                checkJsonNames(params, parameter, element, depth + 1);
            }
        }
    }

    /** The {@code If-Match} header of an update or delete from the parameter {@code ifMatch}: an ETag or {@code *}. */
    private static Map<String, String> ifMatch(Params params) {
        String etag = params.string("ifMatch");
        if (etag == null) {
            return Map.of();
        }
        if (!ETAG_VALUE.matcher(etag).matches()) {
            throw new ODataException(params.operation()
                    + ": 'ifMatch' must be an ETag as the service returned it (for example W/\"08D...\") or *");
        }
        return Map.of("If-Match", etag);
    }

    // --- answers ------------------------------------------------------------------------------

    private static Map<String, Object> answerObject(Params params, ODataHttp.Response response) {
        try {
            return response.json();
        } catch (ODataException e) {
            throw new ODataException(params.operation() + ": the service answered HTTP " + response.status()
                    + " with a body that is not a JSON object");
        }
    }

    /** A copy of an answer object without the {@code @odata.context} annotation. */
    private static Map<String, Object> withoutContext(Map<String, Object> answer) {
        Map<String, Object> copy = new LinkedHashMap<>(answer);
        copy.remove(CONTEXT);
        return copy;
    }

    private static String etag(Map<String, Object> answer, ODataHttp.Response response) {
        if (answer.get(ETAG) instanceof String text && !text.isBlank()) {
            return text;
        }
        return response.headers().firstValue("ETag").orElse(null);
    }

    private static Object count(Params params, Object value) {
        if (value instanceof Number number) {
            return number;
        }
        if (value instanceof String text && text.trim().matches("[0-9]{1,18}")) {
            return Long.valueOf(text.trim());
        }
        throw new ODataException(params.operation() + ": 'count' was requested but the answer has no usable " + COUNT
                + "; the service does not support $count");
    }

    /**
     * The URL of the next page: the {@code @odata.nextLink} (absolute, or relative to the request it
     * came with), which must stay on the origin of the service root.
     */
    private URI nextLink(Params params, URI current, String link) {
        URI resolved;
        try {
            resolved = current.resolve(link);
        } catch (IllegalArgumentException e) {
            throw new ODataException(params.operation() + ": the answer has an invalid " + NEXT_LINK, e);
        }
        if (!http.isSameOrigin(resolved)) {
            throw new ODataException(params.operation() + ": the " + NEXT_LINK + " of the service points outside the"
                    + " origin of the service root and is not followed (it would carry the credentials there)");
        }
        return resolved;
    }

    /**
     * The key of an entity from its id URL: the text in the last parentheses outside a quoted
     * string, percent-decoded, a single quoted string unquoted ({@code 'AB'} gives {@code AB}); a
     * composite key stays as it is. Parentheses, {@code =} and commas inside a quoted string
     * belong to the string (OData ABNF: {@code string = SQUOTE *( SQUOTE-in-string /
     * pchar-no-SQUOTE ) SQUOTE}). {@code null} when the id has no key predicate.
     */
    static String entityKey(String id) {
        String path = id;
        int query = path.indexOf('?');
        if (query >= 0) {
            path = path.substring(0, query);
        }
        String decoded;
        try {
            decoded = URLDecoder.decode(path.replace("+", "%2B"), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return null;
        }
        if (!decoded.endsWith(")")) {
            return null;
        }
        int open = -1;
        boolean quoted = false;
        for (int i = 0; i < decoded.length(); i++) {
            char c = decoded.charAt(i);
            if (c == '\'') {
                quoted = !quoted;
            } else if (c == '(' && !quoted) {
                open = i;
            }
        }
        if (quoted || open < 0) {
            return null;
        }
        String inner = decoded.substring(open + 1, decoded.length() - 1);
        if (inner.isEmpty()) {
            return null;
        }
        boolean composite = false;
        boolean inString = false;
        for (int i = 0; i < inner.length() && !composite; i++) {
            char c = inner.charAt(i);
            if (c == '\'') {
                inString = !inString;
            } else if (c == '=' && !inString) {
                composite = true;
            }
        }
        if (!composite && inner.length() >= 2 && inner.startsWith("'") && inner.endsWith("'")) {
            return inner.substring(1, inner.length() - 1).replace("''", "'");
        }
        return inner;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Map<?, ?> map) {
        return (Map<String, Object>) map;
    }
}
