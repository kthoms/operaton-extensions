/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.notion;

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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One configured Notion workspace: runs the operations of the connector and the delegate against the
 * Notion API ({@code /v1/pages}, {@code /v1/databases/<id>/query}, {@code /v1/blocks/<id>/children}).
 * Parameters come in as a map, results go out as a map; both are documented in the README.
 *
 * <p>Thread-safe: the operations are stateless and the HTTP layer is thread-safe.
 */
public final class NotionClient {

    private static final Logger LOG = LoggerFactory.getLogger(NotionClient.class);

    /** Default of the {@code maxRecords} of {@code queryDatabase}. */
    public static final int DEFAULT_MAX_RECORDS = 100;

    /** The most blocks one request may carry (Notion's limit). */
    static final int MAX_BLOCKS = 100;

    /** The largest request body, in bytes (Notion's limit of 500 KB per payload). */
    static final int MAX_PAYLOAD_BYTES = 500 * 1024;

    /**
     * The most bytes of answers one {@code queryDatabase} reads over all its pages. Pages are held as maps
     * and once more as JSON text, so a query needs a small multiple of this in heap; see the README.
     */
    static final long MAX_QUERY_BYTES = 32L * 1024 * 1024;

    /** The error codes {@code bpmnErrorCodes} may list: the business outcomes of a call. */
    static final Set<String> BPMN_ERROR_CODES =
            Set.of("VALIDATION_ERROR", "OBJECT_NOT_FOUND", "RESTRICTED_RESOURCE", "CONFLICT_ERROR");

    private static final int READS = -1;
    private static final int UUID_LENGTH = 36;
    /**
     * The length assumed for the page {@code url} of a write result. Notion documents the field but no
     * maximum; a page URL is the host and the page id, usually with a slug of the title.
     */
    static final int PAGE_RESULT_LENGTH = 512;

    private static final Pattern ID = Pattern.compile(
            "[0-9a-fA-F]{32}|[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final Pattern PROPERTY_NAME = Pattern.compile("[^\\p{Cntrl}]{1,200}");
    private static final Set<String> COMMON = Set.of("operation", "workspace", "bpmnErrorCodes");
    private static final Set<String> DEDUPLICABLE =
            Set.of("title", "rich_text", "number", "select", "status", "url", "email", "phone_number", "checkbox");

    /** The operations. {@code writeResultLength} tells whether the call changes Notion. */
    enum Operation {
        CREATE_PAGE(
                PAGE_RESULT_LENGTH,
                "createPage",
                "databaseId",
                "properties",
                "propertyTypes",
                "text",
                "children",
                "dedupeBy"),
        UPDATE_PAGE(PAGE_RESULT_LENGTH, "updatePage", "pageId", "properties", "propertyTypes", "archived"),
        GET_PAGE(READS, "getPage", "pageId", "fields"),
        QUERY_DATABASE(READS, "queryDatabase", "databaseId", "filter", "sorts", "fields", "maxRecords"),
        // the result of an append echoes the id of the last appended block (a UUID) and the operation name
        APPEND_BLOCKS(UUID_LENGTH, "appendBlocks", "blockId", "text", "children");

        private final String id;
        private final int writeResultLength;
        private final Set<String> parameters;

        Operation(int writeResultLength, String id, String... parameters) {
            this.id = id;
            this.writeResultLength = writeResultLength;
            this.parameters =
                    Stream.concat(COMMON.stream(), Stream.of(parameters)).collect(Collectors.toUnmodifiableSet());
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
            throw new NotionException("Unknown Notion operation; valid operations: " + ids);
        }
    }

    private final String name;
    private final NotionWorkspaceConfig config;
    private final NotionHttp http;
    private final Clock clock;

    NotionClient(String name, NotionWorkspaceConfig config, Sleeper sleeper, Clock clock) {
        this.name = name;
        this.config = config;
        this.clock = clock;
        this.http = new NotionHttp(name, config, sleeper, clock);
    }

    /** The workspace's {@code string-variable-limit}: the longest text the delegate stores as a string variable. */
    public int stringVariableLimit() {
        return config.getStringVariableLimit();
    }

    /**
     * Resolves the operation the way {@link #execute} does and tells how long a result text of a changing
     * operation can be.
     *
     * @return {@code 0} when the operation does not change Notion, else the length of the longest text its
     *     result holds that the caller cannot bound (a page URL is assumed to fit {@value #PAGE_RESULT_LENGTH})
     * @throws NotionException when the operation is missing or unknown, as {@link #execute} does
     */
    public static int writeResultLength(Map<String, Object> parameters) {
        return Operation.byId(new Params(parameters, "notion").required("operation"))
                .writeResultLength();
    }

    /** The configured name of the workspace. */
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
     * @throws NotionException for invalid parameters, configuration or transport problems
     * @throws NotionApiException when Notion answers with an error status
     * @throws BpmnError when the failure's code is listed in {@code bpmnErrorCodes}
     */
    public Map<String, Object> execute(Map<String, Object> parameters, boolean strict) {
        Params first = new Params(parameters, "notion");
        Operation operation = Operation.byId(first.required("operation"));
        Params params = new Params(parameters, "notion " + operation.id);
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
                case CREATE_PAGE -> createPage(params, result, deadline);
                case UPDATE_PAGE -> updatePage(params, result, deadline);
                case GET_PAGE -> getPage(params, result, deadline);
                case QUERY_DATABASE -> queryDatabase(params, result, deadline);
                case APPEND_BLOCKS -> appendBlocks(params, result, deadline);
            }
            return result;
        } catch (NotionApiException e) {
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
                throw new NotionException(
                        params.operation() + ": 'bpmnErrorCodes' may list only " + new TreeSet<>(BPMN_ERROR_CODES)
                                + ": authentication, rate limiting, malformed requests and server errors are"
                                + " technical failures that become incidents");
            }
            codes.add(code);
        }
        return codes;
    }

    // --- operations -------------------------------------------------------------------------

    private void createPage(Params params, Map<String, Object> result, Instant deadline) {
        String databaseId = id(params, "databaseId");
        Map<String, Object> properties = properties(params, true);
        List<Object> children = children(params);
        String dedupeBy = params.string("dedupeBy");
        if (dedupeBy != null) {
            Map<String, Object> existing = findExisting(params, databaseId, dedupeBy, deadline);
            if (existing != null) {
                LOG.info("notion createPage: a page with the same '{}' exists already; not creating another", dedupeBy);
                putPage(params, 200, existing, result);
                result.put("created", false);
                return;
            }
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("parent", Map.of("database_id", databaseId));
        body.put("properties", properties);
        if (!children.isEmpty()) {
            body.put("children", children);
        }
        NotionHttp.Response response = http.call(
                "POST", "/v1/pages", "createPage in database " + databaseId, payload(params, body), false, deadline);
        putPage(params, response.status(), answer(params, response), result);
        result.put("created", true);
    }

    /**
     * The page of the database whose {@code dedupeBy} property equals the value given for it in
     * {@code properties}, or {@code null}: the check that makes a repeated {@code createPage} (a job retry
     * after the page was created but the task failed) find its own page instead of making a second one.
     */
    private Map<String, Object> findExisting(Params params, String databaseId, String property, Instant deadline) {
        Map<String, Object> plain = params.map("properties");
        Map<String, Object> types = params.map("propertyTypes");
        Object type = types == null ? null : types.get(property);
        if (plain == null || !plain.containsKey(property) || !(type instanceof String typeName)) {
            throw new NotionException(params.operation() + ": 'dedupeBy' names property '" + property
                    + "', which needs a plain value in 'properties' and its type in 'propertyTypes'");
        }
        if (!DEDUPLICABLE.contains(typeName)) {
            throw new NotionException(params.operation() + ": 'dedupeBy' cannot use the type '" + typeName
                    + "'; supported: " + new TreeSet<>(DEDUPLICABLE));
        }
        Object value = plain.get(property);
        if (value == null || value instanceof Map || value instanceof Iterable) {
            throw new NotionException(
                    params.operation() + ": 'dedupeBy' needs a single non-null value for property '" + property + "'");
        }
        Object compared = "number".equals(typeName)
                ? PropertyValues.toNotion(params.operation(), property, typeName, value)
                        .get("number")
                : "checkbox".equals(typeName)
                        ? PropertyValues.toNotion(params.operation(), property, typeName, value)
                                .get("checkbox")
                        : value.toString();
        Map<String, Object> filter = new LinkedHashMap<>();
        filter.put("property", property);
        filter.put(typeName, Map.of("equals", compared));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("filter", filter);
        body.put("page_size", 1);
        NotionHttp.Response response = http.call(
                "POST",
                "/v1/databases/" + databaseId + "/query",
                "query database " + databaseId + " for an existing page",
                payload(params, body),
                true,
                deadline);
        List<?> results = list(params, response, "results");
        if (results.isEmpty()) {
            return null;
        }
        if (!(results.get(0) instanceof Map<?, ?> page)) {
            throw new NotionException(params.operation() + ": the query answer has a result that is not an object");
        }
        return castMap(page);
    }

    private void updatePage(Params params, Map<String, Object> result, Instant deadline) {
        String pageId = id(params, "pageId");
        Map<String, Object> body = new LinkedHashMap<>();
        Map<String, Object> properties = properties(params, false);
        if (!properties.isEmpty()) {
            body.put("properties", properties);
        }
        Object archived = params.raw("archived");
        if (archived != null && !archived.toString().isBlank()) {
            body.put("archived", bool(params, "archived", archived));
        }
        if (body.isEmpty()) {
            throw new NotionException(params.operation() + ": give 'properties' and/or 'archived': nothing to update");
        }
        // setting values is idempotent in effect, unlike creating a page or appending blocks
        NotionHttp.Response response = http.call(
                "PATCH", "/v1/pages/" + pageId, "updatePage " + pageId, payload(params, body), true, deadline);
        putPage(params, response.status(), answer(params, response), result);
    }

    private void getPage(Params params, Map<String, Object> result, Instant deadline) {
        String pageId = id(params, "pageId");
        List<String> fields = fields(params);
        NotionHttp.Response response =
                http.call("GET", "/v1/pages/" + pageId, "getPage " + pageId, null, true, deadline);
        Map<String, Object> page = answer(params, response);
        putPage(params, response.status(), page, result);
        result.put("page", page);
        result.put("pageJson", Json.write(page));
        if (!fields.isEmpty()) {
            Map<String, Object> row = row(params, page, fields);
            result.put("row", row);
            result.put("rowJson", Json.write(row));
        }
    }

    private void queryDatabase(Params params, Map<String, Object> result, Instant deadline) {
        String databaseId = id(params, "databaseId");
        Map<String, Object> filter = params.map("filter");
        List<Map<String, Object>> sorts = params.objects("sorts");
        List<String> fields = fields(params);
        int maxRecords = params.integer(
                "maxRecords",
                Math.min(DEFAULT_MAX_RECORDS, config.getMaxQueryRecords()),
                1,
                config.getMaxQueryRecords());
        List<Map<String, Object>> pages = new ArrayList<>();
        boolean truncated = false;
        int status;
        int requests = 0;
        long bytes = 0;
        String cursor = null;
        while (true) {
            requests++;
            // one more than still needed, so that a surplus result tells the result is cut
            int size = Math.min(config.getPageSize(), maxRecords - pages.size() + 1);
            Map<String, Object> body = new LinkedHashMap<>();
            if (filter != null) {
                body.put("filter", filter);
            }
            if (sorts != null) {
                body.put("sorts", sorts);
            }
            if (cursor != null) {
                body.put("start_cursor", cursor);
            }
            body.put("page_size", Math.min(size, NotionWorkspaceConfig.MAX_PAGE_SIZE));
            NotionHttp.Response response = http.call(
                    "POST",
                    "/v1/databases/" + databaseId + "/query",
                    "queryDatabase " + databaseId + " (request " + requests + ")",
                    payload(params, body),
                    true,
                    deadline);
            status = response.status();
            bytes += response.body().length;
            if (bytes > MAX_QUERY_BYTES) {
                throw new NotionException(params.operation() + ": the answers of the query are larger than "
                        + MAX_QUERY_BYTES + " bytes; add a filter or lower 'maxRecords'");
            }
            Map<String, Object> answer = answer(params, response);
            List<?> results = list(params, answer, response, "results");
            for (Object entry : results) {
                if (!(entry instanceof Map<?, ?> map)) {
                    throw new NotionException(
                            params.operation() + ": the query answer has a result that is not an object");
                }
                if (pages.size() == maxRecords) {
                    truncated = true;
                    break;
                }
                pages.add(castMap(map));
            }
            if (truncated || !Boolean.TRUE.equals(answer.get("has_more"))) {
                result.put("status", status);
                break;
            }
            if (pages.size() >= maxRecords) {
                truncated = true;
                result.put("status", status);
                break;
            }
            if (!(answer.get("next_cursor") instanceof String next) || next.isBlank()) {
                throw new NotionException(params.operation() + ": Notion says has_more but sent no next_cursor; the"
                        + " result would be incomplete");
            }
            cursor = next;
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        if (!fields.isEmpty()) {
            for (Map<String, Object> page : pages) {
                rows.add(row(params, page, fields));
            }
        }
        result.put("results", pages);
        result.put("resultsJson", Json.write(pages));
        result.put("resultCount", pages.size());
        result.put("truncated", truncated);
        if (!fields.isEmpty()) {
            result.put("rows", rows);
            result.put("rowsJson", Json.write(rows));
        }
    }

    private void appendBlocks(Params params, Map<String, Object> result, Instant deadline) {
        String blockId = id(params, "blockId");
        List<Object> children = children(params);
        if (children.isEmpty()) {
            throw new NotionException(params.operation() + ": give 'text' and/or 'children': nothing to append");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("children", children);
        // appending is not idempotent: a repeat after a lost answer would append the blocks twice
        NotionHttp.Response response = http.call(
                "PATCH",
                "/v1/blocks/" + blockId + "/children",
                "appendBlocks to " + blockId,
                payload(params, body),
                false,
                deadline);
        List<?> results = list(params, response, "results");
        if (results.isEmpty()
                || !(results.get(results.size() - 1) instanceof Map<?, ?> last)
                || !(last.get("id") instanceof String lastId)) {
            throw new NotionException(params.operation() + ": Notion answered HTTP " + response.status()
                    + " without the appended blocks");
        }
        result.put("status", response.status());
        result.put("blockCount", children.size());
        result.put("lastBlockId", lastId);
    }

    // --- helpers ----------------------------------------------------------------------------

    private static void putPage(Params params, int status, Map<String, Object> page, Map<String, Object> result) {
        if (!(page.get("id") instanceof String pageId) || !ID.matcher(pageId).matches()) {
            throw new NotionException(params.operation() + ": the answer has no page id");
        }
        result.put("status", status);
        result.put("pageId", pageId);
        if (page.get("url") instanceof String url) {
            result.put("url", url);
        }
        result.put("archived", Boolean.TRUE.equals(page.get("archived")));
    }

    private static Map<String, Object> row(Params params, Map<String, Object> page, List<String> fields) {
        Object properties = page.get("properties");
        if (!(properties instanceof Map<?, ?> byName)) {
            throw new NotionException(params.operation() + ": the answer's page has no properties");
        }
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", page.get("id"));
        row.put("url", page.get("url"));
        for (String field : fields) {
            if (!byName.containsKey(field)) {
                throw new NotionException(
                        params.operation() + ": the page has no property '" + field + "' (named in 'fields')");
            }
            row.put(field, PropertyValues.fromNotion(params.operation(), field, byName.get(field)));
        }
        return row;
    }

    private static List<String> fields(Params params) {
        List<String> fields = params.strings("fields");
        for (String field : fields) {
            checkPropertyName(params, "fields", field);
        }
        return fields;
    }

    /**
     * The {@code properties} of a write: values that are maps are Notion property value objects and sent
     * as they are, other values are converted with the type {@code propertyTypes} names for them.
     */
    private static Map<String, Object> properties(Params params, boolean required) {
        Map<String, Object> given = params.map("properties");
        if (given == null || given.isEmpty()) {
            if (required) {
                throw new NotionException(params.operation() + ": parameter 'properties' is required: a map of"
                        + " property names to values");
            }
            return Map.of();
        }
        Map<String, Object> types = params.map("propertyTypes");
        if (types != null) {
            for (String property : types.keySet()) {
                if (!given.containsKey(property)) {
                    throw new NotionException(params.operation() + ": 'propertyTypes' names a property that"
                            + " 'properties' does not have");
                }
            }
        }
        Map<String, Object> converted = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : given.entrySet()) {
            String property = entry.getKey();
            checkPropertyName(params, "properties", property);
            Object value = entry.getValue();
            if (value instanceof Map) {
                converted.put(property, value);
                continue;
            }
            Object type = types == null ? null : types.get(property);
            if (!(type instanceof String typeName) || typeName.isBlank()) {
                throw new NotionException(params.operation() + ": property '" + property
                        + "' has a plain value: name its Notion type in 'propertyTypes' (one of "
                        + new TreeSet<>(PropertyValues.WRITABLE) + ") or pass a Notion property value object");
            }
            converted.put(property, PropertyValues.toNotion(params.operation(), property, typeName.trim(), value));
        }
        return converted;
    }

    /** The blocks of {@code text} (one paragraph) and {@code children} (block objects, as they are). */
    private static List<Object> children(Params params) {
        List<Object> blocks = new ArrayList<>();
        String text = params.string("text");
        if (text != null) {
            Map<String, Object> paragraph = new LinkedHashMap<>();
            paragraph.put("rich_text", PropertyValues.richText(params.operation(), "'text'", text));
            Map<String, Object> block = new LinkedHashMap<>();
            block.put("object", "block");
            block.put("type", "paragraph");
            block.put("paragraph", paragraph);
            blocks.add(block);
        }
        List<Map<String, Object>> given = params.objects("children");
        if (given != null) {
            blocks.addAll(given);
        }
        if (blocks.size() > MAX_BLOCKS) {
            throw new NotionException(params.operation() + ": " + blocks.size() + " blocks, but Notion accepts at"
                    + " most " + MAX_BLOCKS + " in one request");
        }
        return blocks;
    }

    private static String payload(Params params, Map<String, Object> body) {
        String json = Json.write(body);
        if (json.getBytes(StandardCharsets.UTF_8).length > MAX_PAYLOAD_BYTES) {
            throw new NotionException(params.operation() + ": the request body is larger than " + MAX_PAYLOAD_BYTES
                    + " bytes, the most Notion accepts; send less data");
        }
        return json;
    }

    private static boolean bool(Params params, String parameter, Object value) {
        if (value instanceof Boolean flag) {
            return flag;
        }
        String text = value.toString().trim();
        if (text.equalsIgnoreCase("true")) {
            return true;
        }
        if (text.equalsIgnoreCase("false")) {
            return false;
        }
        throw new NotionException(params.operation() + ": parameter '" + parameter + "' must be true or false");
    }

    private static Map<String, Object> answer(Params params, NotionHttp.Response response) {
        try {
            return response.json();
        } catch (NotionException e) {
            throw new NotionException(params.operation() + ": Notion answered HTTP " + response.status()
                    + " with a body that is not a JSON object");
        }
    }

    private static List<?> list(Params params, NotionHttp.Response response, String key) {
        return list(params, answer(params, response), response, key);
    }

    private static List<?> list(Params params, Map<String, Object> answer, NotionHttp.Response response, String key) {
        if (!(answer.get(key) instanceof List<?> list)) {
            throw new NotionException(params.operation() + ": Notion answered HTTP " + response.status()
                    + " without a '" + key + "' array");
        }
        return list;
    }

    private static String id(Params params, String parameter) {
        String value = params.required(parameter);
        if (!ID.matcher(value).matches()) {
            throw new NotionException(
                    params.operation() + ": '" + parameter + "' is not a Notion id (a UUID, with or without dashes)");
        }
        return value;
    }

    private static void checkPropertyName(Params params, String parameter, String value) {
        if (!PROPERTY_NAME.matcher(value).matches()) {
            throw new NotionException(params.operation() + ": '" + parameter
                    + "' must hold property names of 1 to 200 characters without control characters");
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Map<?, ?> map) {
        return (Map<String, Object>) map;
    }
}
