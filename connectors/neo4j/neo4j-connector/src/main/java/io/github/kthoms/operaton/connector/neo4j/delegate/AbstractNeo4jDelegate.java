/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.neo4j.delegate;

import io.github.kthoms.operaton.connector.neo4j.Neo4jConnectorException;
import io.github.kthoms.operaton.connector.neo4j.Neo4jOperation;
import io.github.kthoms.operaton.connector.neo4j.Neo4jOperations;
import io.github.kthoms.operaton.connector.neo4j.Neo4jParameters;
import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.Expression;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Base of the Neo4j delegates. Configure them with {@code operaton:field}; the fields are the inputs of the matching
 * connector (see the README) plus {@code <output>Variable} fields that name the process variable for an output
 * ({@code resultVariable}, {@code countVariable}, {@code countersVariable}, ...). A field the operation does not read
 * makes the delegate fail.
 *
 * <p>The {@code query} field must be literal text: Cypher text taken from an expression (and so possibly built from
 * user input) is rejected, so process data cannot be spliced into the query. Values reach the query as Cypher
 * parameters ({@code $name}), taken only from the {@code parameters} field (an expression returning a map); the
 * delegate reads no other process variable and leaves every local variable alone.
 *
 * <p>After a {@code neo4j-write} committed, a failure to set an output variable is logged at {@code WARN} and does not
 * fail the task (ERR-9: a job retry would write again); the variable names are resolved before the write.
 *
 * <p>The engine creates one delegate instance per activity and the instance keeps only its field expressions, so it is
 * safe under the job executor.
 */
abstract class AbstractNeo4jDelegate implements JavaDelegate {

    private static final Logger LOG = LoggerFactory.getLogger(AbstractNeo4jDelegate.class);

    protected Expression connection;
    protected Expression database;
    protected Expression query;
    protected Expression parameters;
    protected Expression timeout;
    protected Expression maxRows;
    protected Expression truncate;
    protected Expression allowEmpty;
    protected Expression emptyResultErrorCode;

    protected Expression resultVariable;
    protected Expression countVariable;
    protected Expression truncatedVariable;
    protected Expression columnsVariable;
    protected Expression countersVariable;
    protected Expression valueVariable;

    private final Neo4jOperation operation;

    AbstractNeo4jDelegate(Neo4jOperation operation) {
        this.operation = operation;
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Expression> outputFields = outputFields();
        for (Map.Entry<String, Expression> e : outputFields.entrySet()) {
            if (e.getValue() != null && !operation.outputs().contains(e.getKey())) {
                throw new Neo4jConnectorException(operation.connectorId() + " has no output '" + e.getKey()
                        + "'; remove the field '" + e.getKey() + "Variable' (outputs: " + operation.outputs() + ")");
            }
        }
        String required = switch (operation) {
            case QUERY -> Neo4jParameters.RESULT;
            case VALUE -> Neo4jParameters.VALUE;
            case WRITE -> null;
        };
        if (required != null && outputFields.get(required) == null) {
            throw new Neo4jConnectorException("Field '" + required + "Variable' is required");
        }
        if (query == null) {
            throw new Neo4jConnectorException("Field 'query' is required");
        }
        // before anything is evaluated: an expression can have side effects, so it is refused unevaluated
        if (!query.isLiteralText()) {
            throw new Neo4jConnectorException("Field 'query' must be literal Cypher text, not an expression."
                    + " Pass data through Cypher parameters ($name) in the 'parameters' field instead.");
        }

        // The names of the target variables are resolved (and checked) before the database is touched: a write
        // cannot be undone, so a bad expression must fail the task before it commits.
        Map<String, String> targets = new LinkedHashMap<>();
        for (Map.Entry<String, Expression> e : outputFields.entrySet()) {
            if (e.getValue() == null) {
                continue;
            }
            Object name = eval(e.getValue(), execution);
            if (name == null || name.toString().isBlank()) {
                throw new Neo4jConnectorException(
                        "Field '" + e.getKey() + "Variable' evaluated to no variable name; give it a name");
            }
            targets.put(e.getKey(), name.toString());
        }

        Map<String, Object> inputs = inputs(execution);
        Map<String, Object> cypher = new LinkedHashMap<>();
        Object map = eval(parameters, execution);
        if (map != null) {
            cypher.putAll(Neo4jParameters.asMap(Neo4jParameters.PARAMETERS, map));
        }
        Map<String, Object> outputs = Neo4jOperations.current().execute(operation, inputs, cypher, true);
        for (Map.Entry<String, String> target : targets.entrySet()) {
            if (!outputs.containsKey(target.getKey())) {
                continue;
            }
            Object value = outputs.get(target.getKey());
            if (operation == Neo4jOperation.WRITE) {
                if (value == null && !Neo4jParameters.COUNTERS.equals(target.getKey())) {
                    // the write committed, but its returned rows could not be mapped: the variable stays unset
                    continue;
                }
                try {
                    execution.setVariable(target.getValue(), value);
                } catch (RuntimeException e) {
                    // ERR-9: the write is committed; failing now would make a job retry write it again
                    LOG.warn(
                            "{} committed, but variable '{}' could not be set ({}); the variable is not set and"
                                    + " the task goes on",
                            operation.connectorId(),
                            target.getValue(),
                            e.getClass().getName());
                    LOG.debug("{}: setting variable '{}' failed", operation.connectorId(), target.getValue(), e);
                }
            } else {
                execution.setVariable(target.getValue(), value);
            }
        }
    }

    private Map<String, Object> inputs(DelegateExecution execution) {
        Map<String, Object> inputs = new LinkedHashMap<>();
        put(inputs, Neo4jParameters.CONNECTION, connection, false, execution);
        put(inputs, Neo4jParameters.DATABASE, database, false, execution);
        put(inputs, Neo4jParameters.QUERY, query, true, execution);
        put(inputs, Neo4jParameters.TIMEOUT, timeout, false, execution);
        put(inputs, Neo4jParameters.MAX_ROWS, maxRows, false, execution);
        put(inputs, Neo4jParameters.TRUNCATE, truncate, false, execution);
        put(inputs, Neo4jParameters.ALLOW_EMPTY, allowEmpty, false, execution);
        put(inputs, Neo4jParameters.EMPTY_RESULT_ERROR_CODE, emptyResultErrorCode, false, execution);
        return inputs;
    }

    private void put(
            Map<String, Object> inputs,
            String name,
            Expression field,
            boolean literalOnly,
            DelegateExecution execution) {
        if (field == null) {
            return;
        }
        if (literalOnly && !field.isLiteralText()) {
            throw new Neo4jConnectorException("Field '" + name + "' must be literal Cypher text, not an expression."
                    + " Pass data through Cypher parameters ($name) in the 'parameters' field instead.");
        }
        Object value = eval(field, execution);
        if (value == null) {
            if (literalOnly) {
                throw new Neo4jConnectorException(
                        "Field '" + name + "' evaluated to null; give it a value or remove the field");
            }
            return;
        }
        inputs.put(name, value);
    }

    private Map<String, Expression> outputFields() {
        Map<String, Expression> fields = new LinkedHashMap<>();
        fields.put(Neo4jParameters.RESULT, resultVariable);
        fields.put(Neo4jParameters.COUNT, countVariable);
        fields.put(Neo4jParameters.TRUNCATED, truncatedVariable);
        fields.put(Neo4jParameters.COLUMNS, columnsVariable);
        fields.put(Neo4jParameters.COUNTERS, countersVariable);
        fields.put(Neo4jParameters.VALUE, valueVariable);
        return fields;
    }

    private static Object eval(Expression expression, DelegateExecution execution) {
        return expression == null ? null : expression.getValue(execution);
    }
}
