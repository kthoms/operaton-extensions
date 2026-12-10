/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.servicenow;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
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
 * One configured ServiceNow instance: runs the record operations of the connector and the delegate
 * against the Table API ({@code /api/now/table/<table>[/<sys_id>]}). Parameters come in as a map,
 * results go out as a map; both are documented in the README.
 *
 * <p>Thread-safe: the operations are stateless and the HTTP layer synchronises its token cache.
 */
public final class ServiceNowClient {

    /** Default of the {@code maxRecords} of {@code query}. */
    public static final int DEFAULT_MAX_RECORDS = 100;

    /** The longest {@code query} (encoded query) text accepted, in characters. */
    static final int MAX_QUERY_LENGTH = 4000;

    /** The longest single value of a {@code filter} or a record field accepted, in characters. */
    static final int MAX_VALUE_LENGTH = 100_000;

    /**
     * The most bytes of answers one {@code query} reads over all its pages. Records are held as maps and
     * once more as JSON text, so a query needs a small multiple of this in heap; see the README.
     */
    static final long MAX_QUERY_BYTES = 32L * 1024 * 1024;

    /** The error codes {@code bpmnErrorCodes} may list: the business outcomes of a record call. */
    static final Set<String> BPMN_ERROR_CODES = Set.of("BAD_REQUEST", "FORBIDDEN", "NOT_FOUND", "CONFLICT");

    private static final int READS = -1;
    private static final int UNBOUNDED = Integer.MAX_VALUE;
    private static final int SYS_ID_LENGTH = 32;

    private static final Pattern TABLE = Pattern.compile("[a-z][a-z0-9_]{0,79}");
    private static final Pattern FIELD = Pattern.compile("[a-z_][a-z0-9_]{0,79}(\\.[a-z_][a-z0-9_]{0,79}){0,5}");
    private static final Pattern SYS_ID = Pattern.compile("[0-9a-fA-F]{32}");
    private static final Pattern DISPLAY_VALUE = Pattern.compile("true|false|all");
    private static final Set<String> COMMON = Set.of("operation", "instance", "bpmnErrorCodes");

    /** The operations. {@code writeResultLength} tells whether the call changes ServiceNow. */
    enum Operation {
        CREATE(UNBOUNDED, "create", "table", "record", "fields", "displayValue"),
        GET(READS, "get", "table", "sysId", "fields", "displayValue"),
        UPDATE(UNBOUNDED, "update", "table", "sysId", "record", "fields", "displayValue"),
        // the result of a delete echoes the sys_id (32 hexadecimal digits) and the operation name
        DELETE(SYS_ID_LENGTH, "delete", "table", "sysId"),
        QUERY(READS, "query", "table", "query", "filter", "orderBy", "fields", "displayValue", "maxRecords");

        private final String id;
        private final int writeResultLength;
        private final Set<String> parameters;

        Operation(int writeResultLength, String id, String... parameters) {
            this.id = id;
            this.writeResultLength = writeResultLength;
            this.parameters =
                    Stream.concat(COMMON.stream(), Stream.of(parameters)).collect(Collectors.toUnmodifiableSet());
        }

        /** Whether the operation changes something in ServiceNow, so that a repeat repeats the change. */
        boolean writes() {
            return writeResultLength != READS;
        }

        /**
         * The length of the longest text the result of this operation holds that the caller cannot bound
         * ({@link #UNBOUNDED} for a record), or {@code 0} for an operation that does not write.
         */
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
            throw new ServiceNowException("Unknown ServiceNow operation; valid operations: " + ids);
        }
    }

    private final String name;
    private final ServiceNowInstanceConfig config;
    private final ServiceNowHttp http;
    private final Clock clock;

    ServiceNowClient(String name, ServiceNowInstanceConfig config, Sleeper sleeper, Clock clock) {
        this.name = name;
        this.config = config;
        this.clock = clock;
        this.http = new ServiceNowHttp(name, config, sleeper, clock);
    }

    /** Drops the cached access token; the next operation requests a new one. */
    void forgetToken() {
        http.forgetToken();
    }

    /** The instance's {@code string-variable-limit}: the longest text the delegate stores as a string variable. */
    public int stringVariableLimit() {
        return config.getStringVariableLimit();
    }

    /**
     * Resolves the operation the way {@link #execute} does (same parameter parser, so surrounding
     * whitespace is ignored) and tells how long a result text of a changing operation can be.
     *
     * @return {@code 0} when the operation does not change ServiceNow, {@link Integer#MAX_VALUE} when its
     *     result holds the written record (any length), else the length of the longest echoed text
     * @throws ServiceNowException when the operation is missing or unknown, as {@link #execute} does
     */
    public static int writeResultLength(Map<String, Object> parameters) {
        return Operation.byId(new Params(parameters, "servicenow").required("operation"))
                .writeResultLength();
    }

    /** The configured name of the instance. */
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
     * @throws ServiceNowException for invalid parameters, configuration or transport problems
     * @throws ServiceNowApiException when ServiceNow answers with an error status
     * @throws BpmnError when the failure's code is listed in {@code bpmnErrorCodes}
     */
    public Map<String, Object> execute(Map<String, Object> parameters, boolean strict) {
        Params first = new Params(parameters, "servicenow");
        Operation operation = Operation.byId(first.required("operation"));
        Params params = new Params(parameters, "servicenow " + operation.id);
        if (strict) {
            params.requireKnown(operation.parameters);
        }
        Set<String> bpmnErrorCodes = bpmnErrorCodes(params);
        Instant deadline = clock.instant().plus(config.getMaxCallDuration());
        try {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("ok", true);
            result.put("operation", operation.id);
            switch (operation) {
                case CREATE -> create(params, result, deadline);
                case GET -> get(params, result, deadline);
                case UPDATE -> update(params, result, deadline);
                case DELETE -> delete(params, result, deadline);
                case QUERY -> query(params, result, deadline);
            }
            return result;
        } catch (ServiceNowApiException e) {
            String code = e.getErrorCode();
            if (code != null && bpmnErrorCodes.contains(code)) {
                throw new BpmnError(code, e.getMessage(), e);
            }
            throw e;
        }
    }

    private static Set<String> bpmnErrorCodes(Params params) {
        Set<String> codes = new TreeSet<>();
        for (String code : params.strings("bpmnErrorCodes")) {
            if (!BPMN_ERROR_CODES.contains(code)) {
                throw new ServiceNowException(
                        params.operation() + ": 'bpmnErrorCodes' may list only " + new TreeSet<>(BPMN_ERROR_CODES)
                                + ": authentication, throttling and server errors are technical failures that"
                                + " become incidents");
            }
            codes.add(code);
        }
        return codes;
    }

    // --- operations -------------------------------------------------------------------------

    private void create(Params params, Map<String, Object> result, Instant deadline) {
        String table = table(params);
        ServiceNowHttp.Response response = http.call(
                "POST",
                path(table, null) + "?" + view(params, true),
                "create " + table,
                Json.write(record(params)),
                false,
                deadline);
        putRecord(params, response, result);
    }

    private void get(Params params, Map<String, Object> result, Instant deadline) {
        String table = table(params);
        String sysId = sysId(params);
        ServiceNowHttp.Response response = http.call(
                "GET",
                path(table, sysId) + "?" + view(params, true),
                "get " + table + " " + sysId,
                null,
                true,
                deadline);
        putRecord(params, response, result);
    }

    private void update(Params params, Map<String, Object> result, Instant deadline) {
        String table = table(params);
        String sysId = sysId(params);
        ServiceNowHttp.Response response = http.call(
                "PATCH",
                path(table, sysId) + "?" + view(params, true),
                "update " + table + " " + sysId,
                Json.write(record(params)),
                // PATCH is not idempotent in effect: journal fields (work_notes, comments) append on
                // every request, so a repeat after a 5xx that did apply would duplicate the entry
                false,
                deadline);
        putRecord(params, response, result);
    }

    private void delete(Params params, Map<String, Object> result, Instant deadline) {
        String table = table(params);
        String sysId = sysId(params);
        ServiceNowHttp.Response response =
                http.call("DELETE", path(table, sysId), "delete " + table + " " + sysId, null, true, deadline);
        result.put("status", response.status());
        result.put("sysId", sysId);
        result.put("alreadyDeleted", response.alreadyDeleted());
    }

    private void query(Params params, Map<String, Object> result, Instant deadline) {
        String table = table(params);
        String encodedQuery = encodedQuery(params);
        int maxRecords = params.integer(
                "maxRecords",
                Math.min(DEFAULT_MAX_RECORDS, config.getMaxQueryRecords()),
                1,
                config.getMaxQueryRecords());
        List<Map<String, Object>> records = new ArrayList<>();
        Long totalCount = null;
        boolean truncated = false;
        int status;
        int offset = 0;
        int page = 0;
        long bytes = 0;
        while (true) {
            page++;
            // one more than still needed, so that a surplus record tells the result is cut
            int limit = Math.min(config.getPageSize(), maxRecords - records.size() + 1);
            String path = path(table, null) + "?" + view(params, false) + "&sysparm_query=" + encode(encodedQuery)
                    + "&sysparm_limit=" + limit + "&sysparm_offset=" + offset;
            ServiceNowHttp.Response response =
                    http.call("GET", path, "query " + table + " (page " + page + ")", null, true, deadline);
            status = response.status();
            bytes += response.body().length;
            if (bytes > MAX_QUERY_BYTES) {
                throw new ServiceNowException(params.operation() + ": the answers of the query are larger than "
                        + MAX_QUERY_BYTES + " bytes; narrow the query, name the 'fields' you need or lower"
                        + " 'maxRecords'");
            }
            if (totalCount == null) {
                totalCount = totalCount(response);
            }
            List<?> pageRecords = resultList(params, response);
            for (Object entry : pageRecords) {
                if (!(entry instanceof Map<?, ?> map)) {
                    throw new ServiceNowException(
                            params.operation() + ": the query answer has a record that is not an object");
                }
                if (records.size() == maxRecords) {
                    truncated = true;
                    break;
                }
                records.add(castMap(map));
            }
            offset += pageRecords.size();
            if (truncated) {
                break;
            }
            if (totalCount != null) {
                // X-Total-Count decides: an instance may answer fewer records than asked for (a lower
                // limit than sysparm_limit), which is not the end of the data
                if (offset >= totalCount) {
                    break;
                }
                if (records.size() >= maxRecords) {
                    truncated = true;
                    break;
                }
                if (pageRecords.isEmpty()) {
                    throw new ServiceNowException(params.operation() + ": " + table + " answered no records at offset "
                            + offset + " although X-Total-Count says " + totalCount + " match; the result would be"
                            + " incomplete");
                }
            } else if (pageRecords.size() < limit) {
                // without X-Total-Count (the Table API sends it on every query) a short page is taken as the end
                break;
            }
        }
        result.put("status", status);
        result.put("records", records);
        result.put("recordsJson", Json.write(records));
        result.put("recordCount", records.size());
        result.put("truncated", truncated);
        if (totalCount != null) {
            result.put("totalCount", totalCount);
        }
    }

    // --- helpers ----------------------------------------------------------------------------

    private void putRecord(Params params, ServiceNowHttp.Response response, Map<String, Object> result) {
        Map<String, Object> record = resultObject(params, response);
        result.put("status", response.status());
        result.put("sysId", sysIdOf(params, record));
        Object number = record.get("number");
        if (number instanceof String text) {
            result.put("number", text);
        } else if (number instanceof Map<?, ?> display && display.get("value") instanceof String text) {
            result.put("number", text);
        }
        result.put("record", record);
        result.put("recordJson", Json.write(record));
    }

    /** The {@code sys_id} of a record answer, as text also when the answer holds a display-value object. */
    private static String sysIdOf(Params params, Map<String, Object> record) {
        Object value = record.get("sys_id");
        if (value instanceof Map<?, ?> display) {
            value = display.get("value");
        }
        if (!(value instanceof String id) || !SYS_ID.matcher(id).matches()) {
            throw new ServiceNowException(params.operation() + ": the answer has no record sys_id");
        }
        return id;
    }

    /** The {@code result} object of a single-record answer. */
    private static Map<String, Object> resultObject(Params params, ServiceNowHttp.Response response) {
        Object result = answer(params, response).get("result");
        if (!(result instanceof Map<?, ?> map)) {
            throw new ServiceNowException(params.operation() + ": ServiceNow answered HTTP " + response.status()
                    + " without a 'result' object");
        }
        return castMap(map);
    }

    /** The {@code result} array of a query answer. */
    private static List<?> resultList(Params params, ServiceNowHttp.Response response) {
        Object result = answer(params, response).get("result");
        if (!(result instanceof List<?> list)) {
            throw new ServiceNowException(params.operation() + ": ServiceNow answered HTTP " + response.status()
                    + " without a 'result' array");
        }
        return list;
    }

    private static Map<String, Object> answer(Params params, ServiceNowHttp.Response response) {
        try {
            return response.json();
        } catch (ServiceNowException e) {
            throw new ServiceNowException(params.operation() + ": ServiceNow answered HTTP " + response.status()
                    + " with a body that is not a JSON object");
        }
    }

    /** The {@code X-Total-Count} header (the number of records that match), or {@code null} when absent or no number. */
    private static Long totalCount(ServiceNowHttp.Response response) {
        return response.headers()
                .firstValue("X-Total-Count")
                .filter(value -> value.trim().matches("[0-9]{1,18}"))
                .map(value -> Long.valueOf(value.trim()))
                .orElse(null);
    }

    /**
     * The record values: a non-empty map whose keys are field names and whose values are text, numbers
     * or booleans ({@code null} clears a field). A reference field takes the {@code sys_id} of the
     * referenced record.
     */
    private Map<String, Object> record(Params params) {
        Map<String, Object> record = params.map("record");
        if (record == null || record.isEmpty()) {
            throw new ServiceNowException(params.operation() + ": parameter 'record' is required: a map or JSON"
                    + " object of field names to values");
        }
        for (Map.Entry<String, Object> entry : record.entrySet()) {
            checkField(params, "record", entry.getKey());
            Object value = entry.getValue();
            if (value instanceof Map || value instanceof Iterable) {
                throw new ServiceNowException(params.operation() + ": a value of 'record' must be text, a number, a"
                        + " boolean or null; a reference field takes the sys_id of the referenced record");
            }
            if (value instanceof CharSequence text && text.length() > MAX_VALUE_LENGTH) {
                throw new ServiceNowException(params.operation() + ": a value of 'record' is longer than "
                        + MAX_VALUE_LENGTH + " characters");
            }
        }
        return record;
    }

    /**
     * The {@code sysparm_query} of a query: the optional {@code query} (ServiceNow's encoded query
     * language, passed on as it is) and the conditions of {@code filter} (field equals value, joined
     * with {@code ^}), then {@code ORDERBY} / {@code ORDERBYDESC} parts. Without {@code orderBy} the
     * result is ordered by {@code sys_id}, so that the pages of a long result do not overlap.
     *
     * <p>The values of {@code filter} cannot change the query: a value holding the query syntax
     * character {@code ^}, a control character or starting with {@code javascript:} (which the
     * instance would evaluate) is refused. The whole text is bounded and
     * percent-encoded when it is sent.
     */
    private String encodedQuery(Params params) {
        List<String> parts = new ArrayList<>();
        String raw = params.string("query");
        if (raw != null) {
            checkQueryText(params, "query", raw);
            parts.add(raw);
        }
        Map<String, Object> filter = params.map("filter");
        if (filter != null) {
            for (Map.Entry<String, Object> entry : filter.entrySet()) {
                checkField(params, "filter", entry.getKey());
                Object value = entry.getValue();
                if (value == null || value instanceof Map || value instanceof Iterable) {
                    throw new ServiceNowException(
                            params.operation() + ": a value of 'filter' must be text, a number or a boolean");
                }
                String text = value.toString();
                if (text.indexOf('^') >= 0) {
                    throw new ServiceNowException(params.operation() + ": a value of 'filter' must not contain '^',"
                            + " the separator of the encoded query; use the 'query' parameter for such a condition");
                }
                String lower = text.strip().toLowerCase(Locale.ROOT);
                if (lower.startsWith("javascript:") || lower.contains("@javascript:")) {
                    throw new ServiceNowException(params.operation() + ": a value of 'filter' must not be a script"
                            + " ('javascript:'); the encoded query would run it on the instance");
                }
                checkQueryText(params, "filter", text);
                parts.add(entry.getKey() + "=" + text);
            }
        }
        List<String> orderBy = params.strings("orderBy");
        for (String field : orderBy) {
            boolean descending = field.startsWith("-");
            String column = descending ? field.substring(1) : field;
            checkField(params, "orderBy", column);
            parts.add((descending ? "ORDERBYDESC" : "ORDERBY") + column);
        }
        if (orderBy.isEmpty()) {
            parts.add("ORDERBYsys_id");
        }
        String query = String.join("^", parts);
        if (query.length() > MAX_QUERY_LENGTH) {
            throw new ServiceNowException(
                    params.operation() + ": the query is longer than " + MAX_QUERY_LENGTH + " characters; narrow it");
        }
        return query;
    }

    private static void checkQueryText(Params params, String parameter, String text) {
        if (text.length() > MAX_QUERY_LENGTH) {
            throw new ServiceNowException(
                    params.operation() + ": '" + parameter + "' is longer than " + MAX_QUERY_LENGTH + " characters");
        }
        for (int i = 0; i < text.length(); i++) {
            if (Character.isISOControl(text.charAt(i))) {
                throw new ServiceNowException(
                        params.operation() + ": '" + parameter + "' must not contain control characters");
            }
        }
    }

    /**
     * The query string that shapes the answer: reference fields as plain {@code sys_id}s (no link
     * objects), {@code sysparm_display_value} and {@code sysparm_fields} when asked for; {@code
     * sys_id} is always among the fields of a write or read of one record.
     */
    private String view(Params params, boolean withSysId) {
        StringBuilder query = new StringBuilder("sysparm_exclude_reference_link=true");
        String display = params.string("displayValue");
        if (display != null) {
            if (!DISPLAY_VALUE.matcher(display).matches()) {
                throw new ServiceNowException(params.operation() + ": 'displayValue' must be true, false or all");
            }
            query.append("&sysparm_display_value=").append(display);
        }
        List<String> fields = params.strings("fields");
        if (!fields.isEmpty()) {
            for (String field : fields) {
                checkField(params, "fields", field);
            }
            List<String> requested = new ArrayList<>(fields);
            if (withSysId && !requested.contains("sys_id")) {
                // the answer holds only the requested fields; the operation reports the record's sys_id
                requested.add("sys_id");
            }
            query.append("&sysparm_fields=").append(encode(String.join(",", requested)));
        }
        return query.toString();
    }

    private String table(Params params) {
        String table = params.required("table");
        if (!TABLE.matcher(table).matches()) {
            throw new ServiceNowException(params.operation()
                    + ": 'table' must be a table name (lower-case letters, digits and '_', starting with a letter)");
        }
        if (!config.allows(table)) {
            throw new ServiceNowException(params.operation() + ": table '" + table
                    + "' is not in allowed-tables of ServiceNow instance '" + name + "'");
        }
        return table;
    }

    private static String sysId(Params params) {
        String value = params.required("sysId");
        if (!SYS_ID.matcher(value).matches()) {
            throw new ServiceNowException(params.operation() + ": 'sysId' is not a sys_id (32 hexadecimal digits)");
        }
        return value;
    }

    private void checkField(Params params, String parameter, String value) {
        if (!FIELD.matcher(value).matches()) {
            throw new ServiceNowException(params.operation() + ": '" + parameter
                    + "' must hold field names (lower-case letters, digits and '_', dots to follow references)");
        }
        if (value.indexOf('.') >= 0 && !config.getAllowedTables().isEmpty()) {
            // a dotted name reads or filters on the referenced table, which allowed-tables does not list
            throw new ServiceNowException(params.operation() + ": '" + parameter
                    + "' must not hold a dotted field name when allowed-tables is set: it would reach a table that"
                    + " allowed-tables does not list");
        }
    }

    private static String path(String table, String sysId) {
        return ServiceNowHttp.TABLE_PATH + "/" + table + (sysId == null ? "" : "/" + sysId);
    }

    /** Percent-encodes everything but the unreserved characters of RFC 3986, so no value can add a parameter. */
    static String encode(String text) {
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

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Map<?, ?> map) {
        return (Map<String, Object>) map;
    }
}
