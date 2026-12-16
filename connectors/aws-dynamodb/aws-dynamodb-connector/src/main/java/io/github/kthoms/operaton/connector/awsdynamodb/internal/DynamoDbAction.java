/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awsdynamodb.internal;

import io.github.kthoms.operaton.connector.awsdynamodb.DynamoDbConditionFailedException;
import io.github.kthoms.operaton.connector.awsdynamodb.DynamoDbConnection;
import io.github.kthoms.operaton.connector.awsdynamodb.DynamoDbConnection.QueryResult;
import io.github.kthoms.operaton.connector.awsdynamodb.DynamoDbConnectionRegistry;
import io.github.kthoms.operaton.connector.awsdynamodb.DynamoDbConnectorException;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.operaton.bpm.engine.delegate.BpmnError;
import software.amazon.awssdk.services.dynamodb.model.ReturnValue;

/**
 * The five operations, shared by the connectors and the delegates: request parameters in, response parameters
 * out. Not API; the parameters and results are documented in the README.
 */
public enum DynamoDbAction {
    GET(
            "aws-dynamodb-get",
            Set.of("key", "consistentRead", "projectionExpression", "expressionAttributeNames", "notFoundErrorCode")) {
        @Override
        Map<String, Object> run(DynamoDbConnection connection, DynamoDbParams p) {
            String table = p.requiredString("table");
            Optional<Map<String, Object>> item = connection.get(
                    table,
                    p.requiredMap("key"),
                    p.bool("consistentRead", false),
                    p.string("projectionExpression"),
                    p.stringMap("expressionAttributeNames"));
            if (item.isEmpty() && p.string("notFoundErrorCode") != null) {
                throw new BpmnError(p.string("notFoundErrorCode"), "No item with the given key in table " + table);
            }
            Map<String, Object> out = new HashMap<>();
            out.put("found", item.isPresent());
            out.put("item", item.orElse(null));
            out.put("itemJson", item.map(Json::write).orElse(null));
            return out;
        }
    },
    PUT(
            "aws-dynamodb-put",
            Set.of(
                    "item",
                    "conditionExpression",
                    "expressionAttributeNames",
                    "expressionAttributeValues",
                    "returnOldItem",
                    "conditionFailedErrorCode")) {
        @Override
        Map<String, Object> run(DynamoDbConnection connection, DynamoDbParams p) {
            boolean returnOld = p.bool("returnOldItem", false);
            Optional<Map<String, Object>> previous = guarded(
                    p,
                    () -> connection.put(
                            p.requiredString("table"),
                            p.requiredMap("item"),
                            p.string("conditionExpression"),
                            p.stringMap("expressionAttributeNames"),
                            p.map("expressionAttributeValues"),
                            returnOld));
            Map<String, Object> out = new HashMap<>();
            if (returnOld) {
                previous(out, previous);
            }
            return out;
        }
    },
    UPDATE(
            "aws-dynamodb-update",
            Set.of(
                    "key",
                    "updateExpression",
                    "conditionExpression",
                    "expressionAttributeNames",
                    "expressionAttributeValues",
                    "returnValues",
                    "conditionFailedErrorCode")) {
        @Override
        Map<String, Object> run(DynamoDbConnection connection, DynamoDbParams p) {
            ReturnValue returnValues = returnValues(p);
            Optional<Map<String, Object>> attributes = guarded(
                    p,
                    () -> connection.update(
                            p.requiredString("table"),
                            p.requiredMap("key"),
                            p.requiredString("updateExpression"),
                            p.string("conditionExpression"),
                            p.stringMap("expressionAttributeNames"),
                            p.map("expressionAttributeValues"),
                            returnValues));
            Map<String, Object> out = new HashMap<>();
            if (returnValues != ReturnValue.NONE) {
                out.put("attributes", attributes.orElse(null));
                out.put("attributesJson", attributes.map(Json::write).orElse(null));
            }
            return out;
        }
    },
    QUERY(
            "aws-dynamodb-query",
            Set.of(
                    "keyConditionExpression",
                    "filterExpression",
                    "projectionExpression",
                    "expressionAttributeNames",
                    "expressionAttributeValues",
                    "indexName",
                    "scanIndexForward",
                    "consistentRead",
                    "exclusiveStartKey",
                    "maxItems")) {
        @Override
        Map<String, Object> run(DynamoDbConnection connection, DynamoDbParams p) {
            Integer maxItems = p.intValue("maxItems");
            QueryResult result = connection.query(
                    p.requiredString("table"),
                    p.string("indexName"),
                    p.requiredString("keyConditionExpression"),
                    p.string("filterExpression"),
                    p.string("projectionExpression"),
                    p.stringMap("expressionAttributeNames"),
                    p.map("expressionAttributeValues"),
                    p.bool("scanIndexForward", true),
                    p.bool("consistentRead", false),
                    p.map("exclusiveStartKey"),
                    maxItems != null ? maxItems : connection.config().getMaxItems());
            Map<String, Object> out = new HashMap<>();
            out.put("items", result.items());
            out.put("itemsJson", Json.write(result.items()));
            out.put("count", result.items().size());
            out.put("truncated", result.nextKey() != null);
            out.put("nextKey", result.nextKey());
            out.put("nextKeyJson", result.nextKey() == null ? null : Json.write(result.nextKey()));
            return out;
        }
    },
    DELETE(
            "aws-dynamodb-delete",
            Set.of(
                    "key",
                    "conditionExpression",
                    "expressionAttributeNames",
                    "expressionAttributeValues",
                    "returnOldItem",
                    "conditionFailedErrorCode")) {
        @Override
        Map<String, Object> run(DynamoDbConnection connection, DynamoDbParams p) {
            boolean returnOld = p.bool("returnOldItem", false);
            Optional<Map<String, Object>> previous = guarded(
                    p,
                    () -> connection.delete(
                            p.requiredString("table"),
                            p.requiredMap("key"),
                            p.string("conditionExpression"),
                            p.stringMap("expressionAttributeNames"),
                            p.map("expressionAttributeValues"),
                            returnOld));
            Map<String, Object> out = new HashMap<>();
            if (returnOld) {
                previous(out, previous);
            }
            return out;
        }
    };

    private final String id;
    private final Set<String> allowed;

    DynamoDbAction(String id, Set<String> own) {
        this.id = id;
        this.allowed =
                Stream.concat(Stream.of("connection", "table"), own.stream()).collect(Collectors.toUnmodifiableSet());
    }

    /** Whether the operation changes something in DynamoDB (put, update and delete). */
    public boolean changesDynamoDb() {
        return this == PUT || this == UPDATE || this == DELETE;
    }

    /** The connector id, for example {@code aws-dynamodb-get}. */
    public String id() {
        return id;
    }

    /** The parameter names of this operation, without the delegate-only parameters. */
    public Set<String> parameterNames() {
        return allowed;
    }

    /** The action behind a connector id. */
    public static DynamoDbAction byId(String id) {
        for (DynamoDbAction action : values()) {
            if (action.id.equals(id)) {
                return action;
            }
        }
        throw new IllegalArgumentException("Unknown DynamoDB connector id '" + id + "'");
    }

    /** Runs the action against the registry of the current engine. */
    public Map<String, Object> execute(Map<String, Object> parameters) {
        return execute(DynamoDbConnectionRegistry.current(), parameters);
    }

    /** Runs the action against {@code registry}; the connection comes from the {@code connection} parameter. */
    public Map<String, Object> execute(DynamoDbConnectionRegistry registry, Map<String, Object> parameters) {
        DynamoDbParams params = new DynamoDbParams(id, parameters, allowed);
        return run(registry.connection(params.string("connection")), params);
    }

    abstract Map<String, Object> run(DynamoDbConnection connection, DynamoDbParams params);

    private static void previous(Map<String, Object> out, Optional<Map<String, Object>> previous) {
        out.put("existed", previous.isPresent());
        out.put("previousItem", previous.orElse(null));
        out.put("previousItemJson", previous.map(Json::write).orElse(null));
    }

    private static ReturnValue returnValues(DynamoDbParams p) {
        String text = p.string("returnValues");
        if (text == null) {
            return ReturnValue.NONE;
        }
        try {
            ReturnValue value = ReturnValue.valueOf(text.trim().toUpperCase(Locale.ROOT));
            if (value == ReturnValue.UNKNOWN_TO_SDK_VERSION) {
                throw new IllegalArgumentException(text);
            }
            return value;
        } catch (IllegalArgumentException e) {
            throw new DynamoDbConnectorException("aws-dynamodb-update: parameter 'returnValues' must be one of "
                    + List.of("NONE", "ALL_OLD", "ALL_NEW", "UPDATED_OLD", "UPDATED_NEW") + ", was '" + text + "'");
        }
    }

    /** Runs a change; a failed condition becomes the BPMN error named by {@code conditionFailedErrorCode}, if any. */
    private static <T> T guarded(DynamoDbParams p, Supplier<T> change) {
        try {
            return change.get();
        } catch (DynamoDbConditionFailedException e) {
            String errorCode = p.string("conditionFailedErrorCode");
            if (errorCode != null) {
                throw new BpmnError(errorCode, e.getMessage(), e);
            }
            throw e;
        }
    }

    @Override
    public String toString() {
        return id;
    }
}
