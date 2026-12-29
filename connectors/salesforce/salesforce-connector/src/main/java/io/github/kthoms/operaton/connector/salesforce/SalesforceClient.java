/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.salesforce;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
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
 * One configured Salesforce org: runs the record operations of the connector and the delegate
 * against the REST API ({@code /services/data/v<api-version>/sobjects} and {@code /query}).
 * Parameters come in as a map, results go out as a map; both are documented in the README.
 *
 * <p>Thread-safe: the operations are stateless and the HTTP layer synchronises its token cache.
 */
public final class SalesforceClient {

    /** Default and lower bound of the {@code maxRecords} of {@code query}. */
    public static final int DEFAULT_MAX_RECORDS = 2000;

    /**
     * Error codes that describe the transport or the credentials, not the record: they are never
     * turned into BPMN errors.
     */
    static final Set<String> TECHNICAL_CODES =
            Set.of("INVALID_SESSION_ID", "REQUEST_LIMIT_EXCEEDED", "API_DISABLED_FOR_ORG", "API_CURRENTLY_DISABLED");

    private static final int READS = -1;

    /**
     * The longest text the result of a writing operation holds: a Salesforce record id (18 characters;
     * the 15-character form is shorter). The result of a write holds only {@code operation} (at most 6
     * characters), {@code id} (for update and delete the caller's {@code recordId}, validated as 15 or 18
     * characters; for create and upsert Salesforce's answer, validated the same way), {@code status} (a
     * number) and {@code created} (a boolean).
     */
    static final int LONGEST_WRITE_TEXT = 18;

    private static final Pattern NAME = Pattern.compile("[A-Za-z][A-Za-z0-9_]{0,79}");
    private static final Pattern RECORD_ID = Pattern.compile("[A-Za-z0-9]{15}([A-Za-z0-9]{3})?");
    private static final Pattern ERROR_CODE = Pattern.compile("[A-Z][A-Z0-9_]{0,79}");
    private static final Pattern NEXT_RECORDS =
            Pattern.compile("/services/data/v[0-9]{2,3}\\.0/query/[A-Za-z0-9][A-Za-z0-9._-]{0,199}");
    private static final Set<String> COMMON = Set.of("operation", "org", "bpmnErrorCodes");

    /**
     * The operations. {@code writeResultLength} tells whether the call changes Salesforce.
     */
    enum Operation {
        CREATE(LONGEST_WRITE_TEXT, "create", "sObject", "record"),
        UPDATE(LONGEST_WRITE_TEXT, "update", "sObject", "recordId", "record"),
        UPSERT(LONGEST_WRITE_TEXT, "upsert", "sObject", "externalIdField", "externalId", "record"),
        GET(READS, "get", "sObject", "recordId", "externalIdField", "externalId", "fields"),
        QUERY(READS, "query", "soql", "parameters", "maxRecords"),
        DELETE(LONGEST_WRITE_TEXT, "delete", "sObject", "recordId");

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

        /** Whether the operation changes something in Salesforce, so that a repeat repeats the change. */
        boolean writes() {
            return writeResultLength != READS;
        }

        /**
         * The length of the longest text the result of this operation holds, or {@code 0} for an operation
         * that does not write.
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
            throw new SalesforceException("Unknown Salesforce operation; valid operations: " + ids);
        }
    }

    private final String name;
    private final SalesforceOrgConfig config;
    private final SalesforceHttp http;
    private final Clock clock;

    SalesforceClient(String name, SalesforceOrgConfig config, Sleeper sleeper, Clock clock) {
        this.name = name;
        this.config = config;
        this.clock = clock;
        JwtSigner signer = config.isJwtBearer() ? JwtSigner.of(name, config) : null;
        this.http = new SalesforceHttp(name, config, signer, sleeper, clock);
    }

    /** Drops the cached access token; the next operation requests a new one. */
    void forgetToken() {
        http.forgetToken();
    }

    /** The org's {@code string-variable-limit}: the longest text the delegate stores as a string variable. */
    public int stringVariableLimit() {
        return config.getStringVariableLimit();
    }

    /**
     * Resolves the operation the way {@link #execute} does (same parameter parser, so surrounding
     * whitespace is ignored) and tells how long a result text of a changing operation can be.
     *
     * @return {@code 0} when the operation does not change Salesforce, else the length of the longest
     *     text its result holds ({@value #LONGEST_WRITE_TEXT})
     * @throws SalesforceException when the operation is missing or unknown, as {@link #execute} does
     */
    public static int writeResultLength(Map<String, Object> parameters) {
        return Operation.byId(new Params(parameters, "salesforce").required("operation"))
                .writeResultLength();
    }

    /**
     * The canonical id of the operation, resolved like {@link #execute} does.
     *
     * @throws SalesforceException when the operation is missing or unknown
     */
    public static String operationId(Map<String, Object> parameters) {
        return Operation.byId(new Params(parameters, "salesforce").required("operation"))
                .id();
    }

    /** The configured name of the org. */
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
     * @throws SalesforceException for invalid parameters, configuration or transport problems
     * @throws SalesforceApiException when Salesforce answers with an error status
     * @throws BpmnError when the Salesforce error code is listed in {@code bpmnErrorCodes}
     */
    public Map<String, Object> execute(Map<String, Object> parameters, boolean strict) {
        Params first = new Params(parameters, "salesforce");
        Operation operation = Operation.byId(first.required("operation"));
        Params params = new Params(parameters, "salesforce " + operation.id);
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
                case UPDATE -> update(params, result, deadline);
                case UPSERT -> upsert(params, result, deadline);
                case GET -> get(params, result, deadline);
                case QUERY -> query(params, result, deadline);
                case DELETE -> delete(params, result, deadline);
            }
            return result;
        } catch (SalesforceApiException e) {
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
            if (!ERROR_CODE.matcher(code).matches()) {
                throw new SalesforceException(params.operation()
                        + ": 'bpmnErrorCodes' must list Salesforce error codes such as NOT_FOUND or"
                        + " FIELD_CUSTOM_VALIDATION_EXCEPTION (upper case, digits and '_')");
            }
            if (TECHNICAL_CODES.contains(code)) {
                throw new SalesforceException(params.operation() + ": 'bpmnErrorCodes' must not list " + code
                        + ": it is a technical failure, not a business outcome; let it become an incident");
            }
            codes.add(code);
        }
        return codes;
    }

    // --- operations -------------------------------------------------------------------------

    private void create(Params params, Map<String, Object> result, Instant deadline) {
        String sObject = name(params, "sObject");
        String body = Json.write(record(params));
        SalesforceHttp.Response response = http.call(
                "POST", http.dataPath() + "/sobjects/" + sObject + "/", "create " + sObject, body, false, deadline);
        Map<String, Object> answer = saveResult(params, sObject, response);
        result.put("status", response.status());
        result.put("id", answer.get("id"));
    }

    private void update(Params params, Map<String, Object> result, Instant deadline) {
        String sObject = name(params, "sObject");
        String id = recordId(params, params.required("recordId"));
        SalesforceHttp.Response response = http.call(
                "PATCH",
                http.dataPath() + "/sobjects/" + sObject + "/" + id,
                "update " + sObject + " " + id,
                Json.write(record(params)),
                true,
                deadline);
        result.put("status", response.status());
        result.put("id", id);
    }

    private void upsert(Params params, Map<String, Object> result, Instant deadline) {
        String sObject = name(params, "sObject");
        String field = name(params, "externalIdField");
        String externalId = params.required("externalId");
        SalesforceHttp.Response response = http.call(
                "PATCH",
                http.dataPath() + "/sobjects/" + sObject + "/" + field + "/" + segment(params, externalId),
                "upsert " + sObject + " by " + field,
                Json.write(record(params)),
                true,
                deadline);
        if (response.status() == 204 || response.body().length == 0) {
            throw new SalesforceException(params.operation() + ": Salesforce answered HTTP " + response.status()
                    + " without a body; upsert needs api-version 46.0 or later to report the record id");
        }
        Map<String, Object> answer = saveResult(params, sObject, response);
        if (!(answer.get("created") instanceof Boolean created)) {
            throw new SalesforceException(
                    params.operation() + ": the upsert answer of " + sObject + " has no boolean 'created'");
        }
        result.put("status", response.status());
        result.put("id", answer.get("id"));
        result.put("created", created);
    }

    private void get(Params params, Map<String, Object> result, Instant deadline) {
        String sObject = name(params, "sObject");
        String recordId = params.string("recordId");
        String field = params.string("externalIdField");
        String externalId = params.string("externalId");
        String path;
        String label;
        if (recordId != null) {
            if (field != null || externalId != null) {
                throw new SalesforceException(params.operation()
                        + ": give either 'recordId' or 'externalIdField' with 'externalId', not both");
            }
            String id = recordId(params, recordId);
            path = "/sobjects/" + sObject + "/" + id;
            label = "get " + sObject + " " + id;
        } else {
            if (field == null || externalId == null) {
                throw new SalesforceException(
                        params.operation() + ": 'recordId', or 'externalIdField' with 'externalId', is required");
            }
            String checked = name(params, "externalIdField");
            path = "/sobjects/" + sObject + "/" + checked + "/" + segment(params, externalId);
            label = "get " + sObject + " by " + checked;
        }
        List<String> fields = params.strings("fields");
        for (String fieldName : fields) {
            checkName(params, "fields", fieldName);
        }
        String query = fields.isEmpty() ? "" : "?fields=" + String.join(",", fields);
        SalesforceHttp.Response response =
                http.call("GET", http.dataPath() + path + query, label, null, true, deadline);
        Map<String, Object> record = withoutAttributes(answerObject(params, response));
        result.put("status", response.status());
        result.put("id", record.get("Id"));
        result.put("record", record);
        result.put("recordJson", Json.write(record));
    }

    private void query(Params params, Map<String, Object> result, Instant deadline) {
        String template = params.required("soql");
        Map<String, Object> values = params.map("parameters");
        String soql = Soql.bind(params.operation(), template, values == null ? Map.of() : values);
        int maxRecords = params.integer(
                "maxRecords",
                Math.min(DEFAULT_MAX_RECORDS, config.getMaxQueryRecords()),
                1,
                config.getMaxQueryRecords());
        String path = http.dataPath() + "/query?q="
                + URLEncoder.encode(soql, StandardCharsets.UTF_8).replace("+", "%20");
        List<Map<String, Object>> records = new ArrayList<>();
        Object totalSize = null;
        boolean truncated = false;
        int status;
        int page = 0;
        while (true) {
            page++;
            SalesforceHttp.Response response =
                    http.call("GET", path, "query (page " + page + ")", null, true, deadline);
            status = response.status();
            Map<String, Object> answer = answerObject(params, response);
            if (totalSize == null) {
                totalSize = answer.get("totalSize");
            }
            if (!(answer.get("records") instanceof List<?> pageRecords)) {
                throw new SalesforceException(params.operation() + ": the query answer has no 'records' array");
            }
            for (Object entry : pageRecords) {
                if (!(entry instanceof Map<?, ?> map)) {
                    throw new SalesforceException(
                            params.operation() + ": the query answer has a record that is not an object");
                }
                if (records.size() == maxRecords) {
                    truncated = true;
                    break;
                }
                records.add(withoutAttributes(castMap(map)));
            }
            boolean done = Boolean.TRUE.equals(answer.get("done"));
            if (truncated || done) {
                break;
            }
            if (!(answer.get("nextRecordsUrl") instanceof String next)
                    || !NEXT_RECORDS.matcher(next).matches()) {
                throw new SalesforceException(
                        params.operation() + ": the query answer says it is not done but has no valid nextRecordsUrl");
            }
            if (records.size() == maxRecords) {
                truncated = true;
                break;
            }
            path = next;
        }
        result.put("status", status);
        result.put("records", records);
        result.put("recordsJson", Json.write(records));
        result.put("recordCount", records.size());
        result.put("totalSize", totalSize);
        result.put("truncated", truncated);
    }

    private void delete(Params params, Map<String, Object> result, Instant deadline) {
        String sObject = name(params, "sObject");
        String id = recordId(params, params.required("recordId"));
        SalesforceHttp.Response response = http.call(
                "DELETE",
                http.dataPath() + "/sobjects/" + sObject + "/" + id,
                "delete " + sObject + " " + id,
                null,
                true,
                deadline);
        result.put("status", response.status());
        result.put("id", id);
    }

    // --- helpers ----------------------------------------------------------------------------

    /** The record values: a non-empty map whose keys are field API names. */
    private static Map<String, Object> record(Params params) {
        Map<String, Object> record = params.map("record");
        if (record == null || record.isEmpty()) {
            throw new SalesforceException(params.operation() + ": parameter 'record' is required: a map or JSON object"
                    + " of field API names to values");
        }
        for (String field : record.keySet()) {
            checkName(params, "record", field);
        }
        return record;
    }

    /** The {@code {"id":..,"success":..,"errors":[..]}} answer of create and upsert. */
    private Map<String, Object> saveResult(Params params, String sObject, SalesforceHttp.Response response) {
        Map<String, Object> answer = answerObject(params, response);
        if (!Boolean.TRUE.equals(answer.get("success"))) {
            throw new SalesforceApiException(
                    "Salesforce " + params.operation() + " of " + sObject + " (org '" + name + "') answered HTTP "
                            + response.status() + " without success",
                    response.status(),
                    SalesforceHttp.errorsOf(answer.get("errors")));
        }
        if (!(answer.get("id") instanceof String id) || !RECORD_ID.matcher(id).matches()) {
            throw new SalesforceException(params.operation() + ": the answer for " + sObject + " has no record id");
        }
        return answer;
    }

    private static Map<String, Object> answerObject(Params params, SalesforceHttp.Response response) {
        try {
            return response.json();
        } catch (SalesforceException e) {
            throw new SalesforceException(params.operation() + ": Salesforce answered HTTP " + response.status()
                    + " with a body that is not a JSON object");
        }
    }

    /** A copy of the record without the {@code attributes} entries, also inside related records and sub-queries. */
    static Map<String, Object> withoutAttributes(Map<String, Object> record) {
        Map<String, Object> copy = new LinkedHashMap<>();
        record.forEach((key, value) -> {
            if ("attributes".equals(key)) {
                return;
            }
            copy.put(key, strip(value));
        });
        return copy;
    }

    @SuppressWarnings("unchecked")
    private static Object strip(Object value) {
        if (value instanceof Map<?, ?> map) {
            return withoutAttributes((Map<String, Object>) map);
        }
        if (value instanceof List<?> list) {
            List<Object> copy = new ArrayList<>(list.size());
            for (Object element : list) {
                copy.add(strip(element));
            }
            return copy;
        }
        return value;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Map<?, ?> map) {
        return (Map<String, Object>) map;
    }

    private static String name(Params params, String parameter) {
        String value = params.required(parameter);
        checkName(params, parameter, value);
        return value;
    }

    private static void checkName(Params params, String parameter, String value) {
        if (!NAME.matcher(value).matches()) {
            throw new SalesforceException(params.operation() + ": '" + parameter
                    + "' must hold Salesforce API names (letters, digits and '_', starting with a letter)");
        }
    }

    private static String recordId(Params params, String value) {
        if (!RECORD_ID.matcher(value).matches()) {
            throw new SalesforceException(
                    params.operation() + ": 'recordId' is not a Salesforce record id (15 or 18 letters and digits)");
        }
        return value;
    }

    /**
     * Percent-encodes an external id as one path segment: everything but the unreserved characters
     * of RFC 3986, so a {@code /} or {@code ?} in the value cannot change the resource.
     */
    static String segment(Params params, String text) {
        if (text.equals(".") || text.equals("..")) {
            // kept by the encoding and normalised away as a path step (RFC 3986 section 5.2.4)
            throw new SalesforceException(params.operation() + ": 'externalId' must not be '.' or '..'");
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
