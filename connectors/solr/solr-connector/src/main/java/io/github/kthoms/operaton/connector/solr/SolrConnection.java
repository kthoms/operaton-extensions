/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr;

import io.github.kthoms.operaton.connector.solr.internal.ClientFactory;
import io.github.kthoms.operaton.connector.solr.internal.RedactedCause;
import java.io.IOException;
import java.net.ConnectException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.net.ssl.SSLException;
import org.apache.solr.client.solrj.SolrRequest;
import org.apache.solr.client.solrj.SolrServerException;
import org.apache.solr.client.solrj.impl.HttpJdkSolrClient;
import org.apache.solr.common.SolrException;
import org.apache.solr.common.util.NamedList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One validated, ready Solr connection: its SolrJ client, the deadline of its calls and the defaults of the operations.
 * Credentials are not exposed. Thread-safe.
 *
 * <p>Every call runs on a thread of the connection and is awaited for at most {@code request-timeout}; when the
 * deadline passes, the thread is interrupted (which ends a blocked read of the answer) and the call fails, also when
 * Solr stalls in the middle of the answer (CFG-10).
 */
public final class SolrConnection implements AutoCloseable {

    private static final int ERROR_MESSAGE_LIMIT = 500;
    private static final long MAX_COMMIT_WITHIN_MILLIS = Duration.ofDays(1).toMillis();
    private static final int MAX_ROWS_LIMIT = 100_000;
    private static final int MAX_BATCH_LIMIT = 100_000;

    /** Names Solr accepts for a collection or core; no path separators, so a name never changes the request path. */
    private static final Pattern COLLECTION = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,255}");

    private static final Pattern FIELD = Pattern.compile("[A-Za-z_][A-Za-z0-9_.-]*");

    /** The formats in which Solr quotes values in its reasons; whatever follows the name is dropped. */
    private static final Pattern ADDING_FIELD = Pattern.compile("Error adding field '([^']*)'");

    private static final Pattern MULTIPLE_VALUES =
            Pattern.compile("multiple values encountered for non multiValued field ([^\\s:]+)");
    private static final Pattern INVALID_DATE = Pattern.compile("Invalid Date String");
    /** Solr puts the document id first ({@code ERROR: [doc=D1] ...}); a {@code [doc=} inside a quoted value is no id. */
    private static final Pattern DOCUMENT_ID =
            Pattern.compile("^(?:Error from server at \\S+: )?(?:ERROR:\\s*)?\\[doc=([^\\]]*)\\]");

    /** The query string of a URL in a message: request parameters carry values of the process. */
    private static final Pattern URL_QUERY = Pattern.compile("(https?://[^\\s?#]*)\\?\\S*");

    /** A {@code fromIndex} local parameter in query text, with a quoted or an unquoted value (case-insensitive). */
    private static final Pattern FROM_INDEX = Pattern.compile("(?i)\\bfromIndex\\s*=\\s*(\"[^\"]*\"|'[^']*'|[^\\s}]+)");

    private static final Logger LOG = LoggerFactory.getLogger(SolrConnection.class);

    /** How long {@link #close()} waits for the HTTP client, which waits for calls a stalled Solr still holds. */
    private static final long CLOSE_WAIT_MILLIS = 5_000;

    /** A unicode escape (backslash, u, four hex digits) and a backslash escape of Solr's query syntax. */
    private static final Pattern UNICODE_ESCAPE = Pattern.compile("\\\\u([0-9a-fA-F]{4})");

    private static final Pattern BACKSLASH_ESCAPE = Pattern.compile("\\\\(.)", Pattern.DOTALL);

    private static final String HIDDEN_REASON = "the reason is not shown because Solr may quote a value of the request";

    private final String name;
    private final String collection;
    private final Set<String> allowedCollections;
    private final String idField;
    private final CommitPolicy commit;
    private final long commitWithinMillis;
    private final int defaultRows;
    private final int maxRows;
    private final int maxBatchSize;
    private final Duration requestTimeout;
    private final HttpJdkSolrClient client;
    private final ExecutorService calls;

    SolrConnection(String name, SolrConnectionProperties p) {
        this.name = name;
        this.collection = p.getCollection() == null || p.getCollection().isBlank()
                ? null
                : checkCollection(p.getCollection().trim(), "Connection '" + name + "': collection");
        Set<String> allowed = new LinkedHashSet<>();
        if (p.getAllowedCollections() != null) {
            for (String allowedName : p.getAllowedCollections()) {
                allowed.add(checkCollection(
                        allowedName == null ? "" : allowedName.trim(),
                        "Connection '" + name + "': allowed-collections"));
            }
        }
        this.allowedCollections = Set.copyOf(allowed);
        if (collection != null && !allowedCollections.isEmpty() && !allowedCollections.contains(collection)) {
            throw new SolrConnectorException("Connection '" + name + "': collection '" + collection
                    + "' is not in allowed-collections " + new TreeSet<>(allowedCollections));
        }
        this.idField = p.getIdField() == null ? "" : p.getIdField().trim();
        if (!FIELD.matcher(idField).matches()) {
            throw new SolrConnectorException(
                    "Connection '" + name + "': id-field must be a Solr field name, but is '" + idField + "'");
        }
        if (p.getCommit() == null) {
            throw new SolrConnectorException("Connection '" + name + "': commit must be none, within, soft or hard");
        }
        this.commit = p.getCommit();
        Duration within = p.getCommitWithin();
        if (within == null || within.toMillis() < 1 || within.toMillis() > MAX_COMMIT_WITHIN_MILLIS) {
            throw new SolrConnectorException("Connection '" + name
                    + "': commit-within must be between 1 ms and 1 day (PT24H), but is " + within);
        }
        this.commitWithinMillis = within.toMillis();
        this.maxRows = p.getMaxRows();
        if (maxRows < 1 || maxRows > MAX_ROWS_LIMIT) {
            throw new SolrConnectorException("Connection '" + name + "': max-rows must be between 1 and "
                    + MAX_ROWS_LIMIT + ", but is " + maxRows);
        }
        this.defaultRows = p.getDefaultRows();
        if (defaultRows < 1 || defaultRows > maxRows) {
            throw new SolrConnectorException("Connection '" + name + "': default-rows must be between 1 and "
                    + "max-rows (" + maxRows + "), but is " + defaultRows);
        }
        this.maxBatchSize = p.getMaxBatchSize();
        if (maxBatchSize < 1 || maxBatchSize > MAX_BATCH_LIMIT) {
            throw new SolrConnectorException("Connection '" + name + "': max-batch-size must be between 1 and "
                    + MAX_BATCH_LIMIT + ", but is " + maxBatchSize);
        }
        this.client = ClientFactory.client(name, p);
        this.requestTimeout = p.getRequestTimeout();
        this.calls = Executors.newCachedThreadPool(new CallThreads(name));
    }

    public String name() {
        return name;
    }

    /** The collection used when a call gives none, or {@code null}. */
    public String collection() {
        return collection;
    }

    /**
     * Checks that a collection named by a call may be used: with {@code allowed-collections} set, only those
     * collections; empty means any.
     *
     * @throws SolrConnectorException if the collection is not allowed
     */
    void checkAllowed(String collection) {
        if (!allowedCollections.isEmpty() && !allowedCollections.contains(collection)) {
            throw new SolrConnectorException("Collection '" + collection + "' is not in allowed-collections "
                    + new TreeSet<>(allowedCollections) + " of connection '" + name + "'");
        }
    }

    /**
     * With {@code allowed-collections} set, checks that query text sent to Solr (a query, a filter query, a facet
     * query, the query of a delete, a parameter value) does not name another collection in a {@code fromIndex} local
     * parameter ({@code {!join from=a to=b fromIndex=other}}), which would read a collection outside the list. A
     * {@code fromIndex} that is a parameter reference ({@code $name}) cannot be checked and is refused. With an empty
     * list nothing is checked. The text is never part of the message.
     *
     * <p>This refuses the known ways a query reaches another collection (also with escaped spellings of fromIndex); it is not an access-control boundary, query
     * text is Solr syntax. The control is a Solr user with reduced rights.
     *
     * @throws SolrConnectorException if the text names a collection that is not allowed, or one that cannot be checked
     */
    void checkQueryText(String text) {
        if (allowedCollections.isEmpty() || text == null) {
            return;
        }
        // Solr's parser removes backslash and unicode escapes inside a nested query (_query_:"..."), so the text is
        // checked as written and as Solr will read it
        checkFromIndex(text);
        String unescaped = unescape(text);
        if (!unescaped.equals(text)) {
            checkFromIndex(unescaped);
        }
    }

    private void checkFromIndex(String text) {
        Matcher m = FROM_INDEX.matcher(text);
        while (m.find()) {
            String value = m.group(1);
            if (value.length() >= 2
                    && (value.charAt(0) == '"' || value.charAt(0) == '\'')
                    && value.charAt(value.length() - 1) == value.charAt(0)) {
                value = value.substring(1, value.length() - 1);
            }
            value = value.trim();
            if (value.startsWith("$") || !allowedCollections.contains(value)) {
                throw new SolrConnectorException("Connection '" + name + "': the query text names another collection"
                        + " in fromIndex that is not in allowed-collections " + new TreeSet<>(allowedCollections)
                        + " (or a fromIndex that cannot be checked)");
            }
        }
    }

    /** Resolves unicode and backslash escapes until nothing changes, as nested query parsers do. */
    static String unescape(String text) {
        String current = text;
        for (int round = 0; round < 16; round++) {
            String next = UNICODE_ESCAPE
                    .matcher(current)
                    .replaceAll(r -> Matcher.quoteReplacement(String.valueOf((char) Integer.parseInt(r.group(1), 16))));
            next = BACKSLASH_ESCAPE.matcher(next).replaceAll(r -> Matcher.quoteReplacement(r.group(1)));
            if (next.equals(current)) {
                return current;
            }
            current = next;
        }
        throw new SolrConnectorException("the query text has too many nested escapes to be checked");
    }

    /** The unique key field of the collections. */
    public String idField() {
        return idField;
    }

    /** The default commit policy of writes. */
    public CommitPolicy commit() {
        return commit;
    }

    /** The default time within which Solr commits under {@link CommitPolicy#WITHIN}, in milliseconds. */
    public long commitWithinMillis() {
        return commitWithinMillis;
    }

    public int defaultRows() {
        return defaultRows;
    }

    public int maxRows() {
        return maxRows;
    }

    public int maxBatchSize() {
        return maxBatchSize;
    }

    /** The deadline of one call. */
    public Duration requestTimeout() {
        return requestTimeout;
    }

    /**
     * Checks a collection name.
     *
     * @param what how the name is referred to in the message
     * @throws SolrConnectorException if it is not a name Solr accepts
     */
    static String checkCollection(String collection, String what) {
        if (!COLLECTION.matcher(collection).matches()) {
            throw new SolrConnectorException(what + " must be a collection name (letters, digits, '.', '_', '-',"
                    + " starting with a letter or digit), but is '" + shorten(collection, 80) + "'");
        }
        return collection;
    }

    /**
     * Sends one request and returns Solr's answer. Every failure becomes a {@link SolrConnectorException} that names the
     * connection, the collection and the operation and, for a failure that Solr reported, carries its HTTP status and
     * message. Nothing is retried here: a write may have been applied.
     *
     * @param what a short description of the call, e.g. {@code "solr-add"}
     * @param write whether the request changes the collection (for the message of a timeout)
     */
    public NamedList<Object> call(String what, String collection, SolrRequest<?> request, boolean write) {
        String where = what + " on collection '" + collection + "' (connection '" + name + "')";
        Future<NamedList<Object>> future;
        try {
            future = calls.submit(() -> client.request(request, collection));
        } catch (RejectedExecutionException e) {
            throw new SolrConnectorException(where + " failed: the connection is closed", e);
        }
        try {
            return future.get(requestTimeout.toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new SolrConnectorException(
                    where + " did not finish within the request-timeout of " + requestTimeout + " and was abandoned"
                            + (write ? "; Solr may or may not have applied the write" : ""),
                    e);
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new SolrConnectorException(
                    where + " was interrupted" + (write ? "; Solr may or may not have applied the write" : ""), e);
        } catch (ExecutionException e) {
            throw failure(where, e.getCause() == null ? e : e.getCause(), write);
        }
    }

    /**
     * The reason of a refused request without the values Solr quotes in it: a value of a document, or of a request
     * parameter ({@code $name}), never goes into an exception message, which the engine stores in its history (ERR-7).
     * Solr's formats that quote a value are cut after the field name ({@code Error adding field 'pages_i'='many'
     * msg=For input string: "many"}, {@code multiple values encountered for non multiValued field f: [a, b]},
     * {@code Invalid Date String:'v'}); every other reason is replaced by a fixed text, because only these three
     * formats are known to be free of values (an unquoted {@code Invalid Number: 12abc} quotes one too). Field names
     * and document ids stay, they are what an operator needs; the full reason is in Solr's log. The cause keeps Solr's
     * exception type and status only.
     */
    static String hideValues(String reason) {
        String doc = "";
        Matcher id = DOCUMENT_ID.matcher(reason);
        if (id.find()) {
            doc = "[doc=" + id.group(1) + "] ";
        }
        Matcher adding = ADDING_FIELD.matcher(reason);
        if (adding.find()) {
            return doc + "Error adding field '" + adding.group(1) + "' (value and reason hidden)";
        }
        Matcher multiple = MULTIPLE_VALUES.matcher(reason);
        if (multiple.find()) {
            return doc + "multiple values encountered for non multiValued field " + multiple.group(1)
                    + " (values hidden)";
        }
        Matcher date = INVALID_DATE.matcher(reason);
        if (date.find()) {
            return doc + "Invalid Date String (value hidden)";
        }
        return doc + HIDDEN_REASON;
    }

    private static SolrConnectorException failure(String where, Throwable cause, boolean write) {
        String tooLarge = ClientFactory.responseTooLarge(cause);
        if (tooLarge != null) {
            return new SolrConnectorException(where + " failed: " + tooLarge, cause);
        }
        if (cause instanceof SolrException e) {
            // RemoteSolrException (an answer of Solr) and the client's own SolrExceptions
            int status = e.code() > 0 ? e.code() : 0;
            String reason = String.valueOf(e.getMessage());
            return new SolrConnectorException(
                    where + " failed" + (status > 0 ? " with HTTP " + status : "") + ": "
                            + shorten(hideValues(reason), ERROR_MESSAGE_LIMIT),
                    status,
                    new RedactedCause(cause));
        }
        Throwable root = cause instanceof SolrServerException && cause.getCause() != null ? cause.getCause() : cause;
        // the messages below are the client's, not Solr's: a URL in them can carry request parameters (the values of a
        // delete by query), so query strings are cut and the cause keeps its type and stack trace only
        Throwable redacted = new RedactedCause(cause);
        if (root instanceof ConnectException) {
            return new SolrConnectorException(
                    where + " failed: cannot connect: " + urlQueryHidden(root.toString()), redacted);
        }
        if (root instanceof HttpTimeoutException) {
            return new SolrConnectorException(
                    where + " failed: no answer within the connect-timeout or" + " request-timeout: "
                            + urlQueryHidden(String.valueOf(root.getMessage())),
                    redacted);
        }
        if (root instanceof SSLException) {
            return new SolrConnectorException(
                    where + " failed: TLS handshake failed: " + urlQueryHidden(String.valueOf(root.getMessage())),
                    redacted);
        }
        if (cause instanceof SolrServerException || cause instanceof IOException) {
            return new SolrConnectorException(
                    where + " failed: "
                            + shorten(urlQueryHidden(String.valueOf(cause.getMessage())), ERROR_MESSAGE_LIMIT),
                    redacted);
        }
        // the client could not read an answer (unexpected shape): never a result
        return new SolrConnectorException(where + " failed: " + urlQueryHidden(String.valueOf(cause)), redacted);
    }

    static String urlQueryHidden(String message) {
        return URL_QUERY.matcher(message).replaceAll("$1?(query hidden)");
    }

    static String shorten(String text, int limit) {
        return text.length() > limit ? text.substring(0, limit) + "..." : text;
    }

    /**
     * Releases the client and the call threads. Idempotent. The HTTP client waits for requests that a stalled Solr
     * still holds, so it is closed by a helper thread and waited for at most {@value #CLOSE_WAIT_MILLIS} ms: a stalled
     * Solr never blocks the shutdown of the engine (the wait that ran out is logged).
     */
    @Override
    public void close() {
        calls.shutdownNow();
        java.util.concurrent.atomic.AtomicReference<IOException> failed =
                new java.util.concurrent.atomic.AtomicReference<>();
        Thread closer = new Thread(
                () -> {
                    try {
                        client.close();
                    } catch (IOException e) {
                        failed.set(e);
                    }
                },
                "solr-connector-" + name + "-close");
        closer.setDaemon(true);
        closer.start();
        try {
            closer.join(CLOSE_WAIT_MILLIS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SolrConnectorException("Connection '" + name + "': interrupted while closing the client", e);
        }
        if (closer.isAlive()) {
            LOG.warn(
                    "Solr connection '{}': the HTTP client did not stop within {} ms, a stalled call still holds it;"
                            + " it ends with that call",
                    name,
                    CLOSE_WAIT_MILLIS);
        }
        IOException e = failed.get();
        if (e != null) {
            throw new SolrConnectorException("Connection '" + name + "': cannot close the client: " + e, e);
        }
    }

    @Override
    public String toString() {
        return "SolrConnection[" + name + "]";
    }

    /** Daemon threads named after the connection, so a stuck call never keeps the JVM alive. */
    private static final class CallThreads implements ThreadFactory {
        private final String name;
        private final AtomicInteger count = new AtomicInteger();

        CallThreads(String name) {
            this.name = name;
        }

        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable, "solr-connector-" + name + "-" + count.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        }
    }
}
