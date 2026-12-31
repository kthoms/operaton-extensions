/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.shopify;

import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.operaton.bpm.engine.delegate.BpmnError;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One configured Shopify shop: runs the operations of the connector and the delegates against the Admin
 * GraphQL API ({@code POST /admin/api/<api-version>/graphql.json}) and verifies webhook signatures with the
 * app's secret. Parameters come in as a map, results go out as a map; both are documented in the README.
 * Every GraphQL document is a constant: parameter values only travel as GraphQL variables.
 *
 * <p>Thread-safe: the operations are stateless.
 */
public final class ShopifyClient {

    private static final Logger LOG = LoggerFactory.getLogger(ShopifyClient.class);

    /** Default {@code maxRecords} of {@code searchOrders}, bounded by the shop's {@code max-search-records}. */
    public static final int DEFAULT_MAX_RECORDS = 50;

    /** Shopify's largest page ({@code first}) of a connection. */
    static final int PAGE = 250;

    /** A tag is at most 255 characters long (Shopify's limit). */
    static final int MAX_TAG_LENGTH = 255;

    /** At most this many tags per {@code addTags} or {@code removeTags} call. */
    static final int MAX_TAGS = 250;

    /** The largest webhook body {@code verifyWebhook} accepts. */
    static final int MAX_WEBHOOK_BYTES = 10 * 1024 * 1024;

    private static final int READS = -1;

    /**
     * The longest text the result of a changing operation holds: a global id (validated as at most 100
     * characters), a {@code createdAt} timestamp or a fulfillment status.
     */
    static final int LONGEST_WRITE_TEXT = 100;

    /** Codes that are never a business outcome; refused in {@code bpmnErrorCodes}. */
    static final Set<String> TECHNICAL_CODES = Set.of(
            "THROTTLED",
            "ACCESS_DENIED",
            "SHOP_INACTIVE",
            "INTERNAL_SERVER_ERROR",
            "MAX_COST_EXCEEDED",
            "GRAPHQL_ERROR");

    private static final Pattern GID = Pattern.compile("gid://shopify/[A-Za-z]{1,40}/[0-9]{1,20}");
    private static final Pattern NUMERIC_ID = Pattern.compile("[0-9]{1,20}");
    private static final Pattern ERROR_CODE = Pattern.compile("[A-Z][A-Z0-9_]{0,79}");
    private static final Pattern HTTP_CODE = Pattern.compile("HTTP_[0-9]{3}");
    private static final Pattern ENUM = Pattern.compile("[A-Z][A-Z0-9_]{0,59}");
    private static final Pattern INVENTORY_NAME = Pattern.compile("[a-z][a-z_]{0,39}");
    private static final Pattern REASON = Pattern.compile("[a-z][a-z_]{0,59}");
    private static final Pattern STATUS = Pattern.compile("[A-Z][A-Z_]{0,39}");
    private static final Pattern TIMESTAMP = Pattern.compile("[0-9T:.+Z-]{10,40}");

    private static final Set<String> COMMON = Set.of("operation", "shop", "bpmnErrorCodes");

    private static final String ORDER_FIELDS = "id name email phone createdAt updatedAt processedAt cancelledAt"
            + " closed confirmed test displayFinancialStatus displayFulfillmentStatus tags note currencyCode"
            + " totalPriceSet { shopMoney { amount currencyCode } }"
            + " customer { id displayName defaultEmailAddress { emailAddress } }"
            + " shippingAddress { name address1 address2 city provinceCode zip countryCodeV2 }"
            + " lineItems(first: 50) { nodes { id title quantity sku variant { id inventoryItem { id } } } }"
            + " fulfillmentOrders(first: 5) { nodes { id status assignedLocation { location { id } }"
            + " lineItems(first: 20) { nodes { id remainingQuantity"
            + " lineItem { id sku variant { inventoryItem { id } } } } } } }";

    static final String GET_ORDER = "query GetOrder($id: ID!) { order(id: $id) { " + ORDER_FIELDS + " } }";

    static final String GET_PRODUCT = "query GetProduct($id: ID!) { product(id: $id) { id title handle status"
            + " vendor productType tags createdAt updatedAt totalInventory"
            + " variants(first: 100) { nodes { id title sku price inventoryQuantity inventoryItem { id } } } } }";

    static final String GET_CUSTOMER = "query GetCustomer($id: ID!) { customer(id: $id) { id displayName"
            + " firstName lastName defaultEmailAddress { emailAddress } defaultPhoneNumber { phoneNumber }"
            + " state tags note verifiedEmail numberOfOrders amountSpent { amount currencyCode }"
            + " createdAt updatedAt } }";

    static final String SEARCH_ORDERS = "query SearchOrders($first: Int!, $after: String, $query: String,"
            + " $sortKey: OrderSortKeys, $reverse: Boolean) { orders(first: $first, after: $after, query: $query,"
            + " sortKey: $sortKey, reverse: $reverse) { nodes { id name email createdAt displayFinancialStatus"
            + " displayFulfillmentStatus tags totalPriceSet { shopMoney { amount currencyCode } } }"
            + " pageInfo { hasNextPage endCursor } } }";

    static final String ADD_TAGS = "mutation AddTags($id: ID!, $tags: [String!]!) { tagsAdd(id: $id, tags: $tags)"
            + " { node { id } userErrors { field message } } }";

    static final String REMOVE_TAGS = "mutation RemoveTags($id: ID!, $tags: [String!]!) { tagsRemove(id: $id,"
            + " tags: $tags) { node { id } userErrors { field message } } }";

    static final String ADJUST_INVENTORY = "mutation AdjustInventory($input: InventoryAdjustQuantitiesInput!,"
            + " $idempotencyKey: String!) { inventoryAdjustQuantities(input: $input)"
            + " @idempotent(key: $idempotencyKey) { inventoryAdjustmentGroup { id createdAt reason"
            + " changes { name delta } } userErrors { code field message } } }";

    static final String CREATE_FULFILLMENT = "mutation CreateFulfillment($fulfillment: FulfillmentInput!,"
            + " $message: String) { fulfillmentCreate(fulfillment: $fulfillment, message: $message)"
            + " { fulfillment { id status } userErrors { field message } } }";

    /** The operations. {@code writeResultLength} is {@link #READS} for an operation that does not change Shopify. */
    enum Operation {
        GET_ORDER(READS, "getOrder", "orderId"),
        GET_PRODUCT(READS, "getProduct", "productId"),
        GET_CUSTOMER(READS, "getCustomer", "customerId"),
        SEARCH_ORDERS(READS, "searchOrders", "query", "sortKey", "reverse", "maxRecords"),
        ADD_TAGS(LONGEST_WRITE_TEXT, "addTags", "id", "tags"),
        REMOVE_TAGS(LONGEST_WRITE_TEXT, "removeTags", "id", "tags"),
        ADJUST_INVENTORY(
                LONGEST_WRITE_TEXT,
                "adjustInventory",
                "inventoryItemId",
                "locationId",
                "delta",
                "changeFromQuantity",
                "skipCompare",
                "quantityName",
                "reason",
                "referenceDocumentUri",
                "idempotencyKey"),
        CREATE_FULFILLMENT(
                LONGEST_WRITE_TEXT,
                "createFulfillment",
                "fulfillmentOrderId",
                "lineItems",
                "trackingCompany",
                "trackingNumber",
                "trackingUrl",
                "notifyCustomer",
                "message"),
        VERIFY_WEBHOOK(READS, "verifyWebhook", "body", "hmac", "shopDomain", "failOnInvalid");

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

        /** The parameters the operation reads, the common ones included. */
        Set<String> parameters() {
            return parameters;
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
            throw new ShopifyException("Unknown Shopify operation; valid operations: " + ids);
        }
    }

    private final String name;
    private final ShopifyShopConfig config;
    private final ShopifyHttp http;
    private final Clock clock;

    ShopifyClient(String name, ShopifyShopConfig config, Sleeper sleeper, Clock clock) {
        this.name = name;
        this.config = config;
        this.clock = clock;
        this.http = new ShopifyHttp(name, config, sleeper, clock);
    }

    /** The configured name of the shop. */
    public String name() {
        return name;
    }

    /** The shop's {@code string-variable-limit}: the longest text the delegate stores as a string variable. */
    public int stringVariableLimit() {
        return config.getStringVariableLimit();
    }

    /**
     * Resolves the operation the way {@link #execute} does and tells how long a result text of a changing
     * operation can be.
     *
     * @return {@code 0} when the operation does not change Shopify, else the length of the longest text its
     *     result holds ({@value #LONGEST_WRITE_TEXT})
     * @throws ShopifyException when the operation is missing or unknown, as {@link #execute} does
     */
    public static int writeResultLength(Map<String, Object> parameters) {
        return operation(parameters).writeResultLength();
    }

    /**
     * The canonical id of the operation, resolved like {@link #execute} does.
     *
     * @throws ShopifyException when the operation is missing or unknown
     */
    public static String operationId(Map<String, Object> parameters) {
        return operation(parameters).id();
    }

    /**
     * The parameter names of an operation, the common ones ({@code operation}, {@code shop}, {@code
     * bpmnErrorCodes}) included.
     *
     * @throws ShopifyException when the operation is unknown
     */
    public static Set<String> parameterNames(String operationId) {
        return Operation.byId(operationId).parameters();
    }

    /**
     * The parameters a delegate passes on from its local variables: only those of its operation (the other
     * locals belong to the modeller and stay untouched), after refusing every local whose name is a
     * credential or endpoint name.
     *
     * @param locals the local variables of the service task
     * @param fixedOperation the operation of a single-purpose delegate, or {@code null} when the locals name it
     * @throws ShopifyException for a credential-like local, a missing or unknown operation, or an operation
     *     other than {@code fixedOperation}
     */
    public static Map<String, Object> delegateParameters(Map<String, Object> locals, String fixedOperation) {
        new Params(locals, "shopify").rejectCredentials();
        Map<String, Object> source = new LinkedHashMap<>(locals);
        if (fixedOperation != null) {
            Object given = source.get("operation");
            if (given != null && !fixedOperation.equals(given.toString().trim())) {
                throw new ShopifyException("shopify: this delegate runs the operation '" + fixedOperation
                        + "' only; remove the input 'operation' or use the shopify delegate");
            }
            source.put("operation", fixedOperation);
        }
        Operation operation = operation(source);
        Map<String, Object> selected = new LinkedHashMap<>();
        for (String parameter : operation.parameters) {
            if (source.containsKey(parameter)) {
                selected.put(parameter, source.get(parameter));
            }
        }
        return selected;
    }

    private static Operation operation(Map<String, Object> parameters) {
        return Operation.byId(new Params(parameters, "shopify").required("operation"));
    }

    /**
     * Runs the operation named by {@code operation} in the parameters.
     *
     * @param parameters the call parameters; see the README
     * @param strict whether a parameter the operation does not know fails the call; the connector is strict,
     *     the delegates read only their operation's parameters
     * @return the result values, never {@code null}
     * @throws ShopifyException for invalid parameters, configuration or transport problems
     * @throws ShopifyApiException when Shopify answers with an error
     * @throws BpmnError when the error code is listed in {@code bpmnErrorCodes}
     */
    public Map<String, Object> execute(Map<String, Object> parameters, boolean strict) {
        Operation operation = operation(parameters);
        Params params = new Params(parameters, "shopify " + operation.id);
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
                case GET_ORDER -> get(params, "orderId", "Order", "order", GET_ORDER, result, deadline);
                case GET_PRODUCT -> get(params, "productId", "Product", "product", GET_PRODUCT, result, deadline);
                case GET_CUSTOMER -> get(params, "customerId", "Customer", "customer", GET_CUSTOMER, result, deadline);
                case SEARCH_ORDERS -> searchOrders(params, result, deadline);
                case ADD_TAGS -> tags(params, "tagsAdd", ADD_TAGS, result, deadline);
                case REMOVE_TAGS -> tags(params, "tagsRemove", REMOVE_TAGS, result, deadline);
                case ADJUST_INVENTORY -> adjustInventory(params, result, deadline);
                case CREATE_FULFILLMENT -> createFulfillment(params, result, deadline);
                case VERIFY_WEBHOOK -> verifyWebhook(params, result);
            }
            return result;
        } catch (ShopifyApiException e) {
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
                throw new ShopifyException(params.operation()
                        + ": 'bpmnErrorCodes' must list error codes such as NOT_FOUND, USER_ERROR, INVALID_WEBHOOK or"
                        + " a user error code such as CHANGE_FROM_QUANTITY_STALE (upper case, digits and '_')");
            }
            if (TECHNICAL_CODES.contains(code) || HTTP_CODE.matcher(code).matches()) {
                throw new ShopifyException(params.operation() + ": 'bpmnErrorCodes' must not list " + code
                        + ": it is a technical failure, not a business outcome; let it become an incident");
            }
            codes.add(code);
        }
        return codes;
    }

    // --- reads ------------------------------------------------------------------------------------

    private void get(
            Params params,
            String parameter,
            String type,
            String field,
            String document,
            Map<String, Object> result,
            Instant deadline) {
        String id = gid(params, parameter, type);
        Map<String, Object> data = http.graphql(params.operation(), document, Map.of("id", id), true, deadline);
        Object record = data.get(field);
        if (record == null) {
            throw notFound(params, type);
        }
        if (!(record instanceof Map<?, ?> map)) {
            throw new ShopifyException(params.operation() + ": the answer's '" + field + "' is not an object");
        }
        Map<String, Object> object = Json.castMap(map);
        result.put("id", object.get("id"));
        if ("order".equals(field)) {
            result.put("name", object.get("name"));
        }
        result.put(field, object);
        result.put(field + "Json", Json.write(object));
    }

    private ShopifyApiException notFound(Params params, String type) {
        return new ShopifyApiException(
                "Shopify " + params.operation() + " (shop '" + name + "') failed: no " + type
                        + " with the given id (NOT_FOUND)",
                200,
                List.of("NOT_FOUND"),
                "NOT_FOUND",
                null,
                false);
    }

    private void searchOrders(Params params, Map<String, Object> result, Instant deadline) {
        String query = params.string("query");
        String sortKey = params.string("sortKey");
        if (sortKey != null && !ENUM.matcher(sortKey).matches()) {
            throw new ShopifyException(params.operation()
                    + ": 'sortKey' must be an OrderSortKeys value such as CREATED_AT, PROCESSED_AT, UPDATED_AT or"
                    + " ORDER_NUMBER");
        }
        int maxRecords = params.integer(
                "maxRecords",
                Math.min(DEFAULT_MAX_RECORDS, config.getMaxSearchRecords()),
                1,
                config.getMaxSearchRecords());
        boolean reverse = params.bool("reverse", false);
        List<Object> orders = new ArrayList<>();
        String after = null;
        boolean more = true;
        while (more && orders.size() < maxRecords) {
            Map<String, Object> variables = new LinkedHashMap<>();
            variables.put("first", Math.min(PAGE, maxRecords - orders.size()));
            variables.put("after", after);
            variables.put("query", query);
            variables.put("sortKey", sortKey);
            variables.put("reverse", reverse);
            Map<String, Object> data = http.graphql(params.operation(), SEARCH_ORDERS, variables, true, deadline);
            if (!(data.get("orders") instanceof Map<?, ?> connection)
                    || !(connection.get("nodes") instanceof List<?> nodes)
                    || !(connection.get("pageInfo") instanceof Map<?, ?> pageInfo)) {
                throw new ShopifyException(params.operation() + ": the answer has no orders connection");
            }
            orders.addAll(nodes);
            more = Boolean.TRUE.equals(pageInfo.get("hasNextPage"));
            if (more) {
                if (!(pageInfo.get("endCursor") instanceof String cursor) || cursor.isBlank()) {
                    throw new ShopifyException(params.operation() + ": the answer has a next page but no endCursor");
                }
                after = cursor;
            }
        }
        result.put("orders", orders);
        result.put("ordersJson", Json.write(orders));
        result.put("orderCount", orders.size());
        result.put("truncated", more);
    }

    // --- writes -----------------------------------------------------------------------------------

    private void tags(Params params, String field, String document, Map<String, Object> result, Instant deadline) {
        String id = params.required("id");
        if (!GID.matcher(id).matches()) {
            throw new ShopifyException(params.operation()
                    + ": 'id' must be the global id of a taggable resource, gid://shopify/<Type>/<number>"
                    + " (Order, Product, Customer, DraftOrder, Article)");
        }
        List<String> tags = params.strings("tags");
        if (tags.isEmpty()) {
            throw new ShopifyException(params.operation() + ": parameter 'tags' needs at least one tag");
        }
        if (tags.size() > MAX_TAGS) {
            throw new ShopifyException(params.operation() + ": at most " + MAX_TAGS + " tags per call");
        }
        for (String tag : tags) {
            if (tag.length() > MAX_TAG_LENGTH) {
                throw new ShopifyException(
                        params.operation() + ": a tag is longer than " + MAX_TAG_LENGTH + " characters");
            }
            if (tag.indexOf(',') >= 0) {
                throw new ShopifyException(params.operation() + ": a tag must not contain ',' (Shopify splits tags"
                        + " at commas); give the tags as a list");
            }
        }
        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("id", id);
        variables.put("tags", tags);
        // adding or removing a tag twice has the same effect as once: safe to repeat after a server error
        Map<String, Object> data = http.graphql(params.operation(), document, variables, true, deadline);
        Map<String, Object> payload = payload(params, data, field);
        // the change is confirmed from here on: an unreadable confirmation is logged, never fails the job
        Object node = payload.get("node");
        Object nodeId = node instanceof Map<?, ?> map ? map.get("id") : null;
        putConfirmed(params, result, "id", nodeId, GID);
    }

    private void adjustInventory(Params params, Map<String, Object> result, Instant deadline) {
        String item = gid(params, "inventoryItemId", "InventoryItem");
        String location = gid(params, "locationId", "Location");
        int delta = params.integer("delta", 0, Integer.MIN_VALUE + 1, Integer.MAX_VALUE);
        if (!params.has("delta") || delta == 0) {
            throw new ShopifyException(params.operation() + ": parameter 'delta' is required and must not be 0");
        }
        boolean skipCompare = params.bool("skipCompare", false);
        Integer changeFrom = null;
        if (params.has("changeFromQuantity")) {
            if (skipCompare) {
                throw new ShopifyException(
                        params.operation() + ": give either 'changeFromQuantity' or 'skipCompare' = true, not both");
            }
            changeFrom = params.integer("changeFromQuantity", 0, Integer.MIN_VALUE + 1, Integer.MAX_VALUE);
        } else if (!skipCompare) {
            throw new ShopifyException(params.operation()
                    + ": parameter 'changeFromQuantity' (the quantity the change expects before it, Shopify's"
                    + " compare-and-swap check) is required; set 'skipCompare' to true to adjust without the check");
        }
        String quantityName = params.string("quantityName");
        if (quantityName == null) {
            quantityName = "available";
        } else if (!INVENTORY_NAME.matcher(quantityName).matches()) {
            throw new ShopifyException(params.operation()
                    + ": 'quantityName' must be an inventory quantity name such as available, damaged, reserved");
        }
        String reason = params.string("reason");
        if (reason == null) {
            reason = "correction";
        } else if (!REASON.matcher(reason).matches()) {
            throw new ShopifyException(params.operation()
                    + ": 'reason' must be an inventory adjustment reason such as correction, received, damaged,"
                    + " shrinkage or restock (lower case and '_')");
        }
        String idempotencyKey = params.required("idempotencyKey");
        if (idempotencyKey.length() > 255 || !idempotencyKey.chars().allMatch(c -> c >= 0x21 && c <= 0x7E)) {
            throw new ShopifyException(params.operation()
                    + ": 'idempotencyKey' must be 1 to 255 visible ASCII characters, unique per adjustment");
        }
        Map<String, Object> change = new LinkedHashMap<>();
        change.put("delta", delta);
        change.put("inventoryItemId", item);
        change.put("locationId", location);
        // explicit null is Shopify's documented opt-out of the compare-and-swap check
        change.put("changeFromQuantity", changeFrom);
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("name", quantityName);
        input.put("reason", reason);
        String reference = params.string("referenceDocumentUri");
        if (reference != null) {
            if (reference.length() > 255) {
                throw new ShopifyException(params.operation() + ": 'referenceDocumentUri' is longer than 255");
            }
            input.put("referenceDocumentUri", reference);
        }
        input.put("changes", List.of(change));
        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("input", input);
        variables.put("idempotencyKey", idempotencyKey);
        // the idempotency key makes a repeat a no-op: safe to repeat after a server error
        Map<String, Object> data = http.graphql(params.operation(), ADJUST_INVENTORY, variables, true, deadline);
        Map<String, Object> payload = payload(params, data, "inventoryAdjustQuantities");
        Object group = payload.get("inventoryAdjustmentGroup");
        Map<?, ?> map = group instanceof Map<?, ?> m ? m : Map.of();
        putConfirmed(params, result, "id", map.get("id"), GID);
        putConfirmed(params, result, "createdAt", map.get("createdAt"), TIMESTAMP);
    }

    private void createFulfillment(Params params, Map<String, Object> result, Instant deadline) {
        Map<String, Object> order = new LinkedHashMap<>();
        order.put("fulfillmentOrderId", gid(params, "fulfillmentOrderId", "FulfillmentOrder"));
        List<Object> lineItems = params.list("lineItems");
        if (lineItems != null) {
            if (lineItems.isEmpty()) {
                throw new ShopifyException(params.operation()
                        + ": 'lineItems' is empty; leave it out to fulfil every remaining line item");
            }
            List<Map<String, Object>> items = new ArrayList<>();
            for (Object entry : lineItems) {
                items.add(lineItem(params, entry));
            }
            order.put("fulfillmentOrderLineItems", items);
        }
        Map<String, Object> fulfillment = new LinkedHashMap<>();
        fulfillment.put("lineItemsByFulfillmentOrder", List.of(order));
        String company = params.string("trackingCompany");
        String number = params.string("trackingNumber");
        String url = params.string("trackingUrl");
        if (company != null || number != null || url != null) {
            if (number == null) {
                throw new ShopifyException(
                        params.operation() + ": 'trackingCompany' and 'trackingUrl' need 'trackingNumber'");
            }
            Map<String, Object> tracking = new LinkedHashMap<>();
            if (company != null) {
                tracking.put("company", company);
            }
            tracking.put("number", number);
            if (url != null) {
                // the customer opens this link from the shipping confirmation: an absolute https URI
                // (http only for a loopback host, for local fakes)
                if (!isTrackingUrl(url)) {
                    throw new ShopifyException(params.operation()
                            + ": 'trackingUrl' must be an absolute https URL (http only for localhost, 127.0.0.1"
                            + " and [::1]) without user info");
                }
                tracking.put("url", url);
            }
            fulfillment.put("trackingInfo", tracking);
        }
        fulfillment.put("notifyCustomer", params.bool("notifyCustomer", false));
        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("fulfillment", fulfillment);
        variables.put("message", params.string("message"));
        // a repeated create after a lost answer can fulfil twice: retried after 5xx only with retry-unsafe-operations
        Map<String, Object> data = http.graphql(params.operation(), CREATE_FULFILLMENT, variables, false, deadline);
        Map<String, Object> payload = payload(params, data, "fulfillmentCreate");
        Object created = payload.get("fulfillment");
        Map<?, ?> map = created instanceof Map<?, ?> m ? m : Map.of();
        putConfirmed(params, result, "id", map.get("id"), GID);
        putConfirmed(params, result, "fulfillmentStatus", map.get("status"), STATUS);
    }

    private static Map<String, Object> lineItem(Params params, Object entry) {
        if (!(entry instanceof Map<?, ?> map)) {
            throw new ShopifyException(
                    params.operation() + ": every entry of 'lineItems' must be a map {id, quantity}");
        }
        for (Object key : map.keySet()) {
            if (!"id".equals(key) && !"quantity".equals(key)) {
                throw new ShopifyException(params.operation()
                        + ": an entry of 'lineItems' has an unknown key; known keys: [id, quantity]");
            }
        }
        Map<String, Object> single = new LinkedHashMap<>();
        single.put("id", map.get("id"));
        single.put("quantity", map.get("quantity"));
        Params item = new Params(single, params.operation() + " lineItems");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", gid(item, "id", "FulfillmentOrderLineItem"));
        if (!item.has("quantity")) {
            throw new ShopifyException(params.operation() + ": an entry of 'lineItems' has no 'quantity'");
        }
        out.put("quantity", item.integer("quantity", 0, 1, Integer.MAX_VALUE));
        return out;
    }

    /**
     * The payload of a mutation; fails with the user errors when there are any (Shopify applied nothing).
     *
     * @throws ShopifyApiException with code {@code USER_ERROR} or the first user error code
     */
    private Map<String, Object> payload(Params params, Map<String, Object> data, String field) {
        if (!(data.get(field) instanceof Map<?, ?> map)) {
            throw new ShopifyException(params.operation() + ": the answer has no '" + field + "' payload");
        }
        Map<String, Object> payload = Json.castMap(map);
        if (payload.get("userErrors") instanceof List<?> errors && !errors.isEmpty()) {
            List<String> codes = new ArrayList<>();
            List<String> fields = new ArrayList<>();
            StringBuilder detail = new StringBuilder();
            for (Object error : errors) {
                if (!(error instanceof Map<?, ?> e)) {
                    continue;
                }
                if (e.get("code") instanceof String code
                        && ERROR_CODE.matcher(code).matches()) {
                    codes.add(code);
                }
                if (e.get("field") instanceof List<?> path) {
                    fields.add(path.stream().map(String::valueOf).collect(Collectors.joining(".")));
                }
                if (e.get("message") instanceof String message) {
                    detail.append(detail.length() > 0 ? "; " : "").append(message);
                }
            }
            StringBuilder message = new StringBuilder("Shopify ")
                    .append(params.operation())
                    .append(" (shop '")
                    .append(name)
                    .append("') was rejected with ")
                    .append(errors.size())
                    .append(errors.size() == 1 ? " user error" : " user errors");
            if (!codes.isEmpty()) {
                message.append(" (");
                ShopifyHttp.appendCodes(message, codes, "");
                message.append(')');
            }
            if (!fields.isEmpty()) {
                message.append(" on ");
                // field paths name the input fields (input.changes.0.delta), never values
                message.append(fields.stream()
                        .filter(f -> f.matches("[A-Za-z0-9_.]{1,100}"))
                        .limit(5)
                        .collect(Collectors.joining(", ")));
            }
            throw new ShopifyApiException(
                    message.toString(),
                    200,
                    codes,
                    codes.isEmpty() ? "USER_ERROR" : codes.get(0),
                    detail.length() == 0 ? null : detail.toString(),
                    false);
        }
        return payload;
    }

    /**
     * Puts a value of a confirmed change into the result. Shopify has applied the change at this point, so a
     * value that cannot be read does not fail the call (a retry would repeat the change): it is logged at
     * WARN and the result key stays unset.
     */
    private void putConfirmed(Params params, Map<String, Object> result, String key, Object value, Pattern form) {
        if (value instanceof String text
                && text.length() <= LONGEST_WRITE_TEXT
                && form.matcher(text).matches()) {
            result.put(key, text);
            return;
        }
        LOG.warn(
                "Shopify {} (shop '{}') succeeded but its answer has no readable '{}' ({}); the result '{}' stays unset",
                params.operation(),
                name,
                key,
                value == null ? "missing" : "unexpected form",
                key);
    }

    // --- webhooks ---------------------------------------------------------------------------------

    private void verifyWebhook(Params params, Map<String, Object> result) {
        byte[] body = params.requiredBytes("body");
        if (body.length > MAX_WEBHOOK_BYTES) {
            throw new ShopifyException(params.operation() + ": 'body' is larger than " + MAX_WEBHOOK_BYTES + " bytes");
        }
        String hmac = params.required("hmac");
        String shopDomain = params.string("shopDomain");
        boolean failOnInvalid = params.bool("failOnInvalid", true);
        WebhookCheck check = checkWebhook(body, hmac, shopDomain);
        String reason = check.reason();
        if (reason != null) {
            if (failOnInvalid) {
                throw new ShopifyApiException(
                        "Shopify " + params.operation() + " (shop '" + name + "'): the webhook is not authentic: "
                                + reason + " (INVALID_WEBHOOK)",
                        401,
                        List.of("INVALID_WEBHOOK"),
                        "INVALID_WEBHOOK",
                        null,
                        false);
            }
            result.put("valid", false);
            result.put("reason", reason);
            return;
        }
        result.put("valid", true);
        Object resource = check.payload().get("admin_graphql_api_id");
        if (resource instanceof String text && GID.matcher(text).matches()) {
            result.put("resourceId", text);
        }
    }

    /** The outcome of a webhook check: the reason it is not authentic, or the parsed body when it is. */
    record WebhookCheck(String reason, Map<String, Object> payload) {}

    /**
     * Checks a webhook and parses its body once. Not authentic (with the reason) unless the HMAC-SHA256 of the raw body with the
     * app's secret (or the previous secret), base64-encoded, must equal {@code X-Shopify-Hmac-Sha256}
     * (compared in constant time); the body must be a JSON object; a given {@code shopDomain} (the {@code
     * X-Shopify-Shop-Domain} header) must be the configured shop's. The signature does not protect against a
     * replay of a genuine delivery: the caller deduplicates on the signed content.
     */
    WebhookCheck checkWebhook(byte[] body, String hmac, String shopDomain) {
        if (config.getWebhookSecret() == null) {
            throw new ShopifyException("Shopify shop '" + name
                    + "': webhook-secret (the app's client secret) is not configured, so a webhook cannot be"
                    + " verified; set operaton.extensions.connector.shopify.shops." + name + ".webhook-secret");
        }
        byte[] signature;
        try {
            signature = Base64.getDecoder().decode(hmac.trim());
        } catch (IllegalArgumentException e) {
            LOG.debug("The webhook signature is not base64 ({})", e.getClass().getSimpleName());
            return new WebhookCheck("the signature is not base64", null);
        }
        boolean signed = MessageDigest.isEqual(hmacSha256(config.getWebhookSecret(), body), signature)
                | (config.getPreviousWebhookSecret() != null
                        && MessageDigest.isEqual(hmacSha256(config.getPreviousWebhookSecret(), body), signature));
        if (!signed) {
            return new WebhookCheck("the signature does not match the body", null);
        }
        if (body.length == 0 || body[0] != '{') {
            return new WebhookCheck("the body is not a JSON object", null);
        }
        Map<String, Object> payload;
        try {
            payload = Json.readObject(new String(body, StandardCharsets.UTF_8));
        } catch (ShopifyException e) {
            LOG.debug("The signed webhook body is not a JSON object: {}", e.getMessage());
            return new WebhookCheck("the body is not a JSON object", null);
        }
        if (shopDomain != null && !shopDomain.toLowerCase(Locale.ROOT).equals(config.getShopDomain())) {
            return new WebhookCheck("the shop domain is not the configured shop's", null);
        }
        return new WebhookCheck(null, payload);
    }

    private static byte[] hmacSha256(String secret, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return mac.doFinal(body);
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new ShopifyException(
                    "Cannot compute HMAC-SHA256: " + e.getClass().getSimpleName(), e);
        }
    }

    // --- helpers ----------------------------------------------------------------------------------

    /** An absolute https URI with a host and no user info; http only for a loopback host. */
    static boolean isTrackingUrl(String value) {
        try {
            URI uri = URI.create(value);
            String host = uri.getHost();
            if (host == null || uri.getUserInfo() != null) {
                return false;
            }
            return "https".equals(uri.getScheme())
                    || ("http".equals(uri.getScheme())
                            && (host.equals("localhost") || host.equals("127.0.0.1") || host.equals("[::1]")));
        } catch (IllegalArgumentException e) {
            // not a URI at all (spaces, control characters): refused like any other invalid value
            return false;
        }
    }

    /**
     * A global id {@code gid://shopify/<type>/<number>} from the parameter; a plain number (the {@code id} of
     * a webhook payload or the REST API) becomes the global id of {@code type}.
     */
    private static String gid(Params params, String parameter, String type) {
        Object raw = params.raw(parameter);
        String value = raw instanceof Number number && !(raw instanceof BigDecimal) ? number.toString() : null;
        if (value == null) {
            value = params.required(parameter);
        }
        if (NUMERIC_ID.matcher(value).matches()) {
            return "gid://shopify/" + type + "/" + value;
        }
        if (!GID.matcher(value).matches() || !value.startsWith("gid://shopify/" + type + "/")) {
            throw new ShopifyException(params.operation() + ": '" + parameter + "' must be the global id gid://shopify/"
                    + type + "/<number> or the number alone");
        }
        return value;
    }
}
