/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.elasticsearch;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import co.elastic.clients.transport.TransportException;
import io.github.kthoms.operaton.connector.elasticsearch.internal.ClientFactory;
import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.util.Set;
import org.apache.http.util.EntityUtils;
import org.elasticsearch.client.Response;
import org.elasticsearch.client.ResponseException;
import org.elasticsearch.client.RestClient;

/**
 * One validated, ready Elasticsearch connection: the official Elasticsearch Java client and the defaults of the calls.
 * Credentials are not exposed. Thread-safe.
 */
public final class ElasticsearchConnection implements AutoCloseable {

    private static final int ERROR_BODY_LIMIT = 500;
    private static final Set<String> REFRESH = Set.of("true", "false", "wait_for");

    /** One call of the Elasticsearch Java client; may fail with the client's checked or unchecked exceptions. */
    @FunctionalInterface
    public interface ClientCall<T> {
        T run(ElasticsearchClient client) throws IOException;
    }

    private final String name;
    private final String defaultIndex;
    private final String refresh;
    private final int defaultSize;
    private final int maxSize;
    private final RestClient lowLevel;
    private final ElasticsearchClient client;

    ElasticsearchConnection(String name, ElasticsearchConnectionProperties p) {
        this.name = name;
        this.defaultIndex = p.getDefaultIndex() == null || p.getDefaultIndex().isBlank() ? null : p.getDefaultIndex();
        this.refresh = p.getRefresh() == null ? "false" : p.getRefresh().trim();
        if (!REFRESH.contains(refresh)) {
            throw new ElasticsearchConnectorException(
                    "Connection '" + name + "': refresh must be true, false or wait_for, but is '" + refresh + "'");
        }
        this.defaultSize = p.getDefaultSize();
        this.maxSize = p.getMaxSize();
        if (maxSize < 1) {
            throw new ElasticsearchConnectorException(
                    "Connection '" + name + "': max-size must be at least 1, but is " + maxSize);
        }
        if (defaultSize < 1 || defaultSize > maxSize) {
            throw new ElasticsearchConnectorException("Connection '" + name + "': default-size must be between 1 and "
                    + "max-size (" + maxSize + "), but is " + defaultSize);
        }
        this.lowLevel = ClientFactory.lowLevelClient(name, p);
        this.client = ClientFactory.client(lowLevel);
    }

    public String name() {
        return name;
    }

    /** The index used when a call gives none, or {@code null}. */
    public String defaultIndex() {
        return defaultIndex;
    }

    /** The default refresh policy: {@code true}, {@code false} or {@code wait_for}. */
    public String refresh() {
        return refresh;
    }

    public int defaultSize() {
        return defaultSize;
    }

    public int maxSize() {
        return maxSize;
    }

    /**
     * Runs one call of the Elasticsearch Java client and turns every failure into an
     * {@link ElasticsearchConnectorException} that names the connection and the call, and for a failure that
     * Elasticsearch reported, carries its HTTP status, error type and reason. Nothing is retried here: a write may have
     * been applied.
     *
     * @param what a short description of the call, e.g. {@code "PUT /tickets/_doc/T-1"}
     */
    public <T> T call(String what, ClientCall<T> call) {
        String where = what + " (connection '" + name + "')";
        try {
            return call.run(client);
        } catch (ElasticsearchException e) {
            String type = e.error() == null ? "error" : e.error().type();
            String reason = e.error() == null || e.error().reason() == null
                    ? ""
                    : e.error().reason();
            throw new ElasticsearchConnectorException(
                    where + " returned HTTP " + e.status() + ": " + type + ": " + reason, e.status(), e);
        } catch (TransportException e) {
            // an answer the client could not accept: wrong status, not JSON, not an Elasticsearch product answer
            throw new ElasticsearchConnectorException(
                    where + " failed with HTTP " + e.statusCode() + ": " + e.getMessage(), e.statusCode(), e);
        } catch (ResponseException e) {
            // an error answer that is not Elasticsearch's own error format (a proxy, a gateway, a damaged answer)
            int status = e.getResponse().getStatusLine().getStatusCode();
            throw new ElasticsearchConnectorException(
                    where + " returned HTTP " + status + ": " + bodyOf(e.getResponse()), status, e);
        } catch (ConnectException e) {
            throw new ElasticsearchConnectorException(where + " failed: cannot connect: " + e, e);
        } catch (SocketTimeoutException e) {
            throw new ElasticsearchConnectorException(
                    where + " timed out (request-timeout, no data for the configured time); Elasticsearch may still "
                            + "be working on it: " + e.getMessage(),
                    e);
        } catch (IOException e) {
            throw new ElasticsearchConnectorException(where + " failed: " + e, e);
        } catch (ElasticsearchConnectorException e) {
            throw e;
        } catch (RuntimeException e) {
            // the client could not read an answer (unexpected shape, missing required property): never a result
            throw new ElasticsearchConnectorException(
                    where + " returned an answer that is not an Elasticsearch answer for this call: " + e, e);
        }
    }

    private static String bodyOf(Response response) {
        try {
            String text = response.getEntity() == null ? "" : EntityUtils.toString(response.getEntity());
            return text.length() > ERROR_BODY_LIMIT ? text.substring(0, ERROR_BODY_LIMIT) + "..." : text;
        } catch (IOException | RuntimeException e) {
            return "(body unreadable: " + e + ")";
        }
    }

    /** Releases the connections of the client. Idempotent. */
    @Override
    public void close() {
        try {
            lowLevel.close();
        } catch (IOException e) {
            throw new ElasticsearchConnectorException("Connection '" + name + "': cannot close the client: " + e, e);
        }
    }

    @Override
    public String toString() {
        return "ElasticsearchConnection[" + name + "]";
    }
}
