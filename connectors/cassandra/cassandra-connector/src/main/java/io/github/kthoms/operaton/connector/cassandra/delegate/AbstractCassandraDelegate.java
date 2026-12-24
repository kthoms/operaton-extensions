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
import java.util.Locale;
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
 * returning a map) and otherwise from the process variable of the same name (for {@code :"Name"} the variable
 * {@code Name}); a marker found in neither fails the delegate. A marker whose name contains {@code token},
 * {@code password}, {@code secret}, {@code url}, {@code username} or {@code contactpoints} (case-insensitive, ignoring {@code _}, {@code -} and {@code .}) is never
 * read from a process variable: give it in the {@code parameters} field, so a credential or an address the model does
 * not name explicitly cannot be picked up from whatever variable happens to carry that name.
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

    /** Words that keep a marker from being read from a process variable, see the class description. */
    private static final List<String> SENSITIVE_WORDS =
            List.of("token", "password", "secret", "url", "username", "contactpoints");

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

        // The names of the target variables are resolved (and checked) before anything is evaluated or sent: a write
        // to Cassandra cannot be undone, so a bad name expression must fail the task before it, never after it (a
        // retry of the job would repeat the write).
        Map<String, String> targets = new LinkedHashMap<>();
        for (Map.Entry<String, Expression> e : outputFields.entrySet()) {
            if (e.getValue() == null) {
                continue;
            }
            Object name = eval(e.getValue(), execution);
            if (name == null || name.toString().isBlank()) {
                throw new CassandraConnectorException(
                        "Field '" + e.getKey() + "Variable' evaluated to no variable name; give it a name");
            }
            targets.put(e.getKey(), name.toString());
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
                        new CassandraParameters.Lookup(
                                explicit, name -> hasVariable(execution, name), execution::getVariable));
        for (Map.Entry<String, String> target : targets.entrySet()) {
            execution.setVariable(target.getValue(), outputs.get(target.getKey()));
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
                String variable = CqlMarkers.variableName(written);
                if (byInternal.containsKey(internal)) {
                    values.put(written, byInternal.get(internal));
                } else if (hasVariable(execution, variable)) {
                    values.put(written, execution.getVariable(variable));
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

    /**
     * Whether the process variable {@code name} can supply a marker's value; a sensitive marker name fails instead (see
     * the class description).
     */
    private static boolean hasVariable(DelegateExecution execution, String name) {
        if (isSensitive(name)) {
            throw new CassandraConnectorException("Marker '" + name + "' is not read from a process variable (its name"
                    + " contains token, password, secret, url, username or contactpoints);"
                    + " give its value in the 'parameters' field");
        }
        return execution.hasVariable(name);
    }

    static boolean isSensitive(String name) {
        String normalized = name.toLowerCase(Locale.ROOT).replaceAll("[_\\-.\\s]", "");
        for (String word : SENSITIVE_WORDS) {
            if (normalized.contains(word)) {
                return true;
            }
        }
        return false;
    }

    private static String internalName(String written) {
        try {
            return CqlIdentifier.fromCql(written).asInternal();
        } catch (IllegalArgumentException e) {
            // the name comes from the model (a key of 'parameters' or a marker of the literal statement), not from data
            throw new CassandraConnectorException(
                    "The parameter or marker name '" + written + "' is not a valid CQL identifier");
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
        // a configured field is passed on even when its expression evaluates to null: the operation then refuses a
        // field it does not read, and an empty value where one is required, instead of silently taking a default
        inputs.put(name, eval(field, execution));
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
