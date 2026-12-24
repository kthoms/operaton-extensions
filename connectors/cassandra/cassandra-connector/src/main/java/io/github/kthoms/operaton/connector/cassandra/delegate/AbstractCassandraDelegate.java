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
package io.github.kthoms.operaton.connector.cassandra.delegate;

import com.datastax.oss.driver.api.core.CqlIdentifier;
import io.github.kthoms.operaton.connector.cassandra.CassandraConnectorException;
import io.github.kthoms.operaton.connector.cassandra.CassandraOperation;
import io.github.kthoms.operaton.connector.cassandra.CassandraOperations;
import io.github.kthoms.operaton.connector.cassandra.CassandraParameters;
import io.github.kthoms.operaton.connector.cassandra.internal.CqlMarkers;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.Expression;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/**
 * Base of the Cassandra delegates. Configure them with {@code operaton:field}; the fields are the inputs of the matching
 * connector (see the README) plus {@code <output>Variable} fields that name the process variable for an output
 * ({@code resultVariable}, {@code countVariable}, {@code appliedVariable}, ...). A field the operation does not read makes
 * the delegate fail.
 *
 * <p>The {@code statement} field must be literal text: CQL text taken from an expression (and so possibly built from
 * user input) is rejected, so process data cannot be spliced into the statement. Values reach the server as bound
 * variables for the {@code :name} markers of the statement, taken from the {@code parameters} field (an expression
 * returning a map) and otherwise from the process variable of the same name; a marker found in neither fails the
 * delegate.
 *
 * <p>The batch delegate follows the same rule for its {@code statements} field: literal text holding the statements of
 * the batch separated by {@code ;}. Each statement takes its values from the {@code :name} markers like any other
 * statement (positional {@code ?} markers are not available in the delegate); the {@code parameters} map and the process
 * variables are shared by all statements of the batch. Use the connector when the statements must be assembled from
 * data.
 *
 * <p>The engine creates one delegate instance per activity and the instance keeps only its field expressions, so it is
 * safe under the job executor.
 */
abstract class AbstractCassandraDelegate implements JavaDelegate {

    protected Expression connection;
    protected Expression statement;
    protected Expression parameters;
    protected Expression values;
    protected Expression consistencyLevel;
    protected Expression serialConsistencyLevel;
    protected Expression timeout;
    protected Expression maxRows;
    protected Expression paged;
    protected Expression pagingState;
    protected Expression resultFormat;
    protected Expression allowEmpty;
    protected Expression emptyResultErrorCode;
    protected Expression statements;
    protected Expression batchType;

    protected Expression resultVariable;
    protected Expression countVariable;
    protected Expression hasMoreVariable;
    protected Expression pagingStateVariable;
    protected Expression appliedVariable;
    protected Expression existingVariable;
    protected Expression statementCountVariable;

    private final CassandraOperation operation;

    AbstractCassandraDelegate(CassandraOperation operation) {
        this.operation = operation;
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Expression> outputFields = outputFields();
        for (Map.Entry<String, Expression> e : outputFields.entrySet()) {
            if (e.getValue() != null && !operation.outputs().contains(e.getKey())) {
                throw new CassandraConnectorException(operation.connectorId() + " has no output '" + e.getKey()
                        + "'; remove the field '" + e.getKey() + "Variable' (outputs: " + operation.outputs() + ")");
            }
        }
        if (operation == CassandraOperation.SELECT && resultVariable == null) {
            throw new CassandraConnectorException("Field 'resultVariable' is required");
        }

        Map<String, Object> inputs = inputs(execution);
        Map<String, Object> explicit = new LinkedHashMap<>();
        Object map = eval(parameters, execution);
        if (map != null) {
            explicit.putAll(CassandraParameters.asMap(CassandraParameters.PARAMETERS, map));
        }
        if (operation == CassandraOperation.BATCH && inputs.get(CassandraParameters.STATEMENTS) != null) {
            inputs.put(
                    CassandraParameters.STATEMENTS,
                    batchEntries(inputs.get(CassandraParameters.STATEMENTS), explicit, execution));
            // the values now sit in the entries
            explicit = new LinkedHashMap<>();
        }
        Map<String, Object> outputs = CassandraOperations.current()
                .execute(
                        operation,
                        inputs,
                        new CassandraParameters.Lookup(explicit, execution::hasVariable, execution::getVariable));
        for (Map.Entry<String, Expression> e : outputFields.entrySet()) {
            if (e.getValue() != null) {
                execution.setVariable(CassandraParameters.text(eval(e.getValue(), execution)), outputs.get(e.getKey()));
            }
        }
    }

    private Map<String, Object> inputs(DelegateExecution execution) {
        Map<String, Object> inputs = new LinkedHashMap<>();
        put(inputs, CassandraParameters.CONNECTION, connection, false, execution);
        put(inputs, CassandraParameters.STATEMENT, statement, true, execution);
        put(inputs, CassandraParameters.VALUES, values, false, execution);
        put(inputs, CassandraParameters.CONSISTENCY_LEVEL, consistencyLevel, false, execution);
        put(inputs, CassandraParameters.SERIAL_CONSISTENCY_LEVEL, serialConsistencyLevel, false, execution);
        put(inputs, CassandraParameters.TIMEOUT, timeout, false, execution);
        put(inputs, CassandraParameters.MAX_ROWS, maxRows, false, execution);
        put(inputs, CassandraParameters.PAGED, paged, false, execution);
        put(inputs, CassandraParameters.PAGING_STATE, pagingState, false, execution);
        put(inputs, CassandraParameters.RESULT_FORMAT, resultFormat, false, execution);
        put(inputs, CassandraParameters.ALLOW_EMPTY, allowEmpty, false, execution);
        put(inputs, CassandraParameters.EMPTY_RESULT_ERROR_CODE, emptyResultErrorCode, false, execution);
        put(inputs, CassandraParameters.STATEMENTS, statements, true, execution);
        put(inputs, CassandraParameters.BATCH_TYPE, batchType, false, execution);
        return inputs;
    }

    /**
     * The entries of the batch from its literal text: one per statement, each with the values of its markers, taken from
     * the {@code parameters} map first and else from the process variable of the same name.
     */
    private static List<Map<String, Object>> batchEntries(
            Object text, Map<String, Object> explicit, DelegateExecution execution) {
        if (!(text instanceof String cql)) {
            throw new CassandraConnectorException("Field 'statements' must be literal CQL text with the statements"
                    + " of the batch separated by ';'");
        }
        Map<String, Object> byInternal = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : explicit.entrySet()) {
            if (byInternal.put(internalName(e.getKey()), e.getValue()) != null) {
                throw new CassandraConnectorException(
                        "Parameter '" + e.getKey() + "' is given twice (CQL names are case-insensitive)");
            }
        }
        Set<String> used = new LinkedHashSet<>();
        List<Map<String, Object>> entries = new ArrayList<>();
        for (String statement : CqlMarkers.split(cql)) {
            Map<String, Object> values = new LinkedHashMap<>();
            Set<String> own = new LinkedHashSet<>();
            for (String written : CqlMarkers.scan(statement).named()) {
                String internal = internalName(written);
                used.add(internal);
                if (!own.add(internal)) {
                    continue;
                }
                if (byInternal.containsKey(internal)) {
                    values.put(written, byInternal.get(internal));
                } else if (execution.hasVariable(written)) {
                    values.put(written, execution.getVariable(written));
                } else {
                    throw new CassandraConnectorException("Parameter '" + written + "' (marker :" + written
                            + ") has no value; give it in 'parameters' or as a process variable");
                }
            }
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put(CassandraParameters.STATEMENT, statement);
            if (!values.isEmpty()) {
                entry.put(CassandraParameters.PARAMETERS, values);
            }
            entries.add(entry);
        }
        List<String> unused = new ArrayList<>();
        for (String key : explicit.keySet()) {
            if (!used.contains(internalName(key))) {
                unused.add(key);
            }
        }
        if (!unused.isEmpty()) {
            throw new CassandraConnectorException(
                    "Parameters " + unused + " are given, but no statement of the batch has such a :name marker");
        }
        return entries;
    }

    private static String internalName(String written) {
        try {
            return CqlIdentifier.fromCql(written).asInternal();
        } catch (IllegalArgumentException e) {
            throw new CassandraConnectorException("A parameter or marker name is not a valid CQL identifier");
        }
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
            throw new CassandraConnectorException("Field '" + name + "' must be literal CQL text, not an expression:"
                    + " pass data through :name markers and 'parameters' instead of building the statement from it");
        }
        Object value = eval(field, execution);
        if (value == null) {
            return;
        }
        inputs.put(name, value);
    }

    private Map<String, Expression> outputFields() {
        Map<String, Expression> fields = new LinkedHashMap<>();
        fields.put(CassandraParameters.RESULT, resultVariable);
        fields.put(CassandraParameters.COUNT, countVariable);
        fields.put(CassandraParameters.HAS_MORE, hasMoreVariable);
        fields.put(CassandraParameters.PAGING_STATE, pagingStateVariable);
        fields.put(CassandraParameters.APPLIED, appliedVariable);
        fields.put(CassandraParameters.EXISTING, existingVariable);
        fields.put(CassandraParameters.STATEMENT_COUNT, statementCountVariable);
        return fields;
    }

    private static Object eval(Expression expression, DelegateExecution execution) {
        return expression == null ? null : expression.getValue(execution);
    }
}
