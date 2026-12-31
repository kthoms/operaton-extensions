/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr.delegate;

import io.github.kthoms.operaton.connector.solr.SolrConnectorException;
import io.github.kthoms.operaton.connector.solr.SolrOperation;
import io.github.kthoms.operaton.connector.solr.SolrOperations;
import io.github.kthoms.operaton.connector.solr.SolrParameters;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.Expression;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Base of the Solr delegates. Configure them with {@code operaton:field}; the fields are the inputs of the matching
 * connector (see the README) plus {@code <output>Variable} fields that name the process variable for an output
 * ({@code resultVariable}, {@code numFoundVariable}, {@code countVariable}, {@code facetsVariable},
 * {@code facetQueryCountsVariable}). A field the operation does not read makes the delegate fail; {@code solr-query}
 * needs at least one output variable.
 *
 * <p>The query fields ({@code query}, {@code filterQueries}, {@code facetQueries}, {@code sort}, {@code fields},
 * {@code facetFields}) must be literal text: query text
 * taken from an expression (and so possibly built from user input) is refused, so process data cannot be spliced into
 * a query. Values reach the query as request parameters ({@code $name} in local parameters, e.g.
 * {@code {!term f=checksum v=$p_checksum}}), taken only from the {@code parameters} field (an expression returning a
 * map). The delegate reads no other process variable and leaves every local variable alone.
 *
 * <p>The names of the output variables are resolved before Solr is called. After {@code solr-add} was confirmed, a
 * failure to set {@code countVariable} is logged at {@code WARN} and does not fail the task (ERR-9: a job retry would
 * write again).
 *
 * <p>The engine creates one delegate instance per activity and the instance keeps only its field expressions, so it is
 * safe under the job executor.
 */
abstract class AbstractSolrDelegate implements JavaDelegate {

    private static final Logger LOG = LoggerFactory.getLogger(AbstractSolrDelegate.class);

    /** Inputs in which Solr parses query syntax, function queries or local parameters: never an expression. */
    private static final Set<String> LITERAL_ONLY = Set.of(
            SolrParameters.QUERY,
            SolrParameters.FILTER_QUERIES,
            SolrParameters.FACET_QUERIES,
            SolrParameters.SORT,
            SolrParameters.FIELDS,
            SolrParameters.FACET_FIELDS);

    protected Expression connection;
    protected Expression collection;
    protected Expression document;
    protected Expression documents;
    protected Expression commit;
    protected Expression commitWithin;
    protected Expression id;
    protected Expression update;
    protected Expression version;
    protected Expression ids;
    protected Expression query;
    protected Expression parameters;
    protected Expression filterQueries;
    protected Expression fields;
    protected Expression sort;
    protected Expression start;
    protected Expression rows;
    protected Expression facetFields;
    protected Expression facetQueries;
    protected Expression facetLimit;
    protected Expression facetMinCount;
    protected Expression resultFormat;
    protected Expression allowEmpty;
    protected Expression resultAs;

    protected Expression resultVariable;
    protected Expression numFoundVariable;
    protected Expression countVariable;
    protected Expression facetsVariable;
    protected Expression facetQueryCountsVariable;

    private final SolrOperation operation;

    AbstractSolrDelegate(SolrOperation operation) {
        this.operation = operation;
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Expression> outputFields = outputFields();
        for (Map.Entry<String, Expression> e : outputFields.entrySet()) {
            if (e.getValue() != null && !operation.outputs().contains(e.getKey())) {
                throw new SolrConnectorException(operation.connectorId() + " has no output '" + e.getKey()
                        + "'; remove the field '" + e.getKey() + "Variable' (outputs: " + operation.outputs() + ")");
            }
        }
        if (operation == SolrOperation.QUERY && outputFields.values().stream().allMatch(field -> field == null)) {
            throw new SolrConnectorException("solr-query needs at least one output variable field, e.g."
                    + " 'resultVariable' or 'numFoundVariable'");
        }
        if (facetsVariable != null && facetFields == null) {
            throw new SolrConnectorException(
                    "'facetsVariable' needs the field 'facetFields'; without it the variable would be set to null");
        }
        if (facetQueryCountsVariable != null && facetQueries == null) {
            throw new SolrConnectorException("'facetQueryCountsVariable' needs the field 'facetQueries'; without it the"
                    + " variable would be set to null");
        }
        Map<String, Expression> inputFields = inputFields();
        // before anything is evaluated: an expression can have side effects, so it is refused unevaluated
        for (String name : LITERAL_ONLY) {
            Expression field = inputFields.get(name);
            if (field != null && !field.isLiteralText()) {
                throw new SolrConnectorException("Field '" + name + "' must be literal query text, not an expression."
                        + " Pass process data as request parameters in the 'parameters' field and reference them as"
                        + " $p_name, e.g. {!term f=checksum v=$p_checksum}");
            }
        }

        // the target variable names are resolved (and checked) before Solr is called: a write cannot be undone, so a
        // bad expression must fail the task before it is sent
        Map<String, String> targets = new LinkedHashMap<>();
        for (Map.Entry<String, Expression> e : outputFields.entrySet()) {
            if (e.getValue() == null) {
                continue;
            }
            Object name = e.getValue().getValue(execution);
            if (name == null || name.toString().isBlank()) {
                throw new SolrConnectorException(
                        "Field '" + e.getKey() + "Variable' evaluated to no variable name; give it a name");
            }
            targets.put(e.getKey(), name.toString());
        }

        Map<String, Object> inputs = new LinkedHashMap<>();
        for (Map.Entry<String, Expression> e : inputFields.entrySet()) {
            if (e.getValue() == null) {
                continue;
            }
            Object value = e.getValue().getValue(execution);
            if (value == null) {
                throw new SolrConnectorException(
                        "Field '" + e.getKey() + "' evaluated to null; give it a value or remove the field");
            }
            inputs.put(e.getKey(), value);
        }

        Map<String, Object> outputs = SolrOperations.current().execute(operation, inputs);
        for (Map.Entry<String, String> target : targets.entrySet()) {
            Object value = outputs.get(target.getKey());
            if (operation.write()) {
                try {
                    execution.setVariable(target.getValue(), value);
                } catch (RuntimeException e) {
                    // ERR-9: Solr has the write; failing now would make a job retry send it again
                    LOG.warn(
                            "{} was applied, but variable '{}' could not be set ({}); the variable is not set and the"
                                    + " task goes on",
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

    private Map<String, Expression> inputFields() {
        Map<String, Expression> f = new LinkedHashMap<>();
        f.put(SolrParameters.CONNECTION, connection);
        f.put(SolrParameters.COLLECTION, collection);
        f.put(SolrParameters.DOCUMENT, document);
        f.put(SolrParameters.DOCUMENTS, documents);
        f.put(SolrParameters.COMMIT, commit);
        f.put(SolrParameters.COMMIT_WITHIN, commitWithin);
        f.put(SolrParameters.ID, id);
        f.put(SolrParameters.UPDATE, update);
        f.put(SolrParameters.VERSION, version);
        f.put(SolrParameters.IDS, ids);
        f.put(SolrParameters.QUERY, query);
        f.put(SolrParameters.PARAMETERS, parameters);
        f.put(SolrParameters.FILTER_QUERIES, filterQueries);
        f.put(SolrParameters.FIELDS, fields);
        f.put(SolrParameters.SORT, sort);
        f.put(SolrParameters.START, start);
        f.put(SolrParameters.ROWS, rows);
        f.put(SolrParameters.FACET_FIELDS, facetFields);
        f.put(SolrParameters.FACET_QUERIES, facetQueries);
        f.put(SolrParameters.FACET_LIMIT, facetLimit);
        f.put(SolrParameters.FACET_MIN_COUNT, facetMinCount);
        f.put(SolrParameters.RESULT_FORMAT, resultFormat);
        f.put(SolrParameters.ALLOW_EMPTY, allowEmpty);
        f.put(SolrParameters.RESULT_AS, resultAs);
        return f;
    }

    private Map<String, Expression> outputFields() {
        Map<String, Expression> f = new LinkedHashMap<>();
        f.put(SolrParameters.RESULT, resultVariable);
        f.put(SolrParameters.NUM_FOUND, numFoundVariable);
        f.put(SolrParameters.COUNT, countVariable);
        f.put(SolrParameters.FACETS, facetsVariable);
        f.put(SolrParameters.FACET_QUERY_COUNTS, facetQueryCountsVariable);
        return f;
    }
}
