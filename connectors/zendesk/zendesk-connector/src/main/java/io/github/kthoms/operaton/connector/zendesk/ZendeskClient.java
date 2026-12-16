/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.zendesk;

import io.github.kthoms.operaton.connector.zendesk.internal.Json;
import io.github.kthoms.operaton.connector.zendesk.internal.Uris;
import java.net.URI;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The REST calls of one configured Zendesk instance. Obtain it from {@link
 * ZendeskInstanceRegistry#instance(String)}, or create one directly for use outside the engine. The
 * operations of the connectors are built from {@link #get}, {@link #post} and {@link #put}; paths are
 * relative to the API root ({@code /api/v2}).
 *
 * <p>Thread-safe: the configuration is not modified, and the underlying HTTP client is shared by all
 * callers. A call blocks for the HTTP round trip and, on HTTP 429, for Zendesk's {@code Retry-After} up to
 * {@code max-retry-wait}, {@code max-retries} times.
 */
public final class ZendeskClient {

    private static final Logger LOG = LoggerFactory.getLogger(ZendeskClient.class);
    private static final String API_PATH = "/api/v2";

    private final String name;
    private final String baseUrl;
    private final HttpTransport transport;
    private final long operationNanos;
    /** The {@link System#nanoTime()} the current operation ends at; 0 when this client is not bound to an operation. */
    private final long deadlineNanos;

    /**
     * @param name the instance name, used in log and error messages
     * @param config the configuration
     * @throws ZendeskException when the configuration is invalid
     */
    public ZendeskClient(String name, ZendeskInstanceConfig config) {
        this(name, config, Sleeper.real());
    }

    ZendeskClient(String name, ZendeskInstanceConfig callerConfig, Sleeper sleeper) {
        // validate and use a snapshot: a later change of the caller's bean must not bypass validation
        ZendeskInstanceConfig config = callerConfig.copy();
        config.validate(name);
        this.name = name;
        this.baseUrl = config.baseUrl();
        this.transport = new HttpTransport(name, config, sleeper);
        this.operationNanos = config.getMaxCallDuration().toNanos();
        this.deadlineNanos = 0;
    }

    private ZendeskClient(ZendeskClient base, long deadlineNanos) {
        this.name = base.name;
        this.baseUrl = base.baseUrl;
        this.transport = base.transport;
        this.operationNanos = base.operationNanos;
        this.deadlineNanos = deadlineNanos;
    }

    /**
     * A view of this client for one operation: all calls made through it (a search makes one per page)
     * share one deadline of {@code max-call-duration}, and the operation fails when it expires. A client
     * that was not made by this method treats every call as an operation of its own.
     */
    public ZendeskClient forOperation() {
        return new ZendeskClient(this, System.nanoTime() + operationNanos);
    }

    /** The instance name. */
    public String name() {
        return name;
    }

    /** The URL of the ticket in the Zendesk agent interface. */
    public String ticketUrl(String ticketId) {
        return baseUrl + "/agent/tickets/" + Uris.segment(ticketId);
    }

    /**
     * GET.
     *
     * @param resource what is called, for example {@code ticket 123}; appears in error messages, so it
     *     contains no data
     * @param path the REST path below the API root, already percent-encoded
     * @param query query parameters by name (values are encoded here); may be empty
     * @throws ZendeskApiException for an HTTP failure, {@link ZendeskException} for transport problems
     */
    public ZendeskResult get(String resource, String path, Map<String, String> query) {
        return call("GET", resource, path, query, null);
    }

    /** POST of a JSON body; see {@link #get} for the parameters and failures. */
    public ZendeskResult post(String resource, String path, Map<String, Object> body) {
        return call("POST", resource, path, Map.of(), body);
    }

    /** PUT of a JSON body; see {@link #get} for the parameters and failures. */
    public ZendeskResult put(String resource, String path, Map<String, Object> body) {
        return call("PUT", resource, path, Map.of(), body);
    }

    private ZendeskResult call(
            String method, String resource, String path, Map<String, String> query, Map<String, Object> body) {
        StringBuilder url = new StringBuilder(baseUrl).append(API_PATH).append(path);
        char separator = '?';
        for (Map.Entry<String, String> parameter : query.entrySet()) {
            url.append(separator)
                    .append(Uris.query(parameter.getKey()))
                    .append('=')
                    .append(Uris.query(parameter.getValue()));
            separator = '&';
        }
        ZendeskResult result = transport.execute(
                method,
                URI.create(url.toString()),
                body == null ? null : Json.write(body),
                resource,
                deadlineNanos != 0 ? deadlineNanos : System.nanoTime() + operationNanos);
        LOG.debug("Zendesk instance '{}': {} {} answered HTTP {}", name, method, resource, result.status());
        return result;
    }
}
