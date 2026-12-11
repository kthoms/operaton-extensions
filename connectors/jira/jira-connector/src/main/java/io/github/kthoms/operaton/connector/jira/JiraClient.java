/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jira;

import io.github.kthoms.operaton.connector.jira.internal.Json;
import io.github.kthoms.operaton.connector.jira.internal.Uris;
import java.net.URI;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The REST calls of one configured Jira instance. Obtain it from {@link
 * JiraInstanceRegistry#instance(String)}, or create one directly for use outside the engine. The
 * operations of the connectors are built from {@link #get}, {@link #post} and {@link #put}; paths
 * are relative to the REST API of the {@linkplain #deployment() deployment} ({@code /rest/api/3}
 * or {@code /rest/api/2}).
 *
 * <p>Thread-safe: the configuration is not modified, and the underlying HTTP client is shared by
 * all callers. A call blocks for the HTTP round trip and, on HTTP 429, for Jira's {@code
 * Retry-After} up to {@code max-retry-wait}, {@code max-retries} times.
 */
public final class JiraClient {

    private static final Logger LOG = LoggerFactory.getLogger(JiraClient.class);

    private final String name;
    private final JiraDeployment deployment;
    private final String baseUrl;
    private final HttpTransport transport;
    private final long operationNanos;
    /** The {@link System#nanoTime()} the current operation ends at; 0 when this client is not bound to an operation. */
    private final long deadlineNanos;

    /**
     * @param name the instance name, used in log and error messages
     * @param config the configuration
     * @throws JiraException when the configuration is invalid
     */
    public JiraClient(String name, JiraInstanceConfig config) {
        this(name, config, Sleeper.real());
    }

    JiraClient(String name, JiraInstanceConfig callerConfig, Sleeper sleeper) {
        // validate and use a snapshot: a later change of the caller's bean must not bypass validation
        JiraInstanceConfig config = callerConfig.copy();
        config.validate(name);
        this.name = name;
        this.deployment = config.deploymentType();
        this.baseUrl = config.getBaseUrl();
        this.transport = new HttpTransport(name, config, deployment, sleeper);
        this.operationNanos = config.getOperationTimeout().toNanos();
        this.deadlineNanos = 0;
    }

    private JiraClient(JiraClient base, long deadlineNanos) {
        this.name = base.name;
        this.deployment = base.deployment;
        this.baseUrl = base.baseUrl;
        this.transport = base.transport;
        this.operationNanos = base.operationNanos;
        this.deadlineNanos = deadlineNanos;
    }

    /**
     * A view of this client for one operation: all calls made through it (a transition makes two,
     * a search one per page) share one deadline of {@code operation-timeout}, and the operation
     * fails when it expires. A client that was not made by this method treats every call as an
     * operation of its own.
     */
    public JiraClient forOperation() {
        return new JiraClient(this, System.nanoTime() + operationNanos);
    }

    /** The instance name. */
    public String name() {
        return name;
    }

    /** The deployment, which decides the REST API version and the shape of bodies. */
    public JiraDeployment deployment() {
        return deployment;
    }

    /** The URL of the issue in the Jira web UI. */
    public String browseUrl(String issueKey) {
        return baseUrl + "/browse/" + Uris.segment(issueKey);
    }

    /**
     * GET.
     *
     * @param resource what is called, for example {@code issue}; appears in error messages, so it
     *     contains no data
     * @param path the REST path below the API root, already percent-encoded
     * @param query query parameters by name (values are encoded here); may be empty
     * @throws JiraApiException for an HTTP failure, {@link JiraException} for transport problems
     */
    public JiraResult get(String resource, String path, Map<String, String> query) {
        return call("GET", resource, path, query, null);
    }

    /** POST of a JSON body; see {@link #get} for the parameters and failures. */
    public JiraResult post(String resource, String path, Map<String, Object> body) {
        return call("POST", resource, path, Map.of(), body);
    }

    /** PUT of a JSON body; see {@link #get} for the parameters and failures. */
    public JiraResult put(String resource, String path, Map<String, Object> body, Map<String, String> query) {
        return call("PUT", resource, path, query, body);
    }

    private JiraResult call(
            String method, String resource, String path, Map<String, String> query, Map<String, Object> body) {
        StringBuilder url =
                new StringBuilder(baseUrl).append(deployment.apiPath()).append(path);
        char separator = '?';
        for (Map.Entry<String, String> parameter : query.entrySet()) {
            url.append(separator)
                    .append(Uris.query(parameter.getKey()))
                    .append('=')
                    .append(Uris.query(parameter.getValue()));
            separator = '&';
        }
        JiraResult result = transport.execute(
                method,
                URI.create(url.toString()),
                body == null ? null : Json.write(body),
                resource,
                deadlineNanos != 0 ? deadlineNanos : System.nanoTime() + operationNanos);
        LOG.debug(
                "Jira instance '{}' ({}): {} {} answered HTTP {}",
                name,
                deployment.id(),
                method,
                resource,
                result.status());
        return result;
    }
}
