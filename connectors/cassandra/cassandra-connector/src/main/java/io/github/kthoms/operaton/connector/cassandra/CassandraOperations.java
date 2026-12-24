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
package io.github.kthoms.operaton.connector.cassandra;

import com.datastax.oss.driver.api.core.AllNodesFailedException;
import com.datastax.oss.driver.api.core.ConsistencyLevel;
import com.datastax.oss.driver.api.core.CqlIdentifier;
import com.datastax.oss.driver.api.core.CqlSession;
import com.datastax.oss.driver.api.core.DefaultConsistencyLevel;
import com.datastax.oss.driver.api.core.DriverException;
import com.datastax.oss.driver.api.core.DriverTimeoutException;
import com.datastax.oss.driver.api.core.cql.BatchStatementBuilder;
import com.datastax.oss.driver.api.core.cql.BatchType;
import com.datastax.oss.driver.api.core.cql.BatchableStatement;
import com.datastax.oss.driver.api.core.cql.BoundStatementBuilder;
import com.datastax.oss.driver.api.core.cql.ColumnDefinition;
import com.datastax.oss.driver.api.core.cql.ColumnDefinitions;
import com.datastax.oss.driver.api.core.cql.DefaultBatchType;
import com.datastax.oss.driver.api.core.cql.PagingState;
import com.datastax.oss.driver.api.core.cql.PreparedStatement;
import com.datastax.oss.driver.api.core.cql.ResultSet;
import com.datastax.oss.driver.api.core.cql.Row;
import com.datastax.oss.driver.api.core.cql.SimpleStatement;
import com.datastax.oss.driver.api.core.cql.SimpleStatementBuilder;
import com.datastax.oss.driver.api.core.cql.Statement;
import com.datastax.oss.driver.api.core.cql.StatementBuilder;
import com.datastax.oss.driver.api.core.servererrors.ReadTimeoutException;
import com.datastax.oss.driver.api.core.servererrors.UnavailableException;
import com.datastax.oss.driver.api.core.servererrors.WriteTimeoutException;
import com.datastax.oss.driver.api.core.type.codec.registry.CodecRegistry;
import io.github.kthoms.operaton.connector.cassandra.internal.CqlMarkers;
import io.github.kthoms.operaton.connector.cassandra.internal.CqlValues;
import io.github.kthoms.operaton.connector.cassandra.internal.RedactedCause;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.operaton.bpm.engine.delegate.BpmnError;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Runs the {@link CassandraOperation}s against the connections of a {@link CassandraSessionRegistry}. Used by the
 * connectors, the delegates and directly from Java. Stateless apart from the registry; thread-safe.
 *
 * <p>Values reach the server as bound variables of a prepared statement, converted to the CQL type the statement
 * declares for them (see {@link CqlValues}); they are never part of the statement text. A statement without markers is
 * sent as it is, which also allows DDL.
 *
 * <p>One time limit covers the whole call: the {@code timeout} input (else the connection's {@code default-timeout})
 * starts when the call starts, and preparing each statement, executing it and fetching each further page get only what
 * is left of it (see {@link CallDeadline}).
 */
public final class CassandraOperations {

    private static final Logger LOG = LoggerFactory.getLogger(CassandraOperations.class);
    private static final String APPLIED_COLUMN = "[applied]";

    private final CassandraSessionRegistry registry;

    public CassandraOperations(CassandraSessionRegistry registry) {
        this.registry = registry;
    }

    /** Operations on the registry of the current process engine (or the shared one). */
    public static CassandraOperations current() {
        return new CassandraOperations(CassandraConnectors.current());
    }

    /** Request settings of one call; the time limit is set on each request from the deadline when it is sent. */
    private record Settings(
            CallDeadline deadline, ConsistencyLevel consistency, ConsistencyLevel serialConsistency, Integer pageSize) {

        Settings withPageSize(int size) {
            return new Settings(deadline, consistency, serialConsistency, size);
        }

        void apply(StatementBuilder<?, ?> builder) {
            if (consistency != null) {
                builder.setConsistencyLevel(consistency);
            }
            if (serialConsistency != null) {
                builder.setSerialConsistencyLevel(serialConsistency);
            }
            if (pageSize != null) {
                builder.setPageSize(pageSize);
            }
        }
    }

    /**
     * Runs one operation.
     *
     * @param inputs the inputs, see {@link CassandraParameters}; names the operation does not read fail
     * @param parameters values of the named markers ({@code :name}) of the statement
     * @return the outputs of the operation, see {@link CassandraOperation#outputs()}
     * @throws CassandraConnectorException on invalid input and on every failure of the database
     * @throws BpmnError if an empty result was configured to raise a business error
     */
    public Map<String, Object> execute(
            CassandraOperation operation, Map<String, Object> inputs, CassandraParameters.Lookup parameters) {
        for (Map.Entry<String, Object> input : inputs.entrySet()) {
            if (CassandraParameters.isKnownInput(input.getKey()) && !operation.reads(input.getKey())) {
                throw new CassandraConnectorException(
                        "Input '" + input.getKey() + "' is not used by " + operation.connectorId());
            }
        }
        CassandraSessionRegistry.Connection connection = registry.connection(connectionName(inputs));
        Duration timeout =
                CassandraParameters.seconds(CassandraParameters.TIMEOUT, inputs.get(CassandraParameters.TIMEOUT));
        ConsistencyLevel consistency =
                level(inputs, CassandraParameters.CONSISTENCY_LEVEL, connection.defaultConsistencyLevel());
        ConsistencyLevel serial = level(inputs, CassandraParameters.SERIAL_CONSISTENCY_LEVEL, null);
        if (serial != null
                && serial != DefaultConsistencyLevel.SERIAL
                && serial != DefaultConsistencyLevel.LOCAL_SERIAL) {
            throw new CassandraConnectorException(
                    "Input 'serialConsistencyLevel' must be SERIAL or LOCAL_SERIAL, but is " + serial);
        }
        CallDeadline deadline = new CallDeadline(
                operation.connectorId(),
                connection.name(),
                timeout == null ? connection.defaultTimeout() : timeout,
                System::nanoTime);
        Settings settings = new Settings(deadline, consistency, serial, null);
        try {
            return switch (operation) {
                case EXECUTE -> executeStatement(connection, inputs, parameters, settings);
                case SELECT -> select(connection, inputs, parameters, settings);
                case LWT -> lwt(connection, inputs, parameters, settings);
                case BATCH -> batch(connection, inputs, parameters, settings);
            };
        } catch (IllegalArgumentException e) {
            LOG.debug("{} on connection '{}' rejected its input", operation.connectorId(), connection.name(), e);
            throw new CassandraConnectorException(operation.connectorId() + " on connection '" + connection.name()
                    + "' rejected its input (" + e.getClass().getSimpleName()
                    + "); the driver's message is in the debug log of " + CassandraOperations.class.getName());
        } catch (DriverException e) {
            // the driver's message can quote statement values and rows (partner data): it goes to the debug log
            // only, never into the exception that lands in process history, and the driver exception is not chained
            LOG.debug("{} on connection '{}' failed", operation.connectorId(), connection.name(), e);
            throw new CassandraConnectorException(operation.connectorId() + " on connection '" + connection.name()
                    + "' failed (" + e.getClass().getSimpleName() + "): " + describe(e)
                    + "; the driver's message is in the debug log of " + CassandraOperations.class.getName());
        } catch (CassandraConnectorException | BpmnError e) {
            throw e;
        } catch (RuntimeException e) {
            // anything else (a NullPointerException or ClassCastException of a codec, a failure of a custom codec):
            // never a bare exception without the operation and connection, and its message can quote a value
            LOG.debug("{} on connection '{}' failed", operation.connectorId(), connection.name(), e);
            throw new CassandraConnectorException(
                    operation.connectorId() + " on connection '" + connection.name() + "' failed ("
                            + e.getClass().getSimpleName() + "); the cause is in the debug log of "
                            + CassandraOperations.class.getName(),
                    RedactedCause.of(e));
        }
    }

    /**
     * The connection a call names: {@value CassandraSessionRegistry#DEFAULT_NAME} only when the input is absent; an input
     * that is present but null or blank (an expression that evaluated to nothing) fails.
     */
    private static String connectionName(Map<String, Object> inputs) {
        if (!inputs.containsKey(CassandraParameters.CONNECTION)) {
            return CassandraSessionRegistry.DEFAULT_NAME;
        }
        String name = CassandraParameters.text(inputs.get(CassandraParameters.CONNECTION));
        if (name == null || name.isBlank()) {
            throw new CassandraConnectorException("Input 'connection' is empty; leave it out to use the connection '"
                    + CassandraSessionRegistry.DEFAULT_NAME + "'");
        }
        return name;
    }

    /** Sends {@code statement} with what is left of the call's time limit. */
    private static ResultSet run(CqlSession session, Statement<?> statement, CallDeadline deadline, String step) {
        return session.execute(statement.setTimeout(deadline.remaining(step)));
    }

    /** What is safe to show of a driver error: its kind and the numbers of the server's verdict, never its text. */
    static String describe(DriverException e) {
        if (e instanceof AllNodesFailedException all) {
            Set<String> parts = new LinkedHashSet<>();
            all.getAllErrors().values().forEach(errors -> errors.forEach(t -> parts.add(describeCause(t))));
            return parts.isEmpty() ? "no node could be tried" : String.join(", ", parts);
        }
        return describeCause(e);
    }

    private static String describeCause(Throwable t) {
        String kind = t.getClass().getSimpleName();
        if (t instanceof UnavailableException u) {
            return kind + ": Not enough replicas available for query at consistency " + u.getConsistencyLevel()
                    + " (required " + u.getRequired() + ", alive " + u.getAlive() + ")";
        }
        if (t instanceof ReadTimeoutException r) {
            return kind + ": consistency " + r.getConsistencyLevel() + ", received " + r.getReceived() + " of "
                    + r.getBlockFor() + " responses";
        }
        if (t instanceof WriteTimeoutException w) {
            return kind + ": consistency " + w.getConsistencyLevel() + ", received " + w.getReceived() + " of "
                    + w.getBlockFor() + " acknowledgements, write type " + w.getWriteType()
                    + "; the write may or may not have been applied";
        }
        return kind;
    }

    // ------------------------------------------------------------------ execute / lwt

    private Map<String, Object> executeStatement(
            CassandraSessionRegistry.Connection connection,
            Map<String, Object> in,
            CassandraParameters.Lookup parameters,
            Settings settings) {
        ResultSet rs = run(
                connection.session(),
                single(connection, in, parameters, settings, false),
                settings.deadline(),
                "executing the statement");
        boolean conditional = hasAppliedColumn(rs);
        if (!conditional && rs.getColumnDefinitions().size() > 0) {
            throw new CassandraConnectorException(
                    "The statement returns rows; use cassandra-select to read them (cassandra-execute is for statements"
                            + " that change data or schema)");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(CassandraParameters.APPLIED, rs.wasApplied());
        return out;
    }

    private Map<String, Object> lwt(
            CassandraSessionRegistry.Connection connection,
            Map<String, Object> in,
            CassandraParameters.Lookup parameters,
            Settings settings) {
        // a statement that is not a conditional INSERT/UPDATE/DELETE/BATCH is refused before anything is sent (see
        // statement())
        ResultSet rs = run(
                connection.session(),
                single(connection, in, parameters, settings, true),
                settings.deadline(),
                "executing the statement");
        Map<String, Object> out = new LinkedHashMap<>();
        if (!hasAppliedColumn(rs)) {
            // an IF clause was found, yet the server answered without [applied] (not expected, for example a DDL
            // statement that carries IF NOT EXISTS): the statement already ran, failing the job now would make a retry
            // repeat it, so the outputs stay unset and the cause is logged
            LOG.warn(
                    "cassandra-lwt on connection '{}': the statement is not a lightweight transaction (its result has"
                            + " no {} column) and was executed; the outputs 'applied' and 'existing' are not set."
                            + " Add an IF clause, or use cassandra-execute for an unconditional statement",
                    connection.name(),
                    APPLIED_COLUMN);
            out.put(CassandraParameters.APPLIED, null);
            out.put(CassandraParameters.EXISTING, null);
            return out;
        }
        boolean applied = rs.wasApplied();
        Map<String, Object> existing = null;
        if (!applied) {
            // nothing was written, so failing the call is safe: a retry repeats no write. An unreadable current row
            // fails instead of leaving 'existing' unset, which a model could not tell from "no current row".
            try {
                Row row = rs.one();
                if (row != null) {
                    if (CqlValues.serializedSize(row) > connection.maxResponseBytes()) {
                        throw unreadableCurrentRow(
                                connection,
                                "more than " + connection.maxResponseBytes() + " bytes of values, max-response-bytes");
                    }
                    Map<String, Object> values = CqlValues.row(row);
                    values.remove(APPLIED_COLUMN);
                    existing = values.isEmpty() ? null : values;
                }
            } catch (CassandraConnectorException e) {
                throw e;
            } catch (RuntimeException e) {
                // the exception's text can quote the row: debug log only, not chained
                LOG.debug("cassandra-lwt on connection '{}': the current row could not be read", connection.name(), e);
                throw unreadableCurrentRow(connection, e.getClass().getSimpleName());
            }
        }
        out.put(CassandraParameters.APPLIED, applied);
        out.put(CassandraParameters.EXISTING, existing);
        return out;
    }

    private static CassandraConnectorException unreadableCurrentRow(
            CassandraSessionRegistry.Connection connection, String why) {
        return new CassandraConnectorException("cassandra-lwt on connection '" + connection.name()
                + "': the condition failed and the current row could not be read (" + why
                + "); nothing was written. A cause other than the size is in the debug log of "
                + CassandraOperations.class.getName());
    }

    private static boolean hasAppliedColumn(ResultSet rs) {
        for (ColumnDefinition column : rs.getColumnDefinitions()) {
            if (APPLIED_COLUMN.equals(column.getName().asInternal())) {
                return true;
            }
        }
        return false;
    }

    private static Statement<?> single(
            CassandraSessionRegistry.Connection connection,
            Map<String, Object> in,
            CassandraParameters.Lookup parameters,
            Settings settings,
            boolean conditional) {
        return statement(
                connection.session(),
                CassandraParameters.STATEMENT,
                CassandraParameters.text(in.get(CassandraParameters.STATEMENT)),
                parameters,
                values(in.get(CassandraParameters.VALUES)),
                settings,
                true,
                conditional);
    }

    // ------------------------------------------------------------------ select

    private Map<String, Object> select(
            CassandraSessionRegistry.Connection connection,
            Map<String, Object> in,
            CassandraParameters.Lookup parameters,
            Settings settings) {
        ResultFormat format = in.get(CassandraParameters.RESULT_FORMAT) == null
                ? ResultFormat.LIST
                : ResultFormat.parse(in.get(CassandraParameters.RESULT_FORMAT));
        boolean paged = CassandraParameters.bool(CassandraParameters.PAGED, in.get(CassandraParameters.PAGED), false);
        Object state = in.get(CassandraParameters.PAGING_STATE);
        Integer maxRows =
                CassandraParameters.positiveInteger(CassandraParameters.MAX_ROWS, in.get(CassandraParameters.MAX_ROWS));
        if (maxRows != null && maxRows > connection.maxRowsLimit()) {
            throw new CassandraConnectorException("Input 'maxRows' is above the limit of " + connection.maxRowsLimit()
                    + " (max-rows-limit of connection '" + connection.name() + "'); read more rows page by page with"
                    + " paged=true");
        }
        if (format == ResultFormat.SINGLE_ROW && (paged || maxRows != null || state != null)) {
            throw new CassandraConnectorException(
                    "Inputs paged, pagingState and maxRows apply to resultFormat LIST, not SINGLE_ROW");
        }
        if (state != null && !paged) {
            throw new CassandraConnectorException("Input 'pagingState' needs paged=true");
        }
        boolean allowEmpty = CassandraParameters.bool(
                CassandraParameters.ALLOW_EMPTY, in.get(CassandraParameters.ALLOW_EMPTY), false);
        String errorCode = CassandraParameters.text(in.get(CassandraParameters.EMPTY_RESULT_ERROR_CODE));

        int limit = format == ResultFormat.SINGLE_ROW ? 1 : (maxRows != null ? maxRows : connection.defaultMaxRows());
        int pageSize = paged ? limit : limit + 1;
        Statement<?> statement = single(connection, in, parameters, settings.withPageSize(pageSize), false);
        if (state != null) {
            statement = statement.setPagingState(pagingState(state), connection.session());
        }
        ResultSet rs = run(connection.session(), statement, settings.deadline(), "executing the statement");

        List<Map<String, Object>> rows = new ArrayList<>();
        long bytes = 0;
        boolean more = false;
        byte[] next = null;
        if (paged) {
            // the first page only, as the server sent it (it can hold fewer rows than maxRows, even none)
            int available = rs.getAvailableWithoutFetching();
            Iterator<Row> iterator = rs.iterator();
            for (int i = 0; i < available; i++) {
                Row row = iterator.next();
                bytes = checkSize(connection, bytes + CqlValues.serializedSize(row));
                rows.add(CqlValues.row(row));
            }
            PagingState nextState = rs.getExecutionInfo().getSafePagingState();
            if (nextState != null) {
                more = true;
                next = nextState.toBytes();
            }
        } else {
            // page by page, each fetch with what is left of the call's time limit (the driver's own fetch of the next
            // page would take the time limit of the first request again)
            while (true) {
                int available = rs.getAvailableWithoutFetching();
                Iterator<Row> iterator = rs.iterator();
                for (int i = 0; i < available; i++) {
                    Row row = iterator.next();
                    if (rows.size() == limit) {
                        throw new CassandraConnectorException(
                                format == ResultFormat.SINGLE_ROW
                                        ? "The statement returned more than one row, but a single row was expected"
                                        : "The statement returned more than " + limit
                                                + " rows; raise maxRows, or set paged=true to read them page by page");
                    }
                    bytes = checkSize(connection, bytes + CqlValues.serializedSize(row));
                    rows.add(CqlValues.row(row));
                }
                if (rs.isFullyFetched()) {
                    break;
                }
                rs = run(
                        connection.session(),
                        statement.setPagingState(rs.getExecutionInfo().getPagingState()),
                        settings.deadline(),
                        "fetching the next page");
            }
        }
        // the last page of a paged read can be empty even after hasMore=true: only a first read is "no result"
        if (rows.isEmpty() && state == null && errorCode != null && !errorCode.isBlank()) {
            throw new BpmnError(errorCode, "The statement returned no rows");
        }
        Object value;
        if (format == ResultFormat.SINGLE_ROW) {
            if (rows.isEmpty()) {
                if (!allowEmpty) {
                    throw new CassandraConnectorException("The statement returned no row, but a single row was"
                            + " expected; set allowEmpty=true to accept an empty result");
                }
                value = null;
            } else {
                value = rows.get(0);
            }
        } else {
            value = rows;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(CassandraParameters.RESULT, value);
        out.put(CassandraParameters.COUNT, rows.size());
        out.put(CassandraParameters.HAS_MORE, more);
        out.put(CassandraParameters.PAGING_STATE, next);
        return out;
    }

    /**
     * {@code total} (bytes of values read so far), or a failure when it is above the connection's
     * {@code max-response-bytes}.
     */
    private static long checkSize(CassandraSessionRegistry.Connection connection, long total) {
        if (total > connection.maxResponseBytes()) {
            throw new CassandraConnectorException("The result of the statement holds more than "
                    + connection.maxResponseBytes() + " bytes of values (max-response-bytes of connection '"
                    + connection.name() + "'); select fewer columns or rows, or read page by page with a smaller"
                    + " maxRows");
        }
        return total;
    }

    private static PagingState pagingState(Object state) {
        byte[] bytes;
        if (state instanceof byte[] array) {
            bytes = array;
        } else if (state instanceof ByteBuffer buffer) {
            ByteBuffer copy = buffer.duplicate();
            bytes = new byte[copy.remaining()];
            copy.get(bytes);
        } else if (state instanceof CharSequence text) {
            try {
                return PagingState.fromString(text.toString().trim());
            } catch (RuntimeException e) {
                throw invalidPagingState(e);
            }
        } else {
            throw new CassandraConnectorException("Input 'pagingState' must be the pagingState output of a previous"
                    + " cassandra-select (a byte array), but is "
                    + state.getClass().getName());
        }
        try {
            return PagingState.fromBytes(bytes);
        } catch (RuntimeException e) {
            throw invalidPagingState(e);
        }
    }

    private static CassandraConnectorException invalidPagingState(RuntimeException cause) {
        LOG.debug("Input 'pagingState' is not a valid paging state", cause);
        // not chained: the parser's message can quote the input
        return new CassandraConnectorException(
                "Input 'pagingState' is not a valid paging state; pass the pagingState output of the previous page");
    }

    // ------------------------------------------------------------------ batch

    private Map<String, Object> batch(
            CassandraSessionRegistry.Connection connection,
            Map<String, Object> in,
            CassandraParameters.Lookup parameters,
            Settings settings) {
        if (!parameters.explicit().isEmpty()) {
            throw new CassandraConnectorException(
                    "cassandra-batch takes the parameters of each statement inside the entries of 'statements',"
                            + " not as inputs: " + parameters.explicit().keySet());
        }
        Object entries = in.get(CassandraParameters.STATEMENTS);
        if (!(entries instanceof Collection<?> list) || list.isEmpty()) {
            throw new CassandraConnectorException("Input 'statements' must be a non-empty list of maps with the keys"
                    + " 'statement' and optionally 'parameters' or 'values'");
        }
        if (list.size() > connection.maxBatchStatements()) {
            throw new CassandraConnectorException("Input 'statements' has " + list.size()
                    + " entries, more than the limit of " + connection.maxBatchStatements()
                    + " (max-batch-statements of connection '" + connection.name() + "')");
        }
        BatchType type = batchType(in.get(CassandraParameters.BATCH_TYPE));
        BatchStatementBuilder batch = new BatchStatementBuilder(type);
        settings.apply(batch);
        int i = 0;
        for (Object entry : list) {
            String what = "statements[" + i++ + "]";
            if (!(entry instanceof Map<?, ?>)) {
                throw new CassandraConnectorException("'" + what + "' must be a map with the keys 'statement' and"
                        + " optionally 'parameters' or 'values', but is "
                        + (entry == null ? "null" : entry.getClass().getName()));
            }
            Map<String, Object> map = CassandraParameters.asMap(what, entry);
            Set<String> unknown = new LinkedHashSet<>(map.keySet());
            unknown.removeAll(
                    Set.of(CassandraParameters.STATEMENT, CassandraParameters.PARAMETERS, CassandraParameters.VALUES));
            if (!unknown.isEmpty()) {
                throw new CassandraConnectorException(
                        "'" + what + "' has unknown keys " + unknown + "; allowed: statement, parameters, values");
            }
            Map<String, Object> named = map.get(CassandraParameters.PARAMETERS) == null
                    ? Map.of()
                    : CassandraParameters.asMap(what + ".parameters", map.get(CassandraParameters.PARAMETERS));
            BatchableStatement<?> statement = statement(
                    connection.session(),
                    what + ".statement",
                    CassandraParameters.text(map.get(CassandraParameters.STATEMENT)),
                    CassandraParameters.Lookup.of(named),
                    values(map.get(CassandraParameters.VALUES)),
                    settings,
                    false,
                    false);
            batch.addStatement(statement);
        }
        ResultSet rs = run(connection.session(), batch.build(), settings.deadline(), "executing the batch");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(CassandraParameters.APPLIED, rs.wasApplied());
        out.put(CassandraParameters.STATEMENT_COUNT, list.size());
        return out;
    }

    private static BatchType batchType(Object value) {
        if (value == null) {
            return DefaultBatchType.LOGGED;
        }
        if (value instanceof BatchType type) {
            return type;
        }
        try {
            return DefaultBatchType.valueOf(value.toString().trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            // the exception is not chained: its text quotes the value
            throw new CassandraConnectorException(
                    "Unknown batchType; supported: " + Arrays.toString(DefaultBatchType.values()));
        }
    }

    // ------------------------------------------------------------------ statements and binding

    private static List<?> values(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof List<?> list) {
            return list;
        }
        if (value instanceof Object[] array) {
            // Arrays.asList: a positional value may be null (List.of refuses it)
            return Arrays.asList(array);
        }
        throw new CassandraConnectorException(
                "'values' must be a list, but is " + value.getClass().getName());
    }

    /**
     * A consistency level input: {@code defaultValue} only when the input is absent; present but null or blank fails.
     */
    private static ConsistencyLevel level(Map<String, Object> inputs, String input, ConsistencyLevel defaultValue) {
        if (!inputs.containsKey(input)) {
            return defaultValue;
        }
        String what = "Input '" + input + "'";
        Object value = inputs.get(input);
        if (value == null) {
            throw new CassandraConnectorException(what + " is empty; leave it out for the default");
        }
        if (value instanceof ConsistencyLevel level) {
            return level;
        }
        return CassandraSessionRegistry.consistencyLevel(what, value.toString());
    }

    /**
     * Builds the statement: a simple statement when the text has no bind markers, else the prepared statement with its
     * variables bound to the converted values. Preparing the statement gets what is left of the call's time limit.
     *
     * @param applySettings whether the settings go on the statement itself (not for the entries of a batch, which carry
     *     them on the batch)
     * @param conditional the statement must be a lightweight transaction (have an {@code IF} clause); otherwise it is
     *     refused before anything is sent
     */
    private static BatchableStatement<?> statement(
            CqlSession session,
            String what,
            String cql,
            CassandraParameters.Lookup parameters,
            List<?> values,
            Settings settings,
            boolean applySettings,
            boolean conditional) {
        if (cql == null || cql.isBlank()) {
            throw new CassandraConnectorException("Input '" + what + "' is required");
        }
        CqlMarkers.Markers markers = CqlMarkers.scan(cql);
        boolean hasValues = values != null && !values.isEmpty();
        Map<String, Object> explicit = parameters.explicit();
        if (hasValues && !explicit.isEmpty()) {
            throw new CassandraConnectorException(
                    "Give either positional 'values' or named parameters " + explicit.keySet() + ", not both");
        }
        if (markers.positional() && !markers.named().isEmpty()) {
            throw new CassandraConnectorException(
                    "The statement mixes positional (?) and named (:name) markers, which CQL does not allow");
        }
        if (hasValues && !markers.positional()) {
            throw new CassandraConnectorException(
                    "'values' is given, but the statement has no ? marker; for :name markers use 'parameters'");
        }
        if (markers.positional() && !hasValues) {
            throw new CassandraConnectorException("The statement has ? markers, but no 'values' list is given");
        }
        if (!explicit.isEmpty() && markers.named().isEmpty()) {
            throw new CassandraConnectorException(
                    "Parameters " + explicit.keySet() + " are given, but the statement has no :name marker");
        }
        if (conditional && !CqlMarkers.isConditionalWrite(cql)) {
            throw new CassandraConnectorException(
                    "cassandra-lwt needs a conditional statement (an INSERT, UPDATE, DELETE"
                            + " or BATCH with IF NOT EXISTS, IF EXISTS or IF <condition>); this statement is not one and was"
                            + " not executed. Use cassandra-execute for any other statement");
        }
        if (!markers.positional() && markers.named().isEmpty()) {
            SimpleStatementBuilder builder = SimpleStatement.builder(cql);
            if (applySettings) {
                settings.apply(builder);
            }
            return builder.build();
        }
        PreparedStatement prepared = prepare(session, cql, settings.deadline());
        ColumnDefinitions variables = prepared.getVariableDefinitions();
        CodecRegistry codecs = session.getContext().getCodecRegistry();
        BoundStatementBuilder builder = prepared.boundStatementBuilder();
        if (markers.positional()) {
            if (values.size() != variables.size()) {
                throw new CassandraConnectorException("The statement has " + variables.size()
                        + " ? markers, but 'values' has " + values.size() + " elements");
            }
            for (int i = 0; i < variables.size(); i++) {
                Object converted =
                        CqlValues.toCql(variables.get(i).getType(), values.get(i), "values[" + i + "]", codecs);
                builder.set(
                        i, converted, CqlValues.codec(codecs, variables.get(i).getType()));
            }
        } else {
            Map<String, Object> byInternal = new LinkedHashMap<>();
            for (Map.Entry<String, Object> e : explicit.entrySet()) {
                String internal = internalName(e.getKey());
                if (byInternal.containsKey(internal)) {
                    throw new CassandraConnectorException(
                            "Parameter '" + e.getKey() + "' is given twice (CQL names are case-insensitive)");
                }
                byInternal.put(internal, e.getValue());
            }
            Map<String, String> writtenByInternal = new LinkedHashMap<>();
            for (String written : markers.named()) {
                writtenByInternal.putIfAbsent(internalName(written), written);
            }
            List<String> unused = new ArrayList<>();
            for (String key : explicit.keySet()) {
                if (!writtenByInternal.containsKey(internalName(key))) {
                    unused.add(key);
                }
            }
            if (!unused.isEmpty()) {
                throw new CassandraConnectorException("Parameters " + unused
                        + " are given, but the statement has no such :name marker; markers: " + markers.named());
            }
            for (int i = 0; i < variables.size(); i++) {
                String internal = variables.get(i).getName().asInternal();
                String written = writtenByInternal.get(internal);
                if (written == null) {
                    throw new CassandraConnectorException("The statement's bind variable '" + internal
                            + "' does not match any :name marker; markers: " + markers.named());
                }
                Object value;
                if (byInternal.containsKey(internal)) {
                    value = byInternal.get(internal);
                } else if (parameters.fallbackHas().test(CqlMarkers.variableName(written))) {
                    // the variable of :"Name" is Name, without the quotes
                    value = parameters.fallbackGet().apply(CqlMarkers.variableName(written));
                } else {
                    throw new CassandraConnectorException("Parameter '" + written + "' (marker :" + written
                            + ") has no value; give it in 'parameters', as an input or as a process variable");
                }
                Object converted = CqlValues.toCql(variables.get(i).getType(), value, written, codecs);
                builder.set(
                        i, converted, CqlValues.codec(codecs, variables.get(i).getType()));
            }
        }
        if (applySettings) {
            settings.apply(builder);
        }
        return builder.build();
    }

    /**
     * Prepares {@code cql} with what is left of the call's time limit. The statement is prepared with the session's own
     * settings, so the driver's prepared statement cache (keyed on the statement text and its settings) holds it once
     * per session, whatever the time limit of a call. The call waits at most the time left; a preparation that takes
     * longer ends the call with a {@link DriverTimeoutException}, while the driver finishes the request in the
     * background under the session's own request timeout (preparing has no side effect, and a later call finds the
     * statement in the cache).
     */
    private static PreparedStatement prepare(CqlSession session, String cql, CallDeadline deadline) {
        Duration remaining = deadline.remaining("preparing the statement");
        CompletableFuture<PreparedStatement> future = session.prepareAsync(cql).toCompletableFuture();
        try {
            return future.get(remaining.toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            throw new DriverTimeoutException("Preparing the statement took longer than the "
                    + CallDeadline.describe(remaining) + " left of the call's time limit");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException runtime) {
                // a DriverException is reported by execute(), without its text
                throw runtime;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            LOG.debug("Preparing a statement failed", cause);
            throw new CassandraConnectorException("Preparing the statement failed ("
                    + cause.getClass().getSimpleName() + "); the cause is in the debug log of "
                    + CassandraOperations.class.getName());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CassandraConnectorException("Interrupted while preparing the statement");
        }
    }

    private static String internalName(String written) {
        try {
            return CqlIdentifier.fromCql(written).asInternal();
        } catch (IllegalArgumentException e) {
            throw new CassandraConnectorException("'" + written + "' is not a valid CQL identifier", e);
        }
    }
}
