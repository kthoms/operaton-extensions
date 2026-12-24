/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence;

import io.github.kthoms.operaton.connector.confluence.internal.Json;
import io.github.kthoms.operaton.connector.confluence.internal.Uris;
import java.net.URI;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The REST calls of one configured Confluence instance. Obtain it from {@link
 * ConfluenceInstanceRegistry#instance(String)}, or create one directly for use outside the engine. The
 * operations of the connectors are built from {@link #get}, {@link #post}, {@link #put} and {@link
 * #upload}; paths are relative to the base URL, composed with {@link #v2(String)} and {@link
 * #content(String)} from the REST API roots of the {@linkplain #deployment() deployment}.
 *
 * <p>Thread-safe: the configuration is not modified, and the underlying HTTP client is shared by
 * all callers. A call blocks for the HTTP round trip and, on HTTP 429, for Confluence's {@code
 * Retry-After} up to {@code max-retry-wait}, {@code max-retries} times.
 */
public final class ConfluenceClient {

    private static final Logger LOG = LoggerFactory.getLogger(ConfluenceClient.class);

    private final String name;
    private final ConfluenceDeployment deployment;
    private final String baseUrl;
    private final HttpTransport transport;
    private final long operationNanos;
    /** The {@link System#nanoTime()} the current operation ends at; 0 when this client is not bound to an operation. */
    private final long deadlineNanos;

    /**
     * @param name the instance name, used in log and error messages
     * @param config the configuration
     * @throws ConfluenceException when the configuration is invalid
     */
    public ConfluenceClient(String name, ConfluenceInstanceConfig config) {
        this(name, config, Sleeper.real());
    }

    ConfluenceClient(String name, ConfluenceInstanceConfig callerConfig, Sleeper sleeper) {
        // validate and use a snapshot: a later change of the caller's bean must not bypass validation
        ConfluenceInstanceConfig config = callerConfig.copy();
        config.validate(name);
        this.name = name;
        this.deployment = config.deploymentType();
        this.baseUrl = config.getBaseUrl();
        this.transport = new HttpTransport(name, config, deployment, sleeper);
        this.operationNanos = config.getMaxCallDuration().toNanos();
        this.deadlineNanos = 0;
    }

    private ConfluenceClient(ConfluenceClient base, long deadlineNanos) {
        this.name = base.name;
        this.deployment = base.deployment;
        this.baseUrl = base.baseUrl;
        this.transport = base.transport;
        this.operationNanos = base.operationNanos;
        this.deadlineNanos = deadlineNanos;
    }

    /**
     * A view of this client for one operation: all calls made through it (an update makes two,
     * a search one per page) share one deadline of {@code max-call-duration}, and the operation
     * fails when it expires. A client that was not made by this method treats every call as an
     * operation of its own.
     */
    public ConfluenceClient forOperation() {
        return new ConfluenceClient(this, System.nanoTime() + operationNanos);
    }

    /** The instance name. */
    public String name() {
        return name;
    }

    /** The deployment, which decides the REST API roots and the shape of bodies. */
    public ConfluenceDeployment deployment() {
        return deployment;
    }

    /** Whether this is Confluence Cloud (REST API v2 available). */
    public boolean isCloud() {
        return deployment == ConfluenceDeployment.CLOUD;
    }

    /** A path of the REST API v2 (Cloud only), for example {@code /pages/123}. */
    public String v2(String path) {
        if (deployment.v2Path() == null) {
            throw new ConfluenceException(
                    "Confluence instance '" + name + "': the REST API v2 exists on Confluence Cloud only");
        }
        return deployment.v2Path() + path;
    }

    /** A path of the REST API v1 ({@code /content}, {@code /search}), on Cloud below {@code /wiki/rest/api}. */
    public String content(String path) {
        return deployment.contentPath() + path;
    }

    /**
     * The URL of a page in the Confluence web UI.
     *
     * @param webui the {@code _links.webui} member of the answer, a path below the web root, for example
     *     {@code /spaces/DOC/pages/123/Title}; the host is always the configured base URL, never one from an answer
     * @throws ConfluenceException when {@code webui} is not such a path (see {@link #isWebPath})
     */
    public String webUrl(String webui) {
        if (!isWebPath(webui)) {
            throw new ConfluenceException("Confluence instance '" + name
                    + "' answered a web UI link that is not a path below the web root (it must start with a single"
                    + " '/' and hold no control characters or spaces); the page URL is not built from it");
        }
        return baseUrl + deployment.webPath() + webui;
    }

    /**
     * Whether {@code webui} can be appended to the base URL without changing its host: it starts with one {@code /}
     * (not {@code //}, which would be a host; text without it such as {@code @evil.example/x} would end the base
     * URL's host) and holds no control character, space or backslash.
     */
    public static boolean isWebPath(String webui) {
        if (webui == null || webui.isEmpty() || webui.charAt(0) != '/' || webui.startsWith("//")) {
            return false;
        }
        return webui.chars().noneMatch(c -> c <= ' ' || c == 0x7f || c == '\\');
    }

    /**
     * GET.
     *
     * @param resource what is called, for example {@code page}; appears in error messages, so it
     *     contains no data
     * @param path the REST path below the API root, already percent-encoded
     * @param query query parameters by name (values are encoded here); may be empty
     * @throws ConfluenceApiException for an HTTP failure, {@link ConfluenceException} for transport problems
     */
    public ConfluenceResult get(String resource, String path, Map<String, String> query) {
        return call("GET", resource, path, query, null);
    }

    /**
     * GET of a link a previous answer gave ({@code _links.next} of a Cloud search: a cursor), never a URL: the link is
     * a path relative to the web root ({@code /wiki} on Cloud), it must be {@link #isWebPath a path below the web
     * root} that is {@code prefix} or starts with {@code prefix} and {@code ?}, and the host is always the
     * configured base URL.
     *
     * @param prefix the REST path the link must address, for example {@code /rest/api/content/search}
     * @throws ConfluenceException when the link is not such a path; the link itself is not echoed
     */
    public ConfluenceResult getLink(String resource, String link, String prefix) {
        boolean addresses = link != null && (link.equals(prefix) || link.startsWith(prefix + "?"));
        if (!addresses || !isWebPath(link) || link.contains("/../") || link.contains("#")) {
            throw new ConfluenceException("Confluence instance '" + name + "' answered a next link for " + resource
                    + " that is not a path of " + prefix + " below the web root; it is not followed");
        }
        URI uri;
        try {
            uri = URI.create(baseUrl + deployment.webPath() + link);
        } catch (IllegalArgumentException e) {
            throw new ConfluenceException("Confluence instance '" + name + "' answered a next link for " + resource
                    + " that is not a valid URI path; it is not followed");
        }
        return exchange("GET", resource, uri, null, "application/json; charset=utf-8", false);
    }

    /** POST of a JSON body; see {@link #get} for the parameters and failures. */
    public ConfluenceResult post(String resource, String path, Map<String, Object> body) {
        return call("POST", resource, path, Map.of(), body);
    }

    /** PUT of a JSON body; see {@link #get} for the parameters and failures. */
    public ConfluenceResult put(String resource, String path, Map<String, Object> body, Map<String, String> query) {
        return call("PUT", resource, path, query, body);
    }

    /**
     * POST of one file as {@code multipart/form-data} (the attachment upload); see {@link #get} for the
     * parameters and failures. The {@code X-Atlassian-Token: no-check} header Confluence requires for it is set.
     *
     * @param fileName the name of the attachment
     * @param contentType the media type of the file
     * @param content the bytes of the file
     * @param fields further text parts of the form, for example {@code comment} and {@code minorEdit}
     */
    public ConfluenceResult upload(
            String resource,
            String path,
            String fileName,
            String contentType,
            byte[] content,
            Map<String, String> fields) {
        Multipart form = Multipart.of(fileName, contentType, content, fields);
        return execute("POST", resource, path, Map.of(), form.body(), form.contentType(), true);
    }

    private ConfluenceResult call(
            String method, String resource, String path, Map<String, String> query, Map<String, Object> body) {
        return execute(
                method,
                resource,
                path,
                query,
                body == null ? null : Json.write(body).getBytes(java.nio.charset.StandardCharsets.UTF_8),
                "application/json; charset=utf-8",
                false);
    }

    private ConfluenceResult execute(
            String method,
            String resource,
            String path,
            Map<String, String> query,
            byte[] body,
            String contentType,
            boolean noCheck) {
        StringBuilder url = new StringBuilder(baseUrl).append(path);
        char separator = '?';
        for (Map.Entry<String, String> parameter : query.entrySet()) {
            url.append(separator)
                    .append(Uris.query(parameter.getKey()))
                    .append('=')
                    .append(Uris.query(parameter.getValue()));
            separator = '&';
        }
        return exchange(method, resource, URI.create(url.toString()), body, contentType, noCheck);
    }

    private ConfluenceResult exchange(
            String method, String resource, URI uri, byte[] body, String contentType, boolean noCheck) {
        ConfluenceResult result = transport.execute(
                method,
                uri,
                body,
                contentType,
                noCheck,
                resource,
                deadlineNanos != 0 ? deadlineNanos : System.nanoTime() + operationNanos);
        LOG.debug(
                "Confluence instance '{}' ({}): {} {} answered HTTP {}",
                name,
                deployment.id(),
                method,
                resource,
                result.status());
        return result;
    }
}
