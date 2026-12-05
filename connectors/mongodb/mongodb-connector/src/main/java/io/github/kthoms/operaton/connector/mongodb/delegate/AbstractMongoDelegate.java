/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.mongodb.delegate;

import io.github.kthoms.operaton.connector.mongodb.MongoConnectorException;
import io.github.kthoms.operaton.connector.mongodb.MongoOperation;
import io.github.kthoms.operaton.connector.mongodb.MongoOperations;
import io.github.kthoms.operaton.connector.mongodb.MongoParameters;
import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.Expression;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/**
 * Base of the MongoDB delegates. Configure them with {@code operaton:field}; the fields are the inputs of the matching
 * connector (see the README) plus {@code <output>Variable} fields that name the process variable for an output
 * ({@code resultVariable}, {@code countVariable}, {@code insertedIdVariable}, ...). A field the operation does not read
 * makes the delegate fail.
 *
 * <p>The JSON-valued fields ({@code filter}, {@code update}, {@code pipeline}, ...) must be literal text or an
 * expression that yields a map, list or Spin JSON value: JSON text taken from an expression (and so possibly built
 * from user input) is rejected, so process data cannot be spliced into the query text. Values reach the query as
 * {@code {"$param": "name"}} placeholders, taken from the {@code parameters} field (an expression returning a map) and
 * otherwise from the process variable of the same name; a placeholder found in neither fails the delegate. A map,
 * list or Spin value from an expression is the query structure itself and is trusted, so it must not be built from
 * untrusted data; server-side JavaScript ({@code $where}, {@code $function}, {@code $accumulator}) and the write
 * stages {@code $out} and {@code $merge} are rejected in it unless the connection allows them. A JSON-valued field
 * that evaluates to null fails the delegate.
 *
 * <p>The engine creates one delegate instance per activity and the instance keeps only its field expressions, so it is
 * safe under the job executor.
 */
abstract class AbstractMongoDelegate implements JavaDelegate {

    protected Expression connection;
    protected Expression database;
    protected Expression collection;
    protected Expression parameters;
    protected Expression timeout;
    protected Expression filter;
    protected Expression projection;
    protected Expression sort;
    protected Expression skip;
    protected Expression maxDocuments;
    protected Expression truncate;
    protected Expression resultFormat;
    protected Expression resultAs;
    protected Expression decimalsAsStrings;
    protected Expression allowEmpty;
    protected Expression emptyResultErrorCode;
    protected Expression document;
    protected Expression documents;
    protected Expression ordered;
    protected Expression update;
    protected Expression upsert;
    protected Expression many;
    protected Expression arrayFilters;
    protected Expression pipeline;
    protected Expression estimated;

    protected Expression resultVariable;
    protected Expression countVariable;
    protected Expression truncatedVariable;
    protected Expression insertedIdVariable;
    protected Expression insertedIdsVariable;
    protected Expression insertedCountVariable;
    protected Expression matchedCountVariable;
    protected Expression modifiedCountVariable;
    protected Expression upsertedIdVariable;
    protected Expression deletedCountVariable;

    private final MongoOperation operation;

    AbstractMongoDelegate(MongoOperation operation) {
        this.operation = operation;
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Expression> outputFields = outputFields();
        for (Map.Entry<String, Expression> e : outputFields.entrySet()) {
            if (e.getValue() != null && !operation.outputs().contains(e.getKey())) {
                throw new MongoConnectorException(operation.connectorId() + " has no output '" + e.getKey()
                        + "'; remove the field '" + e.getKey() + "Variable' (outputs: " + operation.outputs() + ")");
            }
        }
        String required = switch (operation) {
            case FIND, AGGREGATE -> MongoParameters.RESULT;
            case COUNT -> MongoParameters.COUNT;
            default -> null;
        };
        if (required != null && outputFields.get(required) == null) {
            throw new MongoConnectorException("Field '" + required + "Variable' is required");
        }

        Map<String, Object> inputs = inputs(execution);
        Map<String, Object> explicit = new LinkedHashMap<>();
        Object map = eval(parameters, execution);
        if (map != null) {
            explicit.putAll(MongoParameters.asMap(MongoParameters.PARAMETERS, map));
        }
        Map<String, Object> outputs = MongoOperations.current()
                .execute(
                        operation,
                        inputs,
                        MongoParameters.resolver(
                                name -> explicit.containsKey(name) || execution.hasVariable(name),
                                name -> explicit.containsKey(name) ? explicit.get(name) : execution.getVariable(name),
                                "the 'parameters' field or the process variables of activity '"
                                        + execution.getCurrentActivityId() + "'"));
        for (Map.Entry<String, Expression> e : outputFields.entrySet()) {
            if (e.getValue() != null) {
                execution.setVariable(MongoParameters.text(eval(e.getValue(), execution)), outputs.get(e.getKey()));
            }
        }
    }

    private Map<String, Object> inputs(DelegateExecution execution) {
        Map<String, Object> inputs = new LinkedHashMap<>();
        put(inputs, MongoParameters.CONNECTION, connection, false, execution);
        put(inputs, MongoParameters.DATABASE, database, false, execution);
        put(inputs, MongoParameters.COLLECTION, collection, false, execution);
        put(inputs, MongoParameters.TIMEOUT, timeout, false, execution);
        put(inputs, MongoParameters.FILTER, filter, true, execution);
        put(inputs, MongoParameters.PROJECTION, projection, true, execution);
        put(inputs, MongoParameters.SORT, sort, true, execution);
        put(inputs, MongoParameters.SKIP, skip, false, execution);
        put(inputs, MongoParameters.MAX_DOCUMENTS, maxDocuments, false, execution);
        put(inputs, MongoParameters.TRUNCATE, truncate, false, execution);
        put(inputs, MongoParameters.RESULT_FORMAT, resultFormat, false, execution);
        put(inputs, MongoParameters.RESULT_AS, resultAs, false, execution);
        put(inputs, MongoParameters.DECIMALS_AS_STRINGS, decimalsAsStrings, false, execution);
        put(inputs, MongoParameters.ALLOW_EMPTY, allowEmpty, false, execution);
        put(inputs, MongoParameters.EMPTY_RESULT_ERROR_CODE, emptyResultErrorCode, false, execution);
        put(inputs, MongoParameters.DOCUMENT, document, true, execution);
        put(inputs, MongoParameters.DOCUMENTS, documents, true, execution);
        put(inputs, MongoParameters.ORDERED, ordered, false, execution);
        put(inputs, MongoParameters.UPDATE, update, true, execution);
        put(inputs, MongoParameters.UPSERT, upsert, false, execution);
        put(inputs, MongoParameters.MANY, many, false, execution);
        put(inputs, MongoParameters.ARRAY_FILTERS, arrayFilters, true, execution);
        put(inputs, MongoParameters.PIPELINE, pipeline, true, execution);
        put(inputs, MongoParameters.ESTIMATED, estimated, false, execution);
        return inputs;
    }

    private void put(
            Map<String, Object> inputs, String name, Expression field, boolean json, DelegateExecution execution) {
        if (field == null) {
            return;
        }
        Object value = eval(field, execution);
        if (json && !field.isLiteralText() && (value instanceof CharSequence)) {
            throw new MongoConnectorException("Field '" + name + "' must be literal JSON text or an expression that"
                    + " yields a map or list, not JSON text built from process data. Pass data through"
                    + " {\"$param\": \"name\"} placeholders instead.");
        }
        if (value == null) {
            if (json) {
                throw new MongoConnectorException(
                        "Field '" + name + "' evaluated to null; give it a value or remove" + " the field");
            }
            return;
        }
        inputs.put(name, value);
    }

    private Map<String, Expression> outputFields() {
        Map<String, Expression> fields = new LinkedHashMap<>();
        fields.put(MongoParameters.RESULT, resultVariable);
        fields.put(MongoParameters.COUNT, countVariable);
        fields.put(MongoParameters.TRUNCATED, truncatedVariable);
        fields.put(MongoParameters.INSERTED_ID, insertedIdVariable);
        fields.put(MongoParameters.INSERTED_IDS, insertedIdsVariable);
        fields.put(MongoParameters.INSERTED_COUNT, insertedCountVariable);
        fields.put(MongoParameters.MATCHED_COUNT, matchedCountVariable);
        fields.put(MongoParameters.MODIFIED_COUNT, modifiedCountVariable);
        fields.put(MongoParameters.UPSERTED_ID, upsertedIdVariable);
        fields.put(MongoParameters.DELETED_COUNT, deletedCountVariable);
        return fields;
    }

    private static Object eval(Expression expression, DelegateExecution execution) {
        return expression == null ? null : expression.getValue(execution);
    }
}
