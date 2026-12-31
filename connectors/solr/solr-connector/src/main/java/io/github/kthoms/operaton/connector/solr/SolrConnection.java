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
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import javax.net.ssl.SSLException;
import org.apache.solr.client.solrj.SolrRequest;
import org.apache.solr.client.solrj.SolrServerException;
import org.apache.solr.client.solrj.impl.HttpJdkSolrClient;
import org.apache.solr.common.SolrException;
import org.apache.solr.common.util.NamedList;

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

    private static final java.util.regex.Pattern QUOTED_FIELD_VALUE =
            java.util.regex.Pattern.compile("'([^']*)'='[^']*'");
    private static final java.util.regex.Pattern QUOTED_DOUBLE = java.util.regex.Pattern.compile("\"[^\"]*\"");

    private final String name;
    private final String collection;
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
        } catch (java.util.concurrent.RejectedExecutionException e) {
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
     * Removes the field values Solr quotes in the reason of a refused write ({@code Error adding field 'pages_i'='many'
     * msg=For input string: "many"}): document contents never go into an exception message (ERR-7). Field names and
     * document ids stay, they are what an operator needs to find the problem. The cause keeps Solr's own exception.
     */
    static String hideValues(String reason) {
        return QUOTED_DOUBLE
                .matcher(QUOTED_FIELD_VALUE.matcher(reason).replaceAll("'$1'=(value hidden)"))
                .replaceAll("\"(hidden)\"");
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
                            + shorten(write ? hideValues(reason) : reason, ERROR_MESSAGE_LIMIT),
                    status,
                    write ? new RedactedCause(cause) : cause);
        }
        Throwable root = cause instanceof SolrServerException && cause.getCause() != null ? cause.getCause() : cause;
        if (root instanceof ConnectException) {
            return new SolrConnectorException(where + " failed: cannot connect: " + root, cause);
        }
        if (root instanceof HttpTimeoutException) {
            return new SolrConnectorException(
                    where + " failed: no answer within the connect-timeout or" + " request-timeout: "
                            + root.getMessage(),
                    cause);
        }
        if (root instanceof SSLException) {
            return new SolrConnectorException(where + " failed: TLS handshake failed: " + root.getMessage(), cause);
        }
        if (cause instanceof SolrServerException || cause instanceof IOException) {
            return new SolrConnectorException(
                    where + " failed: " + shorten(String.valueOf(cause.getMessage()), ERROR_MESSAGE_LIMIT), cause);
        }
        // the client could not read an answer (unexpected shape): never a result
        return new SolrConnectorException(where + " failed: " + cause, cause);
    }

    static String shorten(String text, int limit) {
        return text.length() > limit ? text.substring(0, limit) + "..." : text;
    }

    /** Releases the client and the call threads. Idempotent. */
    @Override
    public void close() {
        calls.shutdownNow();
        try {
            client.close();
        } catch (IOException e) {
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
