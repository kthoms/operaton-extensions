/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.airtable;

import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.operaton.bpm.engine.delegate.BpmnError;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One configured Airtable account: runs the record operations of the connector and the delegate
 * against the Airtable Web API ({@code /v0/{baseId}/{tableIdOrName}}) of the account's base.
 * Parameters come in as a map, results go out as a map; both are documented in the README.
 *
 * <p>Thread-safe: the operations are stateless.
 */
public final class AirtableClient {

    /** Default {@code maxRecords} of {@code list}, bounded by the account's {@code max-list-records}. */
    public static final int DEFAULT_MAX_RECORDS = 100;

    /** Airtable's largest batch of one create, update, upsert or delete request. */
    public static final int MAX_BATCH = 10;

    /** Airtable's largest page of a list. */
    static final int LIST_PAGE = 100;

    /** Airtable rejects URLs of 16000 characters or more. */
    static final int MAX_URL_LENGTH = 15_999;

    private static final int READS = -1;

    /**
     * The longest text the result of a writing operation holds: {@code recordIdsJson} with {@value
     * #MAX_BATCH} record ids ({@code ["rec...",...]}: 10 x 19 characters, 9 commas and 2 brackets). The
     * other texts are the operation (at most 6 characters) and a single record id (17 characters).
     */
    static final int LONGEST_WRITE_TEXT = MAX_BATCH * 19 + (MAX_BATCH - 1) + 2;

    /** The error types that describe the credentials, the permissions, the rate limit or Airtable, not the record. */
    static final Set<String> TECHNICAL_CODES = Set.of(
            "AUTHENTICATION_REQUIRED",
            "INVALID_API_KEY",
            "INVALID_PERMISSIONS",
            "INVALID_PERMISSIONS_OR_MODEL_NOT_FOUND",
            "NOT_AUTHORIZED",
            "RATE_LIMIT_REACHED",
            "RETRIABLE_ERROR",
            "SERVER_ERROR");

    private static final Logger LOG = LoggerFactory.getLogger(AirtableClient.class);
    private static final Pattern RECORD_ID = Pattern.compile("rec[A-Za-z0-9]{14}");
    private static final Pattern ERROR_CODE = Pattern.compile("[A-Z][A-Z0-9_]{0,79}");
    private static final Pattern OFFSET = Pattern.compile("[A-Za-z0-9/._-]{1,200}");
    /** {@code HTTP_<status>} of the statuses {@link AirtableApiException#isTechnical()} names: never a BPMN error. */
    private static final Pattern TECHNICAL_HTTP_CODE = Pattern.compile("HTTP_(401|403|429|5[0-9][0-9])");

    private static final Set<String> COMMON = Set.of("operation", "account", "bpmnErrorCodes");

    /** The operations. {@code writeResultLength} is {@link #READS} for an operation that does not change Airtable. */
    enum Operation {
        CREATE(LONGEST_WRITE_TEXT, "create", "table", "fields", "records", "typecast"),
        UPDATE(LONGEST_WRITE_TEXT, "update", "table", "recordId", "fields", "records", "typecast", "replace"),
        UPSERT(LONGEST_WRITE_TEXT, "upsert", "table", "fieldsToMergeOn", "fields", "records", "typecast"),
        DELETE(LONGEST_WRITE_TEXT, "delete", "table", "recordId", "recordIds"),
        GET(READS, "get", "table", "recordId"),
        LIST(
                READS,
                "list",
                "table",
                "view",
                "filterByFormula",
                "match",
                "fields",
                "sortField",
                "sortDirection",
                "maxRecords");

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
            throw new AirtableException("Unknown Airtable operation; valid operations: " + ids);
        }
    }

    private final String name;
    private final AirtableAccountConfig config;
    private final AirtableHttp http;
    private final Clock clock;

    AirtableClient(String name, AirtableAccountConfig config, Sleeper sleeper, Clock clock) {
        this.name = name;
        this.config = config;
        this.clock = clock;
        this.http = new AirtableHttp(name, config, sleeper, clock);
    }

    /** The account's {@code string-variable-limit}: the longest text the delegate stores as a string variable. */
    public int stringVariableLimit() {
        return config.getStringVariableLimit();
    }

    /**
     * Resolves the operation the way {@link #execute} does and tells how long a result text of a
     * changing operation can be.
     *
     * @return {@code 0} when the operation does not change Airtable, else the length of the longest text
     *     its result holds ({@value #LONGEST_WRITE_TEXT})
     * @throws AirtableException when the operation is missing or unknown, as {@link #execute} does
     */
    public static int writeResultLength(Map<String, Object> parameters) {
        return Operation.byId(new Params(parameters, "airtable").required("operation"))
                .writeResultLength();
    }

    /**
     * The canonical id of the operation, resolved like {@link #execute} does.
     *
     * @throws AirtableException when the operation is missing or unknown
     */
    public static String operationId(Map<String, Object> parameters) {
        return Operation.byId(new Params(parameters, "airtable").required("operation"))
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
     * @throws AirtableException for invalid parameters, configuration or transport problems
     * @throws AirtableApiException when Airtable answers with an error status
     * @throws BpmnError when the error type is listed in {@code bpmnErrorCodes}
     */
    public Map<String, Object> execute(Map<String, Object> parameters, boolean strict) {
        Params first = new Params(parameters, "airtable");
        Operation operation = Operation.byId(first.required("operation"));
        Params params = new Params(parameters, "airtable " + operation.id);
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
                case DELETE -> delete(params, result, deadline);
                case GET -> get(params, result, deadline);
                case LIST -> list(params, result, deadline);
            }
            return result;
        } catch (AirtableApiException e) {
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
                throw new AirtableException(params.operation()
                        + ": 'bpmnErrorCodes' must list Airtable error types such as INVALID_VALUE_FOR_COLUMN,"
                        + " NOT_FOUND or ROW_DOES_NOT_EXIST, or HTTP_<status> for an answer without a type (upper"
                        + " case, digits and '_')");
            }
            if (TECHNICAL_CODES.contains(code)
                    || TECHNICAL_HTTP_CODE.matcher(code).matches()) {
                throw new AirtableException(params.operation() + ": 'bpmnErrorCodes' must not list " + code
                        + ": it is a technical failure, not a business outcome; let it become an incident");
            }
            codes.add(code);
        }
        return codes;
    }

    // --- operations -------------------------------------------------------------------------

    private void create(Params params, Map<String, Object> result, Instant deadline) {
        String table = table(params);
        List<Map<String, Object>> records = new ArrayList<>();
        for (Map<String, Object> fields : fieldMaps(params)) {
            records.add(Map.of("fields", fields));
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("records", records);
        body.put("typecast", params.flag("typecast"));
        String label = "create in " + label(table);
        AirtableHttp.Response response = http.call("POST", tablePath(table), label, Json.write(body), false, deadline);
        result.put("status", response.status());
        putWriteIds(result, null);
        confirmed(params, response, label, answer -> putWriteIds(result, recordIds(answer, records.size(), false)));
    }

    private void update(Params params, Map<String, Object> result, Instant deadline) {
        String table = table(params);
        List<Map<String, Object>> records = new ArrayList<>();
        String recordId = params.string("recordId");
        if (recordId != null) {
            if (params.raw("records") != null) {
                throw new AirtableException(
                        params.operation() + ": give either 'recordId' with 'fields' or 'records'," + " not both");
            }
            records.add(Map.of("id", recordId(params, "recordId", recordId), "fields", fields(params)));
        } else {
            if (params.raw("fields") != null) {
                throw new AirtableException(params.operation() + ": 'fields' needs 'recordId'; to update several"
                        + " records give 'records', a list of {id, fields}");
            }
            for (Map<String, Object> entry : objects(params, "records")) {
                Set<String> keys = new TreeSet<>(entry.keySet());
                if (!keys.equals(Set.of("fields", "id"))) {
                    throw new AirtableException(params.operation() + ": every entry of 'records' must have exactly"
                            + " the keys 'id' and 'fields'");
                }
                if (!(entry.get("id") instanceof String id)) {
                    throw new AirtableException(params.operation() + ": every entry of 'records' needs a text 'id'");
                }
                records.add(Map.of(
                        "id",
                        recordId(params, "records", id),
                        "fields",
                        fieldMap(params, "records", entry.get("fields"))));
            }
            if (records.isEmpty()) {
                throw new AirtableException(
                        params.operation() + ": 'recordId' with 'fields', or 'records', is required");
            }
        }
        checkBatch(params, records.size());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("records", records);
        body.put("typecast", params.flag("typecast"));
        boolean replace = params.flag("replace");
        String label = (replace ? "replace in " : "update in ") + label(table);
        AirtableHttp.Response response =
                http.call(replace ? "PUT" : "PATCH", tablePath(table), label, Json.write(body), true, deadline);
        result.put("status", response.status());
        putWriteIds(result, null);
        confirmed(params, response, label, answer -> putWriteIds(result, recordIds(answer, records.size(), false)));
    }

    private void upsert(Params params, Map<String, Object> result, Instant deadline) {
        String table = table(params);
        List<String> mergeOn = params.strings("fieldsToMergeOn");
        if (mergeOn.isEmpty() || mergeOn.size() > 3) {
            throw new AirtableException(params.operation()
                    + ": 'fieldsToMergeOn' is required: 1 to 3 field names whose values identify a record");
        }
        for (String field : mergeOn) {
            fieldName(params, "fieldsToMergeOn", field);
        }
        List<Map<String, Object>> fieldMaps = fieldMaps(params);
        List<Map<String, Object>> records = new ArrayList<>();
        for (Map<String, Object> fields : fieldMaps) {
            for (String field : mergeOn) {
                if (fields.get(field) == null) {
                    throw new AirtableException(params.operation() + ": every record needs a value for the"
                            + " 'fieldsToMergeOn' field '" + field + "'");
                }
            }
            records.add(Map.of("fields", fields));
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("performUpsert", Map.of("fieldsToMergeOn", mergeOn));
        body.put("records", records);
        body.put("typecast", params.flag("typecast"));
        String label = "upsert in " + label(table);
        AirtableHttp.Response response = http.call("PATCH", tablePath(table), label, Json.write(body), true, deadline);
        result.put("status", response.status());
        putWriteIds(result, null);
        putUpsertIds(result, null, null, 0);
        confirmed(params, response, label, answer -> {
            List<String> ids = recordIds(answer, records.size(), false);
            List<String> created = idList(answer, "createdRecords");
            List<String> updated = idList(answer, "updatedRecords");
            if (created.size() + updated.size() != ids.size()) {
                throw new AirtableException("the upsert answer lists " + created.size() + " created and "
                        + updated.size() + " updated records for " + ids.size() + " records");
            }
            putWriteIds(result, ids);
            putUpsertIds(result, created, updated, ids.size());
        });
    }

    private void delete(Params params, Map<String, Object> result, Instant deadline) {
        String table = table(params);
        List<String> ids = new ArrayList<>();
        String recordId = params.string("recordId");
        if (recordId != null) {
            if (params.raw("recordIds") != null) {
                throw new AirtableException(params.operation() + ": give either 'recordId' or 'recordIds', not both");
            }
            ids.add(recordId(params, "recordId", recordId));
        } else {
            for (String id : params.strings("recordIds")) {
                ids.add(recordId(params, "recordIds", id));
            }
            if (ids.isEmpty()) {
                throw new AirtableException(params.operation() + ": 'recordId' or 'recordIds' is required");
            }
        }
        if (new LinkedHashSet<>(ids).size() != ids.size()) {
            throw new AirtableException(params.operation() + ": 'recordIds' lists a record more than once");
        }
        checkBatch(params, ids.size());
        StringBuilder query = new StringBuilder();
        for (String id : ids) {
            query.append(query.length() == 0 ? '?' : '&')
                    .append("records%5B%5D=")
                    .append(id);
        }
        String label = "delete in " + label(table);
        AirtableHttp.Response response = http.call("DELETE", tablePath(table) + query, label, null, false, deadline);
        result.put("status", response.status());
        putWriteIds(result, null);
        confirmed(params, response, label, answer -> {
            List<String> deleted = recordIds(answer, ids.size(), true);
            putWriteIds(result, deleted);
        });
    }

    private void get(Params params, Map<String, Object> result, Instant deadline) {
        String table = table(params);
        String id = recordId(params, "recordId", params.required("recordId"));
        String label = "get from " + label(table);
        AirtableHttp.Response response = http.call("GET", tablePath(table) + "/" + id, label, null, true, deadline);
        Map<String, Object> record = answerObject(params, response);
        Map<String, Object> fields = recordFields(params, record, label);
        if (!id.equals(record.get("id"))) {
            throw new AirtableException(
                    params.operation() + ": the answer of " + label + " is not the requested record");
        }
        result.put("status", response.status());
        result.put("recordId", id);
        result.put("createdTime", record.get("createdTime") instanceof String text ? text : null);
        result.put("fields", fields);
        result.put("fieldsJson", Json.write(fields));
    }

    private void list(Params params, Map<String, Object> result, Instant deadline) {
        String table = table(params);
        List<String> query = new ArrayList<>();
        String view = params.string("view");
        if (view != null) {
            query.add("view=" + encode(name(params, "view", view)));
        }
        String formula = formula(params);
        if (formula != null) {
            query.add("filterByFormula=" + encode(formula));
        }
        for (String field : params.strings("fields")) {
            fieldName(params, "fields", field);
            query.add("fields%5B%5D=" + encode(field));
        }
        String sortField = params.string("sortField");
        String direction = params.string("sortDirection");
        if (sortField != null) {
            fieldName(params, "sortField", sortField);
            String dir = direction == null ? "asc" : direction.toLowerCase(Locale.ROOT);
            if (!dir.equals("asc") && !dir.equals("desc")) {
                throw new AirtableException(params.operation() + ": 'sortDirection' must be asc or desc");
            }
            query.add("sort%5B0%5D%5Bfield%5D=" + encode(sortField));
            query.add("sort%5B0%5D%5Bdirection%5D=" + dir);
        } else if (direction != null) {
            throw new AirtableException(params.operation() + ": 'sortDirection' needs 'sortField'");
        }
        int maxRecords = params.integer(
                "maxRecords", Math.min(DEFAULT_MAX_RECORDS, config.getMaxListRecords()), 1, config.getMaxListRecords());
        List<Map<String, Object>> records = new ArrayList<>();
        boolean truncated = false;
        int status;
        String offset = null;
        int page = 0;
        long resultBytes = 0;
        while (true) {
            page++;
            List<String> pageQuery = new ArrayList<>(query);
            pageQuery.add("pageSize=" + Math.min(LIST_PAGE, maxRecords - records.size()));
            if (offset != null) {
                pageQuery.add("offset=" + encode(offset));
            }
            String path = tablePath(table) + "?" + String.join("&", pageQuery);
            if (config.getBaseUrl().length() + path.length() > MAX_URL_LENGTH) {
                throw new AirtableException(params.operation() + ": the request URL would be "
                        + (config.getBaseUrl().length() + path.length()) + " characters long; Airtable accepts fewer"
                        + " than 16000: shorten 'filterByFormula', 'match' or 'fields'");
            }
            String label = "list " + label(table) + " (page " + page + ")";
            AirtableHttp.Response response = http.call("GET", path, label, null, true, deadline);
            status = response.status();
            resultBytes += response.body().length;
            if (resultBytes > config.getMaxResultBytes()) {
                // every page is kept until the end and stored as one variable: bound the whole result
                throw new AirtableException(params.operation() + ": the list answers add up to more than "
                        + config.getMaxResultBytes() + " bytes (max-result-bytes) at page " + page
                        + "; narrow the list ('fields', 'filterByFormula', 'match', 'maxRecords') or raise"
                        + " max-result-bytes");
            }
            Map<String, Object> answer = answerObject(params, response);
            if (!(answer.get("records") instanceof List<?> pageRecords)) {
                throw new AirtableException(params.operation() + ": the list answer has no 'records' array");
            }
            String next = nextOffset(params, answer);
            if (pageRecords.isEmpty() && next != null) {
                // would page on without progress until max-call-duration
                throw new AirtableException(params.operation() + ": the list answer has an empty page with an"
                        + " offset (page " + page + ")");
            }
            for (Object entry : pageRecords) {
                if (!(entry instanceof Map<?, ?> map)) {
                    throw new AirtableException(
                            params.operation() + ": the list answer has a record that is not an object");
                }
                Map<String, Object> record = castMap(map);
                if (!(record.get("id") instanceof String id)
                        || !RECORD_ID.matcher(id).matches()) {
                    throw new AirtableException(
                            params.operation() + ": the list answer has a record without a" + " record id");
                }
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("id", id);
                out.put("createdTime", record.get("createdTime"));
                out.put("fields", recordFields(params, record, label));
                records.add(out);
            }
            if (records.size() > maxRecords) {
                throw new AirtableException(
                        params.operation() + ": Airtable answered more records than the" + " requested pageSize");
            }
            if (next == null) {
                break;
            }
            if (records.size() >= maxRecords) {
                truncated = true;
                break;
            }
            offset = next;
        }
        result.put("status", status);
        result.put("records", records);
        result.put("recordsJson", Json.write(records));
        result.put("recordCount", records.size());
        result.put("truncated", truncated);
    }

    // --- helpers ----------------------------------------------------------------------------

    /**
     * Reads the answer of a confirmed change. Airtable has applied the change once it answered 2xx: an
     * answer that cannot be read must not fail the job, because the job retry would repeat the change
     * (ERR-9). The result values the reader would have filled stay {@code null}; the failure is logged.
     */
    private void confirmed(
            Params params, AirtableHttp.Response response, String label, Consumer<Map<String, Object>> reader) {
        try {
            reader.accept(response.json());
        } catch (AirtableException e) {
            LOG.warn(
                    "{}: Airtable {} (account '{}') confirmed the change with HTTP {}, but its answer cannot be"
                            + " read: {}; the result values recordId, recordIds, recordIdsJson, recordCount and,"
                            + " for upsert, created, createdRecordIds and updatedRecordIds stay null",
                    params.operation(),
                    label,
                    name,
                    response.status(),
                    e.getMessage());
        }
    }

    /** {@code recordId}, {@code recordIds}, {@code recordIdsJson} and {@code recordCount} of a write. */
    private static void putWriteIds(Map<String, Object> result, List<String> ids) {
        result.put("recordId", ids != null && ids.size() == 1 ? ids.get(0) : null);
        result.put("recordIds", ids);
        result.put("recordIdsJson", ids == null ? null : Json.write(ids));
        result.put("recordCount", ids == null ? null : ids.size());
    }

    private static void putUpsertIds(
            Map<String, Object> result, List<String> created, List<String> updated, int count) {
        result.put("created", created != null && count == 1 ? created.size() == 1 : null);
        result.put("createdRecordIds", created);
        result.put("createdRecordIdsJson", created == null ? null : Json.write(created));
        result.put("updatedRecordIds", updated);
        result.put("updatedRecordIdsJson", updated == null ? null : Json.write(updated));
    }

    /**
     * The ids of the {@code records} of a write answer, in order; fails (to be logged by {@link
     * #confirmed}) when the answer does not describe exactly {@code expected} records.
     */
    private static List<String> recordIds(Map<String, Object> answer, int expected, boolean deleted) {
        if (!(answer.get("records") instanceof List<?> records) || records.size() != expected) {
            throw new AirtableException("the answer does not hold " + expected + " records");
        }
        List<String> ids = new ArrayList<>();
        for (Object entry : records) {
            if (!(entry instanceof Map<?, ?> record)
                    || !(record.get("id") instanceof String id)
                    || !RECORD_ID.matcher(id).matches()) {
                throw new AirtableException("the answer has a record without a record id");
            }
            if (deleted && !Boolean.TRUE.equals(record.get("deleted"))) {
                throw new AirtableException("the answer has a record without 'deleted': true");
            }
            ids.add(id);
        }
        return ids;
    }

    private static List<String> idList(Map<String, Object> answer, String key) {
        if (!(answer.get(key) instanceof List<?> entries)) {
            throw new AirtableException("the upsert answer has no '" + key + "' array");
        }
        List<String> ids = new ArrayList<>();
        for (Object entry : entries) {
            if (!(entry instanceof String id) || !RECORD_ID.matcher(id).matches()) {
                throw new AirtableException("the upsert answer has an entry of '" + key + "' that is not a record id");
            }
            ids.add(id);
        }
        return ids;
    }

    /**
     * The field maps of {@code create} and {@code upsert}: {@code fields} for one record, or {@code
     * records} (a list of field maps) for up to {@value #MAX_BATCH}.
     */
    private static List<Map<String, Object>> fieldMaps(Params params) {
        List<Map<String, Object>> maps = new ArrayList<>();
        if (params.raw("fields") != null) {
            if (params.raw("records") != null) {
                throw new AirtableException(params.operation() + ": give either 'fields' or 'records', not both");
            }
            maps.add(fields(params));
        } else {
            for (Map<String, Object> entry : objects(params, "records")) {
                maps.add(fieldMap(params, "records", entry));
            }
            if (maps.isEmpty()) {
                throw new AirtableException(
                        params.operation() + ": 'fields' (one record) or 'records' (a list of field maps) is required");
            }
        }
        checkBatch(params, maps.size());
        return maps;
    }

    private static void checkBatch(Params params, int size) {
        if (size > MAX_BATCH) {
            throw new AirtableException(params.operation() + ": Airtable accepts at most " + MAX_BATCH
                    + " records per request, got " + size + "; split the records, for example with a"
                    + " multi-instance task");
        }
    }

    /** The {@code fields} values: a non-empty map of field names to cell values. */
    private static Map<String, Object> fields(Params params) {
        Map<String, Object> fields = params.map("fields");
        if (fields == null || fields.isEmpty()) {
            throw new AirtableException(params.operation() + ": parameter 'fields' is required: a map or JSON"
                    + " object of field names to cell values");
        }
        return fieldMap(params, "fields", fields);
    }

    private static Map<String, Object> fieldMap(Params params, String parameter, Object value) {
        if (!(value instanceof Map<?, ?> map) || map.isEmpty()) {
            throw new AirtableException(params.operation() + ": every record of '" + parameter
                    + "' needs a non-empty map of field names to cell values");
        }
        Map<String, Object> fields = new LinkedHashMap<>();
        map.forEach((key, cell) -> {
            if (!(key instanceof String field)) {
                throw new AirtableException(params.operation() + ": '" + parameter + "' must have text field names");
            }
            fields.put(fieldName(params, parameter, field), cell);
        });
        return fields;
    }

    /** A list of maps given as a list or as a JSON array text; absent gives an empty list. */
    private static List<Map<String, Object>> objects(Params params, String parameter) {
        Object raw = params.raw(parameter);
        List<?> entries;
        if (raw == null) {
            return new ArrayList<>();
        } else if (raw instanceof List<?> list) {
            entries = list;
        } else if (raw instanceof String text && !text.isBlank()) {
            Object parsed;
            try {
                parsed = Json.read(text.trim());
            } catch (AirtableException e) {
                // the parser's message can quote the text: keep it out
                throw new AirtableException(
                        params.operation() + ": parameter '" + parameter + "' is not a valid JSON array");
            }
            if (!(parsed instanceof List<?> list)) {
                throw new AirtableException(params.operation() + ": parameter '" + parameter + "' is not a JSON array");
            }
            entries = list;
        } else {
            throw new AirtableException(params.operation() + ": parameter '" + parameter
                    + "' must be a list of maps or a JSON array text, was " + Params.typeName(raw));
        }
        List<Map<String, Object>> maps = new ArrayList<>();
        for (Object entry : entries) {
            if (!(entry instanceof Map<?, ?> map)) {
                throw new AirtableException(params.operation() + ": every entry of '" + parameter + "' must be a map");
            }
            Map<String, Object> copy = new LinkedHashMap<>();
            map.forEach((key, value) -> {
                if (!(key instanceof String text)) {
                    throw new AirtableException(
                            params.operation() + ": every entry of '" + parameter + "' must have text keys");
                }
                copy.put(text, value);
            });
            maps.add(copy);
        }
        return maps;
    }

    /**
     * The formula of {@code list}: {@code filterByFormula} as written by the modeller, combined with AND
     * with one equality test per entry of {@code match}. The {@code match} values are written as formula
     * literals (text quoted and escaped, numbers, booleans as {@code TRUE()}/{@code FALSE()}), so a value
     * from a process variable cannot change the formula.
     */
    static String formula(Params params) {
        List<String> terms = new ArrayList<>();
        String formula = params.string("filterByFormula");
        if (formula != null) {
            terms.add(formula);
        }
        Map<String, Object> match = params.map("match");
        if (match != null) {
            for (Map.Entry<String, Object> entry : match.entrySet()) {
                String field = fieldName(params, "match", entry.getKey());
                if (field.indexOf('}') >= 0) {
                    throw new AirtableException(params.operation()
                            + ": a 'match' field name must not contain '}'; use 'filterByFormula' for it");
                }
                terms.add("{" + field + "}=" + literal(params, field, entry.getValue()));
            }
        }
        if (terms.isEmpty()) {
            return null;
        }
        return terms.size() == 1 ? terms.get(0) : "AND(" + String.join(",", terms) + ")";
    }

    /**
     * A value as an Airtable formula literal. Text is written in double quotes, a {@code "} in it as
     * {@code \"}: the escape the formula field reference documents ("To concatenate double quotation
     * marks, you need to use a backslash (\) as an escape character",
     * https://support.airtable.com/docs/formula-field-reference). The reference documents no escape for
     * a backslash itself or for line breaks, so text with a backslash or a control character is refused
     * rather than guessed at; so is empty or blank text, which would match every record whose field is
     * empty. Messages name the field (from the model), never the value (process data).
     */
    static String literal(Params params, String field, Object value) {
        if (value instanceof CharSequence text) {
            if (text.toString().isBlank()) {
                throw new AirtableException(params.operation() + ": the 'match' value for the field '" + field
                        + "' is empty or blank, which would match every record whose field is empty; use"
                        + " 'filterByFormula' (for example {Field}=BLANK()) if that is meant");
            }
            StringBuilder out = new StringBuilder("\"");
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (c == '"') {
                    out.append("\\\"");
                } else if (c == '\\') {
                    throw new AirtableException(params.operation() + ": the 'match' value for the field '" + field
                            + "' contains a backslash, for which Airtable's formula reference documents no escape");
                } else if (c < 0x20 || c == 0x7F) {
                    throw new AirtableException(params.operation() + ": the 'match' value for the field '" + field
                            + "' contains a control character (a line break, a tab or similar)");
                } else {
                    out.append(c);
                }
            }
            return out.append('"').toString();
        }
        if (value instanceof Boolean flag) {
            return flag ? "TRUE()" : "FALSE()";
        }
        if (value instanceof Double d && (d.isNaN() || d.isInfinite())
                || value instanceof Float f && (f.isNaN() || f.isInfinite())) {
            throw new AirtableException(params.operation() + ": a 'match' value is not a finite number");
        }
        if (value instanceof BigDecimal decimal) {
            return Json.plain(decimal);
        }
        if (value instanceof Number) {
            // plain decimals: Double.toString writes 1.0E10, which is not how a formula writes a number
            try {
                return Json.plain(new BigDecimal(value.toString()));
            } catch (NumberFormatException e) {
                throw new AirtableException(
                        params.operation() + ": the 'match' value for the field '" + field + "' is a "
                                + Params.typeName(value) + " that cannot be written as a decimal number",
                        e);
            }
        }
        throw new AirtableException(params.operation() + ": a 'match' value must be a text, number or boolean, was "
                + Params.typeName(value));
    }

    private String tablePath(String table) {
        return "/v0/" + config.getBaseId() + "/" + segment(table);
    }

    /** The table for messages and logs: an id as it is, a name only by its length (names can be business data). */
    private static String label(String table) {
        return table.matches("tbl[A-Za-z0-9]{14}") ? "table " + table : "the given table";
    }

    private static String table(Params params) {
        return name(params, "table", params.required("table"));
    }

    private static String fieldName(Params params, String parameter, String value) {
        return name(params, parameter, value);
    }

    /** A table, view or field name or id: non-blank text of at most 255 characters without control characters. */
    private static String name(Params params, String parameter, String value) {
        if (value.isBlank() || value.length() > 255 || value.chars().anyMatch(c -> c < 0x20 || c == 0x7F)) {
            throw new AirtableException(params.operation() + ": '" + parameter
                    + "' must hold table, view or field names or ids: 1 to 255 characters without control"
                    + " characters");
        }
        return value;
    }

    private static String recordId(Params params, String parameter, String value) {
        if (!RECORD_ID.matcher(value).matches()) {
            throw new AirtableException(params.operation() + ": '" + parameter
                    + "' is not an Airtable record id ('rec' followed by 14 letters or digits)");
        }
        return value;
    }

    private static String nextOffset(Params params, Map<String, Object> answer) {
        Object offset = answer.get("offset");
        if (offset == null) {
            return null;
        }
        if (!(offset instanceof String text) || !OFFSET.matcher(text).matches()) {
            throw new AirtableException(params.operation() + ": the list answer has an offset that is not valid");
        }
        return text;
    }

    /** The {@code fields} object of a record; Airtable leaves out empty cells, so an empty object is valid. */
    private static Map<String, Object> recordFields(Params params, Map<String, Object> record, String label) {
        if (!(record.get("fields") instanceof Map<?, ?> fields)) {
            throw new AirtableException(params.operation() + ": a record of " + label + " has no 'fields' object");
        }
        return castMap(fields);
    }

    private static Map<String, Object> answerObject(Params params, AirtableHttp.Response response) {
        try {
            return response.json();
        } catch (AirtableException e) {
            throw new AirtableException(params.operation() + ": Airtable answered HTTP " + response.status()
                    + " with a body that is not a JSON object");
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Map<?, ?> map) {
        return (Map<String, Object>) map;
    }

    private static String encode(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8).replace("+", "%20");
    }

    /**
     * Percent-encodes a table name or id as one path segment: everything but the unreserved characters
     * of RFC 3986, so a {@code /} or {@code ?} in the name cannot change the resource.
     */
    static String segment(String text) {
        if (text.equals(".") || text.equals("..")) {
            // kept by the encoding and normalised away as a path step (RFC 3986 section 5.2.4)
            throw new AirtableException("a table name must not be '.' or '..'");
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
