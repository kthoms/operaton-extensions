/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.mcp;

import io.github.kthoms.operaton.connector.mcp.internal.LongText;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientSseClientTransport;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpClientTransport;
import io.modelcontextprotocol.spec.McpError;
import io.modelcontextprotocol.spec.McpSchema;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import org.operaton.bpm.engine.delegate.BpmnError;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The MCP client side: resolves a call to a named connection or a plain URL and runs one operation against
 * the remote server with the official MCP Java SDK. Every call opens its own client session (initialize,
 * the operation, close), so the service holds no connection state, survives a server restart or an expired
 * session without repair, and is thread-safe under the job executor.
 */
public final class McpService {

    private static final Logger LOG = LoggerFactory.getLogger(McpService.class);
    private static final String CLIENT_NAME = "operaton-mcp-connector";
    private static final int MAX_ERROR_TEXT_CHARS = 200;
    private static final Set<String> RESERVED_HEADERS = Set.of(
            "authorization",
            "content-type",
            "accept",
            "host",
            "content-length",
            "connection",
            "mcp-session-id",
            "mcp-protocol-version",
            "last-event-id");

    /** Where a call goes: the connection (credentials) and the name it was configured under, null for a plain URL. */
    record Target(String name, McpConnection connection) {}

    private final Map<String, McpConnection> connections = new LinkedHashMap<>();
    private final List<URI> allowedUrls = new ArrayList<>();
    private final Duration defaultRequestTimeout;
    private final int maxResultChars;
    private final int stringVariableLimit;

    /**
     * @param connections the named connections (copied and validated)
     * @param allowedUrls URL prefixes (origin plus optional path) that the {@code url} input may call; empty
     *     refuses every direct {@code url} call, only the named connections remain
     * @param defaultRequestTimeout the request timeout of a {@code url} call
     * @param maxResultChars largest text a call may put into one output
     * @throws McpException if a connection or a value is invalid
     */
    public McpService(
            Map<String, McpConnection> connections,
            List<String> allowedUrls,
            Duration defaultRequestTimeout,
            int maxResultChars) {
        this(connections, allowedUrls, defaultRequestTimeout, maxResultChars, LongText.DEFAULT_STRING_VARIABLE_LIMIT);
    }

    /**
     * @param stringVariableLimit the longest text the delegate and the error variables store as a string
     *     variable, 1 to 4000: 2000 is the width of the engine's text column on Oracle, 4000 on the other
     *     databases; longer text is stored as a JSON object value
     * @throws McpException if a connection or a value is invalid, or the limit is outside 1 to 4000
     * @see #McpService(Map, List, Duration, int)
     */
    public McpService(
            Map<String, McpConnection> connections,
            List<String> allowedUrls,
            Duration defaultRequestTimeout,
            int maxResultChars,
            int stringVariableLimit) {
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
        if (defaultRequestTimeout == null || defaultRequestTimeout.isNegative() || defaultRequestTimeout.isZero()) {
            throw new McpException("default-request-timeout must be a positive duration");
        }
        if (maxResultChars < 1) {
            throw new McpException("max-result-chars must be at least 1");
        }
        connections.forEach((name, connection) -> {
            if (connection == null) {
                throw new McpException("MCP connection '" + name + "' has no settings");
            }
            McpConnection snapshot = new McpConnection(connection);
            snapshot.validate(name);
            this.connections.put(name, snapshot);
        });
        if (allowedUrls == null) {
            throw new McpException("allowed-urls must not be null");
        }
        for (String allowed : allowedUrls) {
            if (allowed == null || allowed.isBlank()) {
                throw new McpException("allowed-urls contains a blank entry");
            }
            URI uri = McpConnection.parseHttpUrl(allowed, "allowed-urls entry");
            if (uri.getRawQuery() != null || uri.getFragment() != null) {
                throw new McpException("allowed-urls entry must not have a query or fragment: " + allowed);
            }
            this.allowedUrls.add(uri.normalize());
        }
        this.defaultRequestTimeout = defaultRequestTimeout;
        this.maxResultChars = maxResultChars;
    }

    public int maxResultChars() {
        return maxResultChars;
    }

    /** The longest text stored as a string variable; longer text becomes a JSON object value. */
    public int stringVariableLimit() {
        return stringVariableLimit;
    }

    /** Finds the target of a call: exactly one of a connection name or a URL. */
    Target resolve(String connectionName, String url, String transport) {
        boolean named = connectionName != null && !connectionName.isBlank();
        boolean direct = url != null && !url.isBlank();
        if (named == direct) {
            throw new McpException("Name exactly one of 'connection' (a configured MCP connection) or 'url' "
                    + "(a server without credentials)");
        }
        if (named) {
            McpConnection connection = connections.get(connectionName.trim());
            if (connection == null) {
                throw new McpException(
                        "There is no MCP connection '" + connectionName + "'; configured: " + connections.keySet());
            }
            if (transport != null) {
                throw new McpException("The input 'transport' applies to the 'url' input only; the connection '"
                        + connectionName + "' sets its own transport");
            }
            return new Target(connectionName.trim(), connection);
        }
        McpConnection ad = new McpConnection();
        ad.setUrl(url.trim());
        if (transport != null) {
            ad.setTransport(McpConnection.Transport.parse(transport));
        }
        ad.setRequestTimeout(defaultRequestTimeout);
        ad.validate("url");
        ad.setUrl(requireUnambiguousPath(ad.getUrl()));
        if (allowedUrls.isEmpty()) {
            throw new McpException(
                    "The input 'url' is refused: no allowed-urls are configured, so a process may "
                            + "call only the named connections. List the server's origin in allowed-urls "
                            + "(operaton.extensions.connector.mcp.allowed-urls or McpPlugin.setAllowedUrls) or use a connection");
        }
        if (!allowed(URI.create(ad.getUrl()))) {
            throw new McpException(
                    "The MCP server URL " + ad.getUrl() + " is not covered by allowed-urls " + allowedUrls);
        }
        return new Target(null, ad);
    }

    /**
     * Normalizes the path of a process-supplied URL and refuses what makes it ambiguous: a percent-encoded dot
     * or slash or backslash, and a path parameter ({@code ;}), which servers decode or strip before they resolve
     * {@code ..}. The returned URL is the normalized one, so the path that is checked against {@code allowed-urls}
     * is the path that is sent.
     */
    static String requireUnambiguousPath(String url) {
        URI uri = URI.create(url.trim());
        String raw = uri.getRawPath() == null ? "" : uri.getRawPath().toLowerCase(Locale.ROOT);
        if (raw.contains("%2e") || raw.contains("%2f") || raw.contains("%5c") || raw.contains(";")) {
            throw new McpException("The MCP server URL's path must not contain an encoded dot, slash or backslash "
                    + "or a path parameter (';'); write the plain path");
        }
        return uri.normalize().toString();
    }

    /** Whether {@code uri} is on the origin of an allowed URL and below its path (compared as raw, normalized paths). */
    private boolean allowed(URI uri) {
        URI normalized = uri.normalize();
        String path = normalized.getRawPath() == null ? "" : normalized.getRawPath();
        for (URI entry : allowedUrls) {
            String prefix = entry.getRawPath() == null ? "" : entry.getRawPath();
            if (prefix.endsWith("/")) {
                prefix = prefix.substring(0, prefix.length() - 1);
            }
            if (sameOrigin(entry, normalized)
                    && (prefix.isEmpty() || path.equals(prefix) || path.startsWith(prefix + "/"))) {
                return true;
            }
        }
        return false;
    }

    private static boolean sameOrigin(URI a, URI b) {
        return a.getScheme().equalsIgnoreCase(b.getScheme())
                && a.getHost().equalsIgnoreCase(b.getHost())
                && port(a) == port(b);
    }

    private static int port(URI uri) {
        if (uri.getPort() >= 0) {
            return uri.getPort();
        }
        return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    /**
     * Opens a client session to the target, runs {@code action} and closes the session.
     *
     * @param what the operation, for error messages
     * @throws McpProtocolException if the server answers with a JSON-RPC error
     * @throws McpException on a transport problem, a timeout or an answer the SDK cannot read
     */
    <T> T execute(Target target, Map<String, String> extraHeaders, String what, Function<McpSyncClient, T> action) {
        McpConnection connection = target.connection();
        McpSyncClient client = newClient(connection, extraHeaders);
        try {
            client.initialize();
            return action.apply(client);
        } catch (McpError e) {
            throw protocolError(e, connection);
        } catch (McpException | BpmnError e) {
            throw e;
        } catch (RuntimeException e) {
            throw new McpException(
                    "The MCP call " + what + " to " + connection.displayUrl() + " failed: "
                            + e.getClass().getSimpleName()
                            + (e.getMessage() == null ? "" : ": " + redact(e.getMessage(), connection)),
                    sanitize(e, connection));
        } finally {
            close(client, connection);
        }
    }

    private McpSyncClient newClient(McpConnection connection, Map<String, String> extraHeaders) {
        McpClientTransport transport = switch (connection.getTransport()) {
            case STREAMABLE_HTTP ->
                HttpClientStreamableHttpTransport.builder(connection.baseUri())
                        .endpoint(connection.endpoint())
                        .customizeClient(client -> configure(client, connection))
                        .addHttpRequestCustomizer((request, method, endpoint, body, context) ->
                                headers(request, endpoint, connection, extraHeaders))
                        .build();
            case SSE ->
                HttpClientSseClientTransport.builder(connection.baseUri())
                        .sseEndpoint(connection.endpoint())
                        .customizeClient(client -> configure(client, connection))
                        .addHttpRequestCustomizer((request, method, endpoint, body, context) ->
                                headers(request, endpoint, connection, extraHeaders))
                        .build();
        };
        String version = McpService.class.getPackage().getImplementationVersion();
        return McpClient.sync(transport)
                .requestTimeout(connection.getRequestTimeout())
                .initializationTimeout(connection.getRequestTimeout())
                .clientInfo(new McpSchema.Implementation(CLIENT_NAME, version == null ? "development" : version))
                .build();
    }

    private static void configure(HttpClient.Builder client, McpConnection connection) {
        client.connectTimeout(connection.getConnectTimeout()).followRedirects(HttpClient.Redirect.NEVER);
    }

    private static void headers(
            HttpRequest.Builder request, URI endpoint, McpConnection connection, Map<String, String> extra) {
        // credentials go only to the origin of the connection: a server that names a message endpoint elsewhere is
        // refused
        if (!sameOrigin(URI.create(connection.getUrl()), endpoint)) {
            throw new McpException("The MCP server asked for a request to " + endpoint.getScheme() + "://"
                    + endpoint.getRawAuthority() + ", which is not the origin of the connection "
                    + connection.displayUrl() + "; the request is refused");
        }
        if (connection.getBearerToken() != null && !connection.getBearerToken().isBlank()) {
            request.header("Authorization", "Bearer " + connection.getBearerToken());
        }
        if (connection.getApiKey() != null && !connection.getApiKey().isBlank()) {
            request.header(connection.getApiKeyHeader(), connection.getApiKey());
        }
        connection.getHeaders().forEach(request::header);
        extra.forEach(request::header);
    }

    private static void close(McpSyncClient client, McpConnection connection) {
        try {
            if (!client.closeGracefully()) {
                LOG.warn("The MCP client session to {} did not close gracefully", connection.displayUrl());
            }
        } catch (RuntimeException e) {
            // the operation's own outcome (result or failure) stands; a failing close is logged, not hidden
            LOG.warn(
                    "Closing the MCP client session to {} failed: {}",
                    connection.displayUrl(),
                    redact(String.valueOf(e.getMessage()), connection),
                    sanitize(e, connection));
        }
    }

    private static McpProtocolException protocolError(McpError e, McpConnection connection) {
        McpSchema.JSONRPCResponse.JSONRPCError error = e.getJsonRpcError();
        String message = error == null || error.message() == null ? e.getMessage() : error.message();
        String shortened = message == null ? "(no message)" : redactAndCut(message, connection);
        return new McpProtocolException(error == null ? McpSchema.ErrorCodes.INTERNAL_ERROR : error.code(), shortened);
    }

    /** Replaces every credential of the connection in {@code text}, so that no error message can carry one. */
    static String redact(String text, McpConnection connection) {
        String result = text;
        List<String> secrets = new ArrayList<>();
        secrets.add(connection.getBearerToken());
        secrets.add(connection.getApiKey());
        secrets.addAll(connection.getHeaders().values());
        secrets.add(connection.rawQuery());
        for (String secret : secrets) {
            if (secret != null && !secret.isBlank()) {
                result = result.replace(secret, "[redacted]");
            }
        }
        return result;
    }

    /** A copy of the exception chain with every message redacted (and the stack traces kept), safe to attach as cause. */
    static Throwable sanitize(Throwable e, McpConnection connection) {
        RuntimeException copy = new RuntimeException(
                e.getClass().getName() + (e.getMessage() == null ? "" : ": " + redact(e.getMessage(), connection)),
                e.getCause() == null || e.getCause() == e ? null : sanitize(e.getCause(), connection));
        copy.setStackTrace(e.getStackTrace());
        return copy;
    }

    /** Redacts the connection's credentials in a server's text and cuts it to the length of an error message. */
    static String redactAndCut(String text, McpConnection connection) {
        String redacted = redact(text, connection);
        return redacted.length() > MAX_ERROR_TEXT_CHARS
                ? redacted.substring(0, MAX_ERROR_TEXT_CHARS) + "..."
                : redacted;
    }

    /** Headers of a process input may carry secrets: they obey the same plain-http rule as configured credentials. */
    static void requireSecureForHeaders(Target target, Map<String, String> inputHeaders) {
        if (!inputHeaders.isEmpty()) {
            McpConnection.requireSecureTransport(
                    URI.create(target.connection().getUrl()),
                    target.connection().isAllowInsecureHttp(),
                    "input headers: ");
        }
    }

    /**
     * Rejects a process-supplied header that would add a second value of a connection header (the API key
     * header or a fixed header).
     */
    static void requireNotConnectionHeader(Target target, Map<String, String> inputHeaders) {
        McpConnection connection = target.connection();
        for (String name : inputHeaders.keySet()) {
            boolean apiKey = connection.getApiKey() != null
                    && !connection.getApiKey().isBlank()
                    && name.equalsIgnoreCase(connection.getApiKeyHeader());
            boolean fixed = connection.getHeaders().keySet().stream().anyMatch(name::equalsIgnoreCase);
            if (apiKey || fixed) {
                throw new McpException("input headers: the header '" + name + "' is set by the connection "
                        + (target.name() == null ? connection.displayUrl() : "'" + target.name() + "'")
                        + " and cannot be added to");
            }
        }
    }

    /** Rejects header names the connector or the SDK sets itself. */
    static void requireSettableHeader(String name, String where) {
        if (name == null || name.isBlank()) {
            throw new McpException(where + ": a header name is blank");
        }
        if (RESERVED_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
            throw new McpException(
                    where + ": the header '" + name + "' is set by the connector and cannot be overridden");
        }
    }
}
