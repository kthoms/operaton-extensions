/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.neo4j;

import io.github.kthoms.operaton.connector.neo4j.internal.LongText;
import io.github.kthoms.operaton.connector.neo4j.internal.ParameterConverter;
import io.github.kthoms.operaton.connector.neo4j.internal.ValueConverter;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.neo4j.driver.Query;
import org.neo4j.driver.Record;
import org.neo4j.driver.Result;
import org.neo4j.driver.Session;
import org.neo4j.driver.SessionConfig;
import org.neo4j.driver.TransactionConfig;
import org.neo4j.driver.exceptions.ConnectionReadTimeoutException;
import org.neo4j.driver.exceptions.Neo4jException;
import org.neo4j.driver.exceptions.ServiceUnavailableException;
import org.neo4j.driver.exceptions.SessionExpiredException;
import org.neo4j.driver.summary.SummaryCounters;
import org.operaton.bpm.engine.delegate.BpmnError;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Runs the {@link Neo4jOperation}s against the connections of a {@link Neo4jDriverRegistry}. Used by the connectors, the
 * delegates and directly from Java. Stateless apart from the registry; thread-safe.
 *
 * <p>{@code neo4j-query} and {@code neo4j-value} run in a managed <em>read</em> transaction, so the server refuses a
 * query that writes. {@code neo4j-write} runs in a managed <em>write</em> transaction; the driver may run the
 * transaction function again after a transient error, so a write must be safe to repeat (use {@code MERGE}).
 *
 * <p>After a write transaction committed, nothing fails the call any more (ERR-9): returned rows that cannot be
 * converted or exceed the row limit are logged at {@code WARN} and the row outputs are {@code null}; the
 * {@code counters} are always set.
 */
public final class Neo4jOperations {

    private static final Logger LOG = LoggerFactory.getLogger(Neo4jOperations.class);

    private final Neo4jDriverRegistry registry;

    public Neo4jOperations(Neo4jDriverRegistry registry) {
        this.registry = registry;
    }

    /** Operations on the registry of the current process engine (or the shared one). */
    public static Neo4jOperations current() {
        return new Neo4jOperations(Neo4jConnectors.current());
    }

    /** What a transaction fetched: the column names, the rows (at most the limit) and whether there were more. */
    private record Fetched(List<String> columns, List<Record> rows, boolean more) {}

    /** What a write transaction confirmed. */
    private record Written(Fetched fetched, Map<String, Object> counters) {}

    /**
     * Runs one operation.
     *
     * @param inputs the inputs, see {@link Neo4jParameters}; names the operation does not read fail
     * @param parameters the Cypher parameters ({@code $name} in the query)
     * @return the outputs of the operation, see {@link Neo4jOperation#outputs()}
     * @throws Neo4jConnectorException on invalid input and on every failure of the database
     * @throws BpmnError if an empty result was configured to raise a business error
     */
    public Map<String, Object> execute(
            Neo4jOperation operation, Map<String, Object> inputs, Map<String, Object> parameters) {
        return execute(operation, inputs, parameters, false);
    }

    /**
     * Runs one operation like {@link #execute(Neo4jOperation, Map, Map)}.
     *
     * @param longTextAsObjectValue what a {@code neo4j-value} text longer than the connection's
     *     {@code string-variable-limit} becomes: {@code true} a JSON object value (the delegates, which set typed
     *     values), {@code false} a failure inside an engine command (the connector's output mapping hands the engine
     *     the plain text, which the variable column cannot hold)
     */
    public Map<String, Object> execute(
            Neo4jOperation operation,
            Map<String, Object> inputs,
            Map<String, Object> parameters,
            boolean longTextAsObjectValue) {
        for (Map.Entry<String, Object> input : inputs.entrySet()) {
            if (Neo4jParameters.isKnownInput(input.getKey()) && !operation.reads(input.getKey())) {
                throw new Neo4jConnectorException(
                        "Input '" + input.getKey() + "' is not used by " + operation.connectorId());
            }
        }
        String text = Neo4jParameters.text(inputs.get(Neo4jParameters.QUERY));
        if (text == null || text.isBlank()) {
            throw new Neo4jConnectorException("Input 'query' is required for " + operation.connectorId());
        }
        Neo4jDriverRegistry.Connection connection =
                registry.connection(Neo4jParameters.text(inputs.get(Neo4jParameters.CONNECTION)));
        String database = Neo4jParameters.text(inputs.get(Neo4jParameters.DATABASE));
        if (database == null || database.isBlank()) {
            database = connection.database();
        }
        Duration requested = Neo4jParameters.timeout(inputs.get(Neo4jParameters.TIMEOUT));
        Duration timeout = requested == null ? connection.defaultTimeout() : requested;
        Integer maxRows = Neo4jParameters.integer(Neo4jParameters.MAX_ROWS, inputs.get(Neo4jParameters.MAX_ROWS));
        int limit = maxRows == null ? connection.defaultMaxRows() : maxRows;
        if (limit < 1 || limit > connection.maxRowsLimit()) {
            throw new Neo4jConnectorException("'maxRows' must be between 1 and " + connection.maxRowsLimit()
                    + " (max-rows-limit of connection '" + connection.name() + "'), was " + limit);
        }
        // before the call: a parameter that has no Neo4j type fails here, with nothing sent
        Map<String, Object> converted = ParameterConverter.convert(parameters);

        TransactionConfig.Builder tx = TransactionConfig.builder();
        if (!timeout.isZero()) {
            tx.withTimeout(timeout);
        }
        TransactionConfig transaction = tx.build();
        SessionConfig.Builder sessionConfig = SessionConfig.builder();
        if (database != null) {
            sessionConfig.withDatabase(database);
        }
        ValueConverter converter = new ValueConverter(connection.maxDepth(), connection.maxValues());
        try (Session session = connection.driver().session(sessionConfig.build())) {
            Query query = new Query(text, converted);
            return switch (operation) {
                case QUERY -> query(session, query, transaction, limit, inputs, converter);
                case VALUE -> value(session, query, transaction, inputs, converter, connection, longTextAsObjectValue);
                case WRITE -> write(session, query, transaction, limit, connection, operation, converter);
            };
        } catch (Neo4jException e) {
            throw failure(operation, connection, database, e);
        }
    }

    // ------------------------------------------------------------------ operations

    private static Map<String, Object> query(
            Session session,
            Query query,
            TransactionConfig transaction,
            int limit,
            Map<String, Object> in,
            ValueConverter converter) {
        boolean truncate = Neo4jParameters.bool(Neo4jParameters.TRUNCATE, in.get(Neo4jParameters.TRUNCATE), false);
        String errorCode = Neo4jParameters.text(in.get(Neo4jParameters.EMPTY_RESULT_ERROR_CODE));
        Fetched fetched = session.executeRead(tx -> fetch(tx.run(query), limit), transaction);
        if (fetched.rows().isEmpty() && errorCode != null && !errorCode.isBlank()) {
            throw new BpmnError(errorCode, "The query returned no rows");
        }
        if (fetched.more() && !truncate) {
            throw new Neo4jConnectorException("The query returned more than " + limit
                    + " rows; raise maxRows, or set truncate=true to keep the first " + limit);
        }
        return rows(fetched, converter);
    }

    private static Map<String, Object> value(
            Session session,
            Query query,
            TransactionConfig transaction,
            Map<String, Object> in,
            ValueConverter converter,
            Neo4jDriverRegistry.Connection connection,
            boolean longTextAsObjectValue) {
        boolean allowEmpty =
                Neo4jParameters.bool(Neo4jParameters.ALLOW_EMPTY, in.get(Neo4jParameters.ALLOW_EMPTY), false);
        String errorCode = Neo4jParameters.text(in.get(Neo4jParameters.EMPTY_RESULT_ERROR_CODE));
        Fetched fetched = session.executeRead(tx -> fetch(tx.run(query), 1), transaction);
        if (fetched.columns().size() != 1) {
            throw new Neo4jConnectorException("neo4j-value expects a query with exactly one column, but it returns "
                    + fetched.columns().size());
        }
        if (fetched.more()) {
            throw new Neo4jConnectorException("neo4j-value expects one row, but the query returned more");
        }
        Map<String, Object> outputs = new LinkedHashMap<>();
        if (fetched.rows().isEmpty()) {
            if (errorCode != null && !errorCode.isBlank()) {
                throw new BpmnError(errorCode, "The query returned no rows");
            }
            if (!allowEmpty) {
                throw new Neo4jConnectorException(
                        "neo4j-value expects one row, but the query returned none; set allowEmpty=true to accept that");
            }
            outputs.put(Neo4jParameters.VALUE, null);
            return outputs;
        }
        Object value = converter.value(fetched.rows().get(0).get(0));
        outputs.put(Neo4jParameters.VALUE, storable(value, connection, longTextAsObjectValue));
        return outputs;
    }

    private Map<String, Object> write(
            Session session,
            Query query,
            TransactionConfig transaction,
            int limit,
            Neo4jDriverRegistry.Connection connection,
            Neo4jOperation operation,
            ValueConverter converter) {
        Written written = session.executeWrite(
                tx -> {
                    Result result = tx.run(query);
                    Fetched fetched = fetch(result, limit);
                    SummaryCounters counters = result.consume().counters();
                    return new Written(fetched, counters(counters));
                },
                transaction);
        // The transaction is committed: from here on nothing fails the call (a retry would apply the write again).
        Map<String, Object> outputs = new LinkedHashMap<>();
        outputs.put(Neo4jParameters.COUNTERS, written.counters());
        try {
            Map<String, Object> shaped = rows(written.fetched(), converter);
            if (written.fetched().more()) {
                LOG.warn(
                        "{} on connection '{}': the committed write returned more than {} rows; the first {} are kept",
                        operation.connectorId(),
                        connection.name(),
                        limit,
                        limit);
            }
            outputs.putAll(shaped);
        } catch (RuntimeException e) {
            LOG.warn(
                    "{} on connection '{}' committed ({}), but its returned rows cannot be mapped ({}); the outputs"
                            + " result, count, truncated and columns are not set (detail at DEBUG)",
                    operation.connectorId(),
                    connection.name(),
                    written.counters(),
                    e.getClass().getName());
            LOG.debug(
                    "{} on connection '{}': the returned rows of a committed write failed to map",
                    operation.connectorId(),
                    connection.name(),
                    e);
            outputs.put(Neo4jParameters.RESULT, null);
            outputs.put(Neo4jParameters.COUNT, null);
            outputs.put(Neo4jParameters.TRUNCATED, null);
            outputs.put(Neo4jParameters.COLUMNS, null);
        }
        return outputs;
    }

    // ------------------------------------------------------------------ helpers

    /**
     * A text longer than the connection's string-variable-limit (CFG-9): a JSON object value for a caller that sets
     * typed values, otherwise a failure, because the engine would store the plain text and fail at flush time with a
     * database error. Outside an engine command nothing is stored as a variable, so the text stays as it is.
     */
    private static Object storable(Object value, Neo4jDriverRegistry.Connection connection, boolean asObjectValue) {
        if (!(value instanceof String text) || text.length() <= connection.stringVariableLimit()) {
            return value;
        }
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            // Operaton 2.0 and 2.1 return null without a command, 2.2 throws; both mean "no engine"
            return value;
        }
        if (configuration == null) {
            return value;
        }
        if (asObjectValue) {
            return LongText.textValue(text, connection.stringVariableLimit(), configuration);
        }
        throw new Neo4jConnectorException("neo4j-value returned a text of " + text.length()
                + " characters, more than the string-variable-limit (" + connection.stringVariableLimit()
                + ") of connection '" + connection.name() + "', which a process variable cannot hold. Use the"
                + " Neo4jValueDelegate (it stores such a text as a JSON object value), shorten the text in the"
                + " query, or raise string-variable-limit (at most " + LongText.MAX_STRING_VARIABLE_LIMIT + ")");
    }

    /** Reads at most {@code limit} rows, then the rest is discarded so the statement completes. */
    private static Fetched fetch(Result result, int limit) {
        List<String> columns = List.copyOf(result.keys());
        List<Record> rows = new ArrayList<>();
        boolean more = false;
        while (result.hasNext()) {
            if (rows.size() == limit) {
                more = true;
                break;
            }
            rows.add(result.next());
        }
        return new Fetched(columns, rows, more);
    }

    private static Map<String, Object> rows(Fetched fetched, ValueConverter converter) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Record record : fetched.rows()) {
            rows.add(converter.row(record));
        }
        Map<String, Object> outputs = new LinkedHashMap<>();
        outputs.put(Neo4jParameters.RESULT, rows);
        outputs.put(Neo4jParameters.COUNT, rows.size());
        outputs.put(Neo4jParameters.TRUNCATED, fetched.more());
        outputs.put(Neo4jParameters.COLUMNS, new ArrayList<>(fetched.columns()));
        return outputs;
    }

    private static Map<String, Object> counters(SummaryCounters c) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("nodesCreated", c.nodesCreated());
        map.put("nodesDeleted", c.nodesDeleted());
        map.put("relationshipsCreated", c.relationshipsCreated());
        map.put("relationshipsDeleted", c.relationshipsDeleted());
        map.put("propertiesSet", c.propertiesSet());
        map.put("labelsAdded", c.labelsAdded());
        map.put("labelsRemoved", c.labelsRemoved());
        map.put("indexesAdded", c.indexesAdded());
        map.put("indexesRemoved", c.indexesRemoved());
        map.put("constraintsAdded", c.constraintsAdded());
        map.put("constraintsRemoved", c.constraintsRemoved());
        map.put("containsUpdates", c.containsUpdates());
        return map;
    }

    /**
     * The failure for a database error. The message holds the status code only: the database's own message can quote
     * property values (a constraint violation names the duplicate value), and a message lands in the engine history.
     * The driver exception is logged at DEBUG and is not chained.
     */
    private static Neo4jConnectorException failure(
            Neo4jOperation operation, Neo4jDriverRegistry.Connection connection, String database, Neo4jException e) {
        LOG.debug("{} on connection '{}' failed", operation.connectorId(), connection.name(), e);
        String code = e.code();
        StringBuilder message = new StringBuilder(operation.connectorId())
                .append(" on connection '")
                .append(connection.name())
                .append("'")
                .append(database == null ? "" : ", database " + database)
                .append(" failed (")
                .append(code == null ? e.getClass().getSimpleName() : code)
                .append(")");
        if (operation == Neo4jOperation.WRITE
                && (e instanceof ServiceUnavailableException
                        || e instanceof SessionExpiredException
                        || e instanceof ConnectionReadTimeoutException)) {
            message.append(": the connection was lost, so the write may or may not have been committed");
        }
        return new Neo4jConnectorException(message.toString(), code, null);
    }
}
