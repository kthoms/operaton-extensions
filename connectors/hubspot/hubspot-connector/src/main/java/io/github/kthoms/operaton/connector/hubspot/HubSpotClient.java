/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.hubspot;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.operaton.bpm.engine.delegate.BpmnError;

/**
 * One configured HubSpot account: runs the CRM operations of the connector and the delegate against
 * the CRM objects API ({@code /crm/v3/objects/{objectType}}) and the associations API ({@code
 * /crm/v4/objects/...}). Parameters come in as a map, results go out as a map; both are documented in
 * the README.
 *
 * <p>Thread-safe: the operations are stateless.
 */
public final class HubSpotClient {

    /** Default {@code maxRecords} of {@code search}, bounded by the account's {@code max-search-records}. */
    public static final int DEFAULT_MAX_RECORDS = 100;

    /** HubSpot's largest page of a search. */
    static final int SEARCH_PAGE = 200;

    private static final int READS = -1;

    /**
     * The longest text the result of a writing operation holds: a record id (validated as 1 to 20
     * digits). The result of a write holds only {@code operation} (at most 9 characters), {@code id},
     * {@code status} (a number), {@code created} (a boolean) and, for {@code associate}, {@code fromId}
     * and {@code toId} (validated like ids).
     */
    static final int LONGEST_WRITE_TEXT = 20;

    /** The codes that describe the credentials, the permissions, the rate limit or HubSpot, not the record. */
    static final Set<String> TECHNICAL_CODES = Set.of(
            "INVALID_AUTHENTICATION",
            "MISSING_SCOPES",
            "UNAUTHORIZED",
            "FORBIDDEN",
            "RATE_LIMITS",
            "RATE_LIMIT",
            "INTERNAL_ERROR");

    private static final Pattern OBJECT_TYPE = Pattern.compile("[A-Za-z][A-Za-z0-9_]{0,79}|[0-9]{1,4}-[0-9]{1,10}");
    private static final Pattern PROPERTY = Pattern.compile("[A-Za-z][A-Za-z0-9_]{0,99}");
    private static final Pattern RECORD_ID = Pattern.compile("[0-9]{1,20}");
    private static final Pattern ERROR_CODE = Pattern.compile("[A-Z][A-Z0-9_]{0,79}");
    /** {@code HTTP_<status>} of the statuses {@link HubSpotApiException#isTechnical()} names: never a BPMN error. */
    private static final Pattern TECHNICAL_HTTP_CODE = Pattern.compile("HTTP_(401|403|429|5[0-9][0-9])");

    private static final Set<String> OPERATORS = Set.of(
            "EQ",
            "NEQ",
            "LT",
            "LTE",
            "GT",
            "GTE",
            "BETWEEN",
            "IN",
            "NOT_IN",
            "HAS_PROPERTY",
            "NOT_HAS_PROPERTY",
            "CONTAINS_TOKEN",
            "NOT_CONTAINS_TOKEN");
    private static final Set<String> FILTER_KEYS = Set.of("property", "operator", "value", "values", "highValue");
    private static final Set<String> COMMON = Set.of("operation", "account", "bpmnErrorCodes");

    /** The operations. {@code writeResultLength} is {@link #READS} for an operation that does not change HubSpot. */
    enum Operation {
        CREATE(LONGEST_WRITE_TEXT, "create", "objectType", "properties"),
        UPDATE(LONGEST_WRITE_TEXT, "update", "objectType", "recordId", "idProperty", "properties"),
        UPSERT(LONGEST_WRITE_TEXT, "upsert", "objectType", "idProperty", "idValue", "properties"),
        GET(READS, "get", "objectType", "recordId", "idProperty", "properties"),
        SEARCH(
                READS,
                "search",
                "objectType",
                "filters",
                "query",
                "properties",
                "sortProperty",
                "sortDirection",
                "maxRecords"),
        ASSOCIATE(
                LONGEST_WRITE_TEXT,
                "associate",
                "fromObjectType",
                "fromObjectId",
                "toObjectType",
                "toObjectId",
                "associationTypeId",
                "associationCategory");

        private final String id;
        private final int writeResultLength;
        private final Set<String> parameters;

        Operation(int writeResultLength, String id, String... parameters) {
            this.id = id;
            this.writeResultLength = writeResultLength;
            this.parameters =
                    Stream.concat(COMMON.stream(), Stream.of(parameters)).collect(Collectors.toUnmodifiableSet());
        }

        String id() {
            return id;
        }

        /** Whether the operation changes something in HubSpot, so that a repeat repeats the change. */
        boolean writes() {
            return writeResultLength != READS;
        }

        int writeResultLength() {
            return writeResultLength == READS ? 0 : writeResultLength;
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
            throw new HubSpotException("Unknown HubSpot operation; valid operations: " + ids);
        }
    }

    private final String name;
    private final HubSpotAccountConfig config;
    private final HubSpotHttp http;
    private final Clock clock;

    HubSpotClient(String name, HubSpotAccountConfig config, Sleeper sleeper, Clock clock) {
        this.name = name;
        this.config = config;
        this.clock = clock;
        this.http = new HubSpotHttp(name, config, sleeper, clock);
    }

    /** The account's {@code string-variable-limit}: the longest text the delegate stores as a string variable. */
    public int stringVariableLimit() {
        return config.getStringVariableLimit();
    }

    /**
     * Resolves the operation the way {@link #execute} does and tells how long a result text of a
     * changing operation can be.
     *
     * @return {@code 0} when the operation does not change HubSpot, else the length of the longest text
     *     its result holds ({@value #LONGEST_WRITE_TEXT})
     * @throws HubSpotException when the operation is missing or unknown, as {@link #execute} does
     */
    public static int writeResultLength(Map<String, Object> parameters) {
        return Operation.byId(new Params(parameters, "hubspot").required("operation"))
                .writeResultLength();
    }

    /**
     * The canonical id of the operation, resolved like {@link #execute} does.
     *
     * @throws HubSpotException when the operation is missing or unknown
     */
    public static String operationId(Map<String, Object> parameters) {
        return Operation.byId(new Params(parameters, "hubspot").required("operation"))
                .id();
    }

    /** The configured name of the account. */
    public String name() {
        return name;
    }

    /**
     * Runs the operation named by {@code operation} in the parameters.
     *
     * @param parameters the call parameters; see the README
     * @param strict whether a parameter the operation does not know fails the call; the connector is
     *     strict, the delegate reads all local variables and is not
     * @return the result values, never {@code null}; every documented key is present
     * @throws HubSpotException for invalid parameters, configuration or transport problems
     * @throws HubSpotApiException when HubSpot answers with an error status
     * @throws BpmnError when the error category is listed in {@code bpmnErrorCodes}
     */
    public Map<String, Object> execute(Map<String, Object> parameters, boolean strict) {
        Params first = new Params(parameters, "hubspot");
        Operation operation = Operation.byId(first.required("operation"));
        Params params = new Params(parameters, "hubspot " + operation.id);
        if (strict) {
            params.requireKnown(operation.parameters);
        } else {
            params.rejectCredentials();
        }
        Set<String> bpmnErrorCodes = bpmnErrorCodes(params);
        Instant deadline = clock.instant().plus(config.getMaxCallDuration());
        try {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("ok", true);
            result.put("operation", operation.id);
            switch (operation) {
                case CREATE -> create(params, result, deadline);
                case UPDATE -> update(params, result, deadline);
                case UPSERT -> upsert(params, result, deadline);
                case GET -> get(params, result, deadline);
                case SEARCH -> search(params, result, deadline);
                case ASSOCIATE -> associate(params, result, deadline);
            }
            return result;
        } catch (HubSpotApiException e) {
            if (!e.isTechnical() && bpmnErrorCodes.contains(e.getErrorCode())) {
                throw new BpmnError(e.getErrorCode(), e.getMessage(), e);
            }
            throw e;
        }
    }

    private static Set<String> bpmnErrorCodes(Params params) {
        Set<String> codes = new TreeSet<>();
        for (String code : params.strings("bpmnErrorCodes")) {
            if (!ERROR_CODE.matcher(code).matches()) {
                throw new HubSpotException(params.operation()
                        + ": 'bpmnErrorCodes' must list HubSpot error categories such as CONFLICT, VALIDATION_ERROR"
                        + " or OBJECT_NOT_FOUND, or HTTP_<status> for an answer without a category (upper case,"
                        + " digits and '_')");
            }
            if (TECHNICAL_CODES.contains(code)
                    || TECHNICAL_HTTP_CODE.matcher(code).matches()) {
                throw new HubSpotException(params.operation() + ": 'bpmnErrorCodes' must not list " + code
                        + ": it is a technical failure, not a business outcome; let it become an incident");
            }
            codes.add(code);
        }
        return codes;
    }

    // --- operations -------------------------------------------------------------------------

    private void create(Params params, Map<String, Object> result, Instant deadline) {
        String type = objectType(params, "objectType");
        HubSpotHttp.Response response = http.call(
                "POST",
                "/crm/v3/objects/" + type,
                "create " + type,
                Json.write(Map.of("properties", properties(params))),
                false,
                deadline);
        result.put("status", response.status());
        result.put("id", answerId(params, response, "create " + type));
    }

    private void update(Params params, Map<String, Object> result, Instant deadline) {
        String type = objectType(params, "objectType");
        String idProperty = params.string("idProperty");
        String recordId = identifier(params, idProperty);
        HubSpotHttp.Response response = http.call(
                "PATCH",
                recordPath(type, recordId, idProperty, ""),
                "update " + type,
                Json.write(Map.of("properties", properties(params))),
                true,
                deadline);
        result.put("status", response.status());
        result.put("id", answerId(params, response, "update " + type));
    }

    private void upsert(Params params, Map<String, Object> result, Instant deadline) {
        String type = objectType(params, "objectType");
        String idProperty = property(params, "idProperty", params.required("idProperty"));
        String idValue = params.required("idValue");
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("idProperty", idProperty);
        input.put("id", idValue);
        input.put("properties", properties(params));
        String label = "upsert " + type + " by " + idProperty;
        HubSpotHttp.Response response = http.call(
                "POST",
                "/crm/v3/objects/" + type + "/batch/upsert",
                label,
                Json.write(Map.of("inputs", List.of(input))),
                true,
                deadline);
        Map<String, Object> answer = answerObject(params, response);
        String what = "HubSpot " + label + " (account '" + name + "')";
        if (answer.get("errors") instanceof List<?> errors && !errors.isEmpty()) {
            if (errors.get(0) instanceof Map<?, ?> first) {
                throw HubSpotHttp.batchFailure(what, response.status(), castMap(first));
            }
            throw new HubSpotException(params.operation() + ": the batch answer has an error that is not an object");
        }
        if (response.status() == 207 || (answer.get("numErrors") instanceof Number n && n.intValue() > 0)) {
            throw new HubSpotException(params.operation() + ": HubSpot answered HTTP " + response.status()
                    + " reporting errors, but without error details");
        }
        if (!(answer.get("results") instanceof List<?> results) || results.size() != 1) {
            throw new HubSpotException(
                    params.operation() + ": the batch answer of " + type + " does not hold exactly one result");
        }
        if (!(results.get(0) instanceof Map<?, ?> single)) {
            throw new HubSpotException(params.operation() + ": the batch result of " + type + " is not an object");
        }
        Map<String, Object> record = castMap(single);
        if (!(record.get("new") instanceof Boolean created)) {
            throw new HubSpotException(params.operation() + ": the upsert result of " + type + " has no boolean 'new'");
        }
        result.put("status", response.status());
        result.put("id", recordIdOf(params, record, label));
        result.put("created", created);
    }

    private void get(Params params, Map<String, Object> result, Instant deadline) {
        String type = objectType(params, "objectType");
        String idProperty = params.string("idProperty");
        String recordId = identifier(params, idProperty);
        List<String> properties = params.strings("properties");
        for (String property : properties) {
            property(params, "properties", property);
        }
        String query = properties.isEmpty() ? "" : "properties=" + String.join(",", properties);
        HubSpotHttp.Response response =
                http.call("GET", recordPath(type, recordId, idProperty, query), "get " + type, null, true, deadline);
        Map<String, Object> record = answerObject(params, response);
        result.put("status", response.status());
        result.put("id", recordIdOf(params, record, "get " + type));
        putRecord(result, record);
    }

    private void search(Params params, Map<String, Object> result, Instant deadline) {
        String type = objectType(params, "objectType");
        List<Map<String, Object>> filters = filters(params);
        String text = params.string("query");
        List<String> properties = params.strings("properties");
        for (String property : properties) {
            property(params, "properties", property);
        }
        int maxRecords = params.integer(
                "maxRecords",
                Math.min(DEFAULT_MAX_RECORDS, config.getMaxSearchRecords()),
                1,
                config.getMaxSearchRecords());
        String sortProperty = params.string("sortProperty");
        String direction = params.string("sortDirection");
        Map<String, Object> body = new LinkedHashMap<>();
        if (!filters.isEmpty()) {
            body.put("filterGroups", List.of(Map.of("filters", filters)));
        }
        if (text != null) {
            body.put("query", text);
        }
        if (!properties.isEmpty()) {
            body.put("properties", properties);
        }
        if (sortProperty != null) {
            property(params, "sortProperty", sortProperty);
            String dir = direction == null ? "ASCENDING" : direction.toUpperCase(java.util.Locale.ROOT);
            if (!dir.equals("ASCENDING") && !dir.equals("DESCENDING")) {
                throw new HubSpotException(params.operation() + ": 'sortDirection' must be ASCENDING or DESCENDING");
            }
            body.put("sorts", List.of(Map.of("propertyName", sortProperty, "direction", dir)));
        } else if (direction != null) {
            throw new HubSpotException(params.operation() + ": 'sortDirection' needs 'sortProperty'");
        }
        List<Map<String, Object>> records = new ArrayList<>();
        Object total = null;
        boolean truncated = false;
        int status;
        String after = null;
        int page = 0;
        while (true) {
            page++;
            Map<String, Object> request = new LinkedHashMap<>(body);
            request.put("limit", Math.min(SEARCH_PAGE, maxRecords - records.size()));
            if (after != null) {
                request.put("after", after);
            }
            HubSpotHttp.Response response = http.call(
                    "POST",
                    "/crm/v3/objects/" + type + "/search",
                    "search " + type + " (page " + page + ")",
                    Json.write(request),
                    true,
                    deadline);
            status = response.status();
            Map<String, Object> answer = answerObject(params, response);
            if (total == null) {
                if (!(answer.get("total") instanceof Number number)) {
                    throw new HubSpotException(params.operation() + ": the search answer has no numeric 'total'");
                }
                total = number;
            }
            if (!(answer.get("results") instanceof List<?> pageRecords)) {
                throw new HubSpotException(params.operation() + ": the search answer has no 'results' array");
            }
            if (pageRecords.isEmpty() && nextCursor(params, answer) != null) {
                // would page on without progress until max-call-duration
                throw new HubSpotException(params.operation() + ": the search answer has an empty page"
                        + " with a paging cursor (page " + page + ")");
            }
            for (Object entry : pageRecords) {
                if (!(entry instanceof Map<?, ?> map)) {
                    throw new HubSpotException(
                            params.operation() + ": the search answer has a result that is not an object");
                }
                records.add(castMap(map));
            }
            String next = nextCursor(params, answer);
            if (next == null) {
                break;
            }
            if (records.size() >= maxRecords) {
                truncated = true;
                break;
            }
            after = next;
        }
        result.put("status", status);
        result.put("records", records);
        result.put("recordsJson", Json.write(records));
        result.put("recordCount", records.size());
        result.put("total", total);
        result.put("truncated", truncated);
    }

    private void associate(Params params, Map<String, Object> result, Instant deadline) {
        String fromType = objectType(params, "fromObjectType");
        String toType = objectType(params, "toObjectType");
        String fromId = recordId(params, "fromObjectId", params.required("fromObjectId"));
        String toId = recordId(params, "toObjectId", params.required("toObjectId"));
        String typeId = params.string("associationTypeId");
        String category = params.string("associationCategory");
        String base = "/crm/v4/objects/" + fromType + "/" + fromId + "/associations/";
        HubSpotHttp.Response response;
        if (typeId == null) {
            if (category != null) {
                throw new HubSpotException(params.operation() + ": 'associationCategory' needs 'associationTypeId'");
            }
            // the default (unlabeled) association between the two object types
            response = http.call(
                    "PUT",
                    base + "default/" + toType + "/" + toId,
                    "associate " + fromType + " with " + toType,
                    null,
                    true,
                    deadline);
        } else {
            if (!typeId.matches("[0-9]{1,9}")) {
                throw new HubSpotException(params.operation() + ": 'associationTypeId' must be a number");
            }
            String cat = category == null ? "HUBSPOT_DEFINED" : category;
            if (!cat.equals("HUBSPOT_DEFINED") && !cat.equals("USER_DEFINED") && !cat.equals("INTEGRATOR_DEFINED")) {
                throw new HubSpotException(params.operation()
                        + ": 'associationCategory' must be HUBSPOT_DEFINED, USER_DEFINED or INTEGRATOR_DEFINED");
            }
            String body = Json.write(
                    List.of(Map.of("associationCategory", cat, "associationTypeId", Integer.parseInt(typeId))));
            response = http.call(
                    "PUT",
                    base + toType + "/" + toId,
                    "associate " + fromType + " with " + toType,
                    body,
                    true,
                    deadline);
        }
        result.put("status", response.status());
        result.put("fromId", fromId);
        result.put("toId", toId);
    }

    // --- helpers ----------------------------------------------------------------------------

    /** {@code /crm/v3/objects/<type>/<id>}, with {@code idProperty} when the id is a unique property value. */
    private static String recordPath(String type, String id, String idProperty, String query) {
        StringBuilder path =
                new StringBuilder("/crm/v3/objects/").append(type).append('/').append(segment(id));
        List<String> parts = new ArrayList<>();
        if (idProperty != null) {
            parts.add("idProperty=" + idProperty);
        }
        if (!query.isEmpty()) {
            parts.add(query);
        }
        if (!parts.isEmpty()) {
            path.append('?').append(String.join("&", parts));
        }
        return path.toString();
    }

    /**
     * The record identifier of {@code update} and {@code get}: {@code recordId}, a record id of digits,
     * or any text when {@code idProperty} names the unique property it is the value of.
     */
    private static String identifier(Params params, String idProperty) {
        String id = params.required("recordId");
        if (idProperty == null) {
            return recordId(params, "recordId", id);
        }
        property(params, "idProperty", idProperty);
        return id;
    }

    /** The {@code properties} values: a non-empty map whose keys are property internal names. */
    private static Map<String, Object> properties(Params params) {
        Map<String, Object> properties = params.map("properties");
        if (properties == null || properties.isEmpty()) {
            throw new HubSpotException(params.operation() + ": parameter 'properties' is required: a map or JSON"
                    + " object of property internal names to values");
        }
        for (String property : properties.keySet()) {
            property(params, "properties", property);
        }
        return properties;
    }

    /** The filters of {@code search}, all combined with AND: a list of maps or JSON array text of filter objects. */
    private static List<Map<String, Object>> filters(Params params) {
        Object raw = params.raw("filters");
        List<Map<String, Object>> filters = new ArrayList<>();
        if (raw == null) {
            return filters;
        }
        List<?> entries;
        if (raw instanceof List<?> list) {
            entries = list;
        } else if (raw instanceof String text && !text.isBlank()) {
            Object parsed;
            try {
                parsed = Json.read(text.trim());
            } catch (HubSpotException e) {
                throw new HubSpotException(params.operation() + ": parameter 'filters' is not a valid JSON array");
            }
            if (!(parsed instanceof List<?> list)) {
                throw new HubSpotException(params.operation() + ": parameter 'filters' is not a JSON array");
            }
            entries = list;
        } else if (raw instanceof String) {
            return filters;
        } else {
            throw new HubSpotException(params.operation() + ": parameter 'filters' must be a list of maps or a JSON"
                    + " array text, was " + Params.typeName(raw));
        }
        if (entries.size() > 6) {
            throw new HubSpotException(params.operation()
                    + ": HubSpot accepts at most 6 filters in one filter group, got " + entries.size());
        }
        for (Object entry : entries) {
            if (!(entry instanceof Map<?, ?> map)) {
                throw new HubSpotException(params.operation() + ": every entry of 'filters' must be a map");
            }
            Map<String, Object> filter = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (!(e.getKey() instanceof String key) || !FILTER_KEYS.contains(key)) {
                    throw new HubSpotException(
                            params.operation() + ": a filter knows only " + new TreeSet<>(FILTER_KEYS));
                }
                filter.put(key, e.getValue());
            }
            if (!(filter.get("property") instanceof String property)) {
                throw new HubSpotException(params.operation() + ": every filter needs a 'property'");
            }
            property(params, "filters", property);
            if (!(filter.get("operator") instanceof String operator) || !OPERATORS.contains(operator)) {
                throw new HubSpotException(
                        params.operation() + ": every filter needs an 'operator' of " + new TreeSet<>(OPERATORS));
            }
            Map<String, Object> wire = new LinkedHashMap<>();
            wire.put("propertyName", property);
            wire.put("operator", operator);
            boolean multi = operator.equals("IN") || operator.equals("NOT_IN");
            boolean none = operator.equals("HAS_PROPERTY") || operator.equals("NOT_HAS_PROPERTY");
            if (multi) {
                if (!(filter.get("values") instanceof List<?> values) || values.isEmpty()) {
                    throw new HubSpotException(
                            params.operation() + ": operator " + operator + " needs a non-empty list 'values'");
                }
                List<String> texts = new ArrayList<>();
                for (Object value : values) {
                    texts.add(filterText(params, "values", value));
                }
                wire.put("values", texts);
            } else if (!none) {
                if (filter.get("value") == null) {
                    throw new HubSpotException(params.operation() + ": operator " + operator + " needs a 'value'");
                }
                wire.put("value", filterText(params, "value", filter.get("value")));
                if (operator.equals("BETWEEN")) {
                    if (filter.get("highValue") == null) {
                        throw new HubSpotException(params.operation() + ": operator BETWEEN needs a 'highValue'");
                    }
                    wire.put("highValue", filterText(params, "highValue", filter.get("highValue")));
                }
            }
            filters.add(wire);
        }
        return filters;
    }

    /**
     * The text HubSpot's search expects for one filter value. Dates and instants become epoch
     * milliseconds, the form of HubSpot's search documentation (a {@link LocalDate} is midnight UTC,
     * how HubSpot stores date properties); a {@link BigDecimal} is written without exponent. A map, a
     * list or another type fails instead of being sent as its {@code toString()}.
     */
    private static String filterText(Params params, String key, Object value) {
        if (value instanceof CharSequence || value instanceof Boolean) {
            return value.toString();
        }
        if (value instanceof BigDecimal decimal) {
            if (!Json.withinExpansion(decimal)) {
                throw new HubSpotException(params.operation() + ": a filter '" + key
                        + "' is a number whose exponent expands to more than 1000 digits, the limit");
            }
            return decimal.toPlainString();
        }
        if (value instanceof Double d && (d.isNaN() || d.isInfinite())
                || value instanceof Float f && (f.isNaN() || f.isInfinite())) {
            throw new HubSpotException(params.operation() + ": a filter '" + key + "' is not a finite number");
        }
        if (value instanceof Number) {
            return value.toString();
        }
        if (value instanceof Date date) {
            return Long.toString(date.getTime());
        }
        if (value instanceof Instant instant) {
            return Long.toString(instant.toEpochMilli());
        }
        if (value instanceof OffsetDateTime dateTime) {
            return Long.toString(dateTime.toInstant().toEpochMilli());
        }
        if (value instanceof ZonedDateTime dateTime) {
            return Long.toString(dateTime.toInstant().toEpochMilli());
        }
        if (value instanceof LocalDate date) {
            return Long.toString(date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli());
        }
        throw new HubSpotException(params.operation() + ": a filter '" + key
                + "' must be a text, number, boolean or date, was " + Params.typeName(value));
    }

    private static String nextCursor(Params params, Map<String, Object> answer) {
        if (!(answer.get("paging") instanceof Map<?, ?> paging)) {
            return null;
        }
        if (!(paging.get("next") instanceof Map<?, ?> next)) {
            return null;
        }
        if (!(next.get("after") instanceof String after) || !after.matches("[A-Za-z0-9_=.-]{1,200}")) {
            throw new HubSpotException(
                    params.operation() + ": the search answer has a paging cursor that is not valid");
        }
        return after;
    }

    /** The id of the record an answer describes; fails when it is missing or not a record id. */
    private String answerId(Params params, HubSpotHttp.Response response, String label) {
        return recordIdOf(params, answerObject(params, response), label);
    }

    private static String recordIdOf(Params params, Map<String, Object> record, String label) {
        if (!(record.get("id") instanceof String id) || !RECORD_ID.matcher(id).matches()) {
            throw new HubSpotException(params.operation() + ": the answer of " + label + " has no record id");
        }
        return id;
    }

    private static void putRecord(Map<String, Object> result, Map<String, Object> record) {
        Object properties = record.get("properties");
        Map<String, Object> map = properties instanceof Map<?, ?> m ? castMap(m) : new LinkedHashMap<>();
        result.put("properties", map);
        result.put("propertiesJson", Json.write(map));
        result.put("createdAt", record.get("createdAt"));
        result.put("updatedAt", record.get("updatedAt"));
        result.put("archived", record.get("archived"));
    }

    private static Map<String, Object> answerObject(Params params, HubSpotHttp.Response response) {
        try {
            return response.json();
        } catch (HubSpotException e) {
            throw new HubSpotException(params.operation() + ": HubSpot answered HTTP " + response.status()
                    + " with a body that is not a JSON object");
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Map<?, ?> map) {
        return (Map<String, Object>) map;
    }

    private static String objectType(Params params, String parameter) {
        String value = params.required(parameter);
        if (!OBJECT_TYPE.matcher(value).matches()) {
            throw new HubSpotException(params.operation() + ": '" + parameter
                    + "' must be an object type name (contacts, companies, deals, tickets, p_<custom>) or an object"
                    + " type id such as 0-1");
        }
        return value;
    }

    private static String property(Params params, String parameter, String value) {
        if (!PROPERTY.matcher(value).matches()) {
            throw new HubSpotException(params.operation() + ": '" + parameter
                    + "' must hold property internal names (letters, digits and '_', starting with a letter)");
        }
        return value;
    }

    private static String recordId(Params params, String parameter, String value) {
        if (!RECORD_ID.matcher(value).matches()) {
            throw new HubSpotException(params.operation() + ": '" + parameter
                    + "' is not a HubSpot record id (digits); to address a record by a unique property such as the"
                    + " email, give 'idProperty'");
        }
        return value;
    }

    /**
     * Percent-encodes a unique property value as one path segment: everything but the unreserved
     * characters of RFC 3986, so a {@code /} or {@code ?} in the value cannot change the resource.
     */
    static String segment(String text) {
        if (text.equals(".") || text.equals("..")) {
            // kept by the encoding and normalised away as a path step (RFC 3986 section 5.2.4)
            throw new HubSpotException("a record identifier must not be '.' or '..'");
        }
        StringBuilder out = new StringBuilder();
        for (byte b : text.getBytes(StandardCharsets.UTF_8)) {
            int c = b & 0xFF;
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || "-._~".indexOf(c) >= 0) {
                out.append((char) c);
            } else {
                out.append('%').append(String.format("%02X", c));
            }
        }
        return out.toString();
    }
}
