/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.neo4j;

import io.github.kthoms.operaton.connector.neo4j.internal.LongText;
import io.github.kthoms.operaton.connector.neo4j.internal.ParameterConverter;
import io.github.kthoms.operaton.connector.neo4j.internal.RedactedCause;
import io.github.kthoms.operaton.connector.neo4j.internal.ValueConverter;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.neo4j.driver.Query;
import org.neo4j.driver.Record;
import org.neo4j.driver.SessionConfig;
import org.neo4j.driver.TransactionConfig;
import org.neo4j.driver.async.AsyncSession;
import org.neo4j.driver.async.ResultCursor;
import org.neo4j.driver.exceptions.ConnectionReadTimeoutException;
import org.neo4j.driver.exceptions.Neo4jException;
import org.neo4j.driver.exceptions.ServiceUnavailableException;
import org.neo4j.driver.exceptions.SessionExpiredException;
import org.neo4j.driver.summary.SummaryCounters;
import org.operaton.bpm.engine.delegate.BpmnError;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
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
        if (timeout.isZero()) {
            throw new Neo4jConnectorException("'timeout' must be positive: 0 (the server's own timeout) is refused,"
                    + " because the call could then not be bounded");
        }
        if (timeout.compareTo(connection.callTimeout()) > 0) {
            throw new Neo4jConnectorException("'timeout' (" + timeout + ") is longer than the call-timeout ("
                    + connection.callTimeout() + ") of connection '" + connection.name()
                    + "'; raise call-timeout or ask for less");
        }
        Integer maxRows = Neo4jParameters.integer(Neo4jParameters.MAX_ROWS, inputs.get(Neo4jParameters.MAX_ROWS));
        int limit = maxRows == null ? connection.defaultMaxRows() : maxRows;
        if (limit < 1 || limit > connection.maxRowsLimit()) {
            throw new Neo4jConnectorException("'maxRows' must be between 1 and " + connection.maxRowsLimit()
                    + " (max-rows-limit of connection '" + connection.name() + "'), was " + limit);
        }
        // before the call: a parameter that has no Neo4j type fails here, with nothing sent
        Map<String, Object> converted = ParameterConverter.convert(parameters);

        TransactionConfig transaction =
                TransactionConfig.builder().withTimeout(timeout).build();
        SessionConfig.Builder sessionConfig = SessionConfig.builder();
        if (database != null) {
            sessionConfig.withDatabase(database);
        }
        ValueConverter converter = new ValueConverter(connection.maxDepth(), connection.maxValues());
        AsyncSession session = connection.driver().session(AsyncSession.class, sessionConfig.build());
        Call call = new Call(operation, connection, database, session);
        try {
            Query query = new Query(text, converted);
            return switch (operation) {
                case QUERY -> query(call, query, transaction, limit, inputs, converter);
                case VALUE -> value(call, query, transaction, inputs, converter, longTextAsObjectValue);
                case WRITE -> write(call, query, transaction, limit, converter);
            };
        } catch (Neo4jException e) {
            throw failure(operation, connection, database, e);
        } finally {
            call.close();
        }
    }

    /**
     * One call in flight: waits for the driver under the client-side deadline of the connection and closes the
     * session, without waiting for the server, when the deadline passes.
     */
    private record Call(
            Neo4jOperation operation,
            Neo4jDriverRegistry.Connection connection,
            String database,
            AsyncSession session) {

        <T> T await(CompletionStage<T> stage) {
            CompletableFuture<T> future = stage.toCompletableFuture();
            Duration deadline = connection.callTimeout();
            try {
                return future.get(deadline.toNanos(), TimeUnit.NANOSECONDS);
            } catch (TimeoutException e) {
                future.cancel(true);
                close();
                StringBuilder message = new StringBuilder(operation.connectorId())
                        .append(" on connection '")
                        .append(connection.name())
                        .append("'")
                        .append(database == null ? "" : ", database " + database)
                        .append(" did not finish within the call-timeout of ")
                        .append(deadline)
                        .append(" and was abandoned");
                if (operation == Neo4jOperation.WRITE) {
                    message.append(", so the write may or may not have been committed");
                }
                throw new Neo4jConnectorException(message.toString(), e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                future.cancel(true);
                close();
                throw new Neo4jConnectorException(
                        operation.connectorId() + " on connection '" + connection.name()
                                + "' was interrupted"
                                + (operation == Neo4jOperation.WRITE
                                        ? ", so the write may or may not have been committed"
                                        : ""),
                        e);
            } catch (ExecutionException e) {
                Throwable cause = e.getCause();
                while (cause instanceof CompletionException && cause.getCause() != null) {
                    cause = cause.getCause();
                }
                if (cause instanceof Neo4jException || cause instanceof Neo4jConnectorException) {
                    throw (RuntimeException) cause;
                }
                if (cause instanceof RuntimeException runtime) {
                    throw new Neo4jConnectorException(
                            operation.connectorId() + " on connection '" + connection.name() + "' failed",
                            new RedactedCause(runtime));
                }
                if (cause instanceof Error error) {
                    throw error;
                }
                throw new Neo4jConnectorException(
                        operation.connectorId() + " on connection '" + connection.name() + "' failed",
                        new RedactedCause(cause));
            }
        }

        /** Closes the session without waiting; idempotent for the driver. */
        void close() {
            session.closeAsync().whenComplete((ignored, error) -> {
                if (error != null) {
                    LOG.debug(
                            "{} on connection '{}': closing the session failed",
                            operation.connectorId(),
                            connection.name(),
                            error);
                }
            });
        }
    }

    // ------------------------------------------------------------------ operations

    private static Map<String, Object> query(
            Call call,
            Query query,
            TransactionConfig transaction,
            int limit,
            Map<String, Object> in,
            ValueConverter converter) {
        boolean truncate = Neo4jParameters.bool(Neo4jParameters.TRUNCATE, in.get(Neo4jParameters.TRUNCATE), false);
        String errorCode = Neo4jParameters.text(in.get(Neo4jParameters.EMPTY_RESULT_ERROR_CODE));
        Fetched fetched = call.await(call.session()
                .executeReadAsync(tx -> tx.runAsync(query).thenCompose(cursor -> fetch(cursor, limit)), transaction));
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
            Call call,
            Query query,
            TransactionConfig transaction,
            Map<String, Object> in,
            ValueConverter converter,
            boolean longTextAsObjectValue) {
        Neo4jDriverRegistry.Connection connection = call.connection();
        boolean allowEmpty =
                Neo4jParameters.bool(Neo4jParameters.ALLOW_EMPTY, in.get(Neo4jParameters.ALLOW_EMPTY), false);
        String errorCode = Neo4jParameters.text(in.get(Neo4jParameters.EMPTY_RESULT_ERROR_CODE));
        Fetched fetched = call.await(call.session()
                .executeReadAsync(tx -> tx.runAsync(query).thenCompose(cursor -> fetch(cursor, 1)), transaction));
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
            Call call, Query query, TransactionConfig transaction, int limit, ValueConverter converter) {
        Neo4jDriverRegistry.Connection connection = call.connection();
        Neo4jOperation operation = call.operation();
        Written written = call.await(call.session()
                .executeWriteAsync(
                        tx -> tx.runAsync(query)
                                .thenCompose(cursor -> fetch(cursor, limit)
                                        .thenCompose(fetched -> cursor.consumeAsync()
                                                .thenApply(summary ->
                                                        new Written(fetched, counters(summary.counters()))))),
                        transaction));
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
        ProcessEngineConfigurationImpl configuration = Neo4jConnectors.activeConfiguration();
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

    /** Reads at most {@code limit} rows (one more tells whether there were more); the rest is left to the server. */
    private static CompletionStage<Fetched> fetch(ResultCursor cursor, int limit) {
        List<String> columns = List.copyOf(cursor.keys());
        List<Record> rows = new ArrayList<>();
        CompletableFuture<Boolean> more = new CompletableFuture<>();
        pump(cursor, limit, rows, more);
        return more.thenApply(m -> new Fetched(columns, rows, m));
    }

    /** Takes the rows one by one; a loop over the rows already buffered keeps the stack flat. */
    private static void pump(ResultCursor cursor, int limit, List<Record> rows, CompletableFuture<Boolean> more) {
        try {
            while (true) {
                CompletableFuture<Record> next = cursor.nextAsync().toCompletableFuture();
                if (!next.isDone()) {
                    next.whenComplete((record, error) -> {
                        if (error != null) {
                            more.completeExceptionally(error);
                        } else if (take(record, limit, rows, more)) {
                            pump(cursor, limit, rows, more);
                        }
                    });
                    return;
                }
                if (!take(next.join(), limit, rows, more)) {
                    return;
                }
            }
        } catch (RuntimeException e) {
            more.completeExceptionally(e);
        }
    }

    /** Returns whether to read on. */
    private static boolean take(Record record, int limit, List<Record> rows, CompletableFuture<Boolean> more) {
        if (record == null) {
            more.complete(false);
            return false;
        }
        if (rows.size() == limit) {
            more.complete(true);
            return false;
        }
        rows.add(record);
        return true;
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
     * The driver exception is logged at DEBUG and chained as a {@link RedactedCause}: its stack trace and its
     * class and status code, without its message.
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
        return new Neo4jConnectorException(message.toString(), code, new RedactedCause(e));
    }
}
