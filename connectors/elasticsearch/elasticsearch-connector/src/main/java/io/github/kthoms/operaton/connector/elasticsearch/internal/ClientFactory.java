/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.elasticsearch.internal;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.json.jackson.JacksonJsonpMapper;
import co.elastic.clients.transport.rest_client.RestClientTransport;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.kthoms.operaton.connector.elasticsearch.ElasticsearchConnectionProperties;
import io.github.kthoms.operaton.connector.elasticsearch.ElasticsearchConnectorException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import org.apache.http.Header;
import org.apache.http.HttpHost;
import org.apache.http.conn.ssl.NoopHostnameVerifier;
import org.apache.http.message.BasicHeader;
import org.elasticsearch.client.RestClient;
import org.elasticsearch.client.RestClientBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Builds the low-level REST client (endpoints, TLS, credentials, timeouts) and the Elasticsearch Java client on top of
 * it from the settings of one connection. Stateless.
 */
public final class ClientFactory {

    private static final Logger LOG = LoggerFactory.getLogger(ClientFactory.class);

    private ClientFactory() {}

    /** The official client over the given low-level client; JSON is read and written with the Jackson 2 of the engine. */
    public static ElasticsearchClient client(RestClient lowLevel) {
        return new ElasticsearchClient(new RestClientTransport(lowLevel, new JacksonJsonpMapper(new ObjectMapper())));
    }

    public static RestClient lowLevelClient(String name, ElasticsearchConnectionProperties p) {
        List<URI> uris = uris(name, p);
        Duration connectTimeout = positive(name, "connect-timeout", p.getConnectTimeout());
        Duration requestTimeout = positive(name, "request-timeout", p.getRequestTimeout());
        boolean https = uris.stream().anyMatch(uri -> "https".equalsIgnoreCase(uri.getScheme()));
        boolean tlsSettings = p.isInsecureSkipVerify() || notBlank(p.getTrustStore()) || notBlank(p.getKeyStore());
        if (!https && tlsSettings) {
            throw new ElasticsearchConnectorException("Connection '" + name
                    + "': TLS settings (trust-store, key-store, insecure-skip-verify) are set but no URI is https; "
                    + "they would be ignored and traffic would be sent in clear text");
        }
        if (https && p.isInsecureSkipVerify()) {
            LOG.warn(
                    "elasticsearch connection '{}': TLS verification is DISABLED (insecure-skip-verify); do not use this in production",
                    name);
        }
        String authorization = authorization(name, p);
        for (URI uri : uris) {
            checkTransport(name, p, uri);
        }
        javax.net.ssl.SSLContext ssl = https ? TlsContexts.create(p) : null;

        HttpHost[] hosts = uris.stream()
                .map(uri -> new HttpHost(
                        uri.getHost(),
                        uri.getPort() > 0 ? uri.getPort() : "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80,
                        uri.getScheme().toLowerCase(java.util.Locale.ROOT)))
                .toArray(HttpHost[]::new);
        RestClientBuilder builder = RestClient.builder(hosts)
                .setRequestConfigCallback(config -> config.setConnectTimeout(millis(connectTimeout))
                        .setConnectionRequestTimeout(millis(connectTimeout))
                        .setSocketTimeout(millis(requestTimeout)))
                .setHttpClientConfigCallback(http -> {
                    if (ssl != null) {
                        http.setSSLContext(ssl);
                        if (p.isInsecureSkipVerify()) {
                            http.setSSLHostnameVerifier(NoopHostnameVerifier.INSTANCE);
                        }
                    }
                    if (authorization != null) {
                        // preemptive: the credentials go with the first request, not after a 401
                        http.setDefaultHeaders(List.<Header>of(new BasicHeader("Authorization", authorization)));
                    }
                    return http;
                });
        String prefix = pathPrefix(name, uris);
        if (prefix != null) {
            builder.setPathPrefix(prefix);
        }
        return builder.build();
    }

    private static int millis(Duration d) {
        return (int) Math.min(d.toMillis(), Integer.MAX_VALUE);
    }

    private static String authorization(String name, ElasticsearchConnectionProperties p) {
        boolean basic = notBlank(p.getUsername());
        boolean apiKey = notBlank(p.getApiKey());
        if (basic && apiKey) {
            throw new ElasticsearchConnectorException(
                    "Connection '" + name + "': give either 'api-key' or 'username' and 'password', not both");
        }
        if (apiKey) {
            return "ApiKey " + p.getApiKey().trim();
        }
        if (basic && p.getPassword() == null) {
            throw new ElasticsearchConnectorException(
                    "Connection '" + name + "': 'username' is set but 'password' is not");
        }
        if (!basic && p.getPassword() != null && !p.getPassword().isBlank()) {
            throw new ElasticsearchConnectorException(
                    "Connection '" + name + "': 'password' is set but 'username' is not");
        }
        if (basic) {
            return "Basic "
                    + Base64.getEncoder()
                            .encodeToString((p.getUsername() + ":" + p.getPassword()).getBytes(StandardCharsets.UTF_8));
        }
        return null;
    }

    private static String pathPrefix(String name, List<URI> uris) {
        String prefix = null;
        for (URI uri : uris) {
            String path = uri.getPath() == null ? "" : uri.getPath().replaceAll("/+$", "");
            String normalized = path.isEmpty() ? null : path;
            if (prefix == null) {
                prefix = normalized;
            } else if (!prefix.equals(normalized)) {
                throw new ElasticsearchConnectorException(
                        "Connection '" + name + "': all URIs must have the same path prefix");
            }
        }
        return prefix;
    }

    /** Plain http only to a loopback host unless {@code allow-insecure-http} is set, which logs a warning (SEC-3). */
    private static void checkTransport(String name, ElasticsearchConnectionProperties p, URI uri) {
        if ("https".equalsIgnoreCase(uri.getScheme()) || isLoopback(uri.getHost())) {
            return;
        }
        if (!p.isAllowInsecureHttp()) {
            throw new ElasticsearchConnectorException("Connection '" + name + "': URI (host " + uri.getHost()
                    + ") uses plain http for a host that is not a loopback address; use https or set"
                    + " allow-insecure-http (credentials and data would travel in clear text)");
        }
        LOG.warn(
                "elasticsearch connection '{}': plain http to a non-loopback host ({}): allow-insecure-http is set, so"
                        + " credentials and data travel in clear text",
                name,
                uri.getHost());
    }

    private static boolean isLoopback(String host) {
        String h = host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
        return h.equalsIgnoreCase("localhost")
                || h.equals("::1")
                || h.equals("0:0:0:0:0:0:0:1")
                || h.matches("127(\\.(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}");
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    private static List<URI> uris(String name, ElasticsearchConnectionProperties p) {
        if (p.getUris() == null || p.getUris().isEmpty()) {
            throw new ElasticsearchConnectorException("Connection '" + name + "': at least one URI is required (uris)");
        }
        List<URI> result = new ArrayList<>();
        for (String text : p.getUris()) {
            URI uri;
            try {
                uri = URI.create(text.trim());
            } catch (IllegalArgumentException | NullPointerException e) {
                throw new ElasticsearchConnectorException("Connection '" + name + "': invalid URI '" + text + "'", e);
            }
            if (uri.getHost() == null
                    || !("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))) {
                throw new ElasticsearchConnectorException("Connection '" + name + "': invalid URI '" + text
                        + "' (expected http://host:port or https://host:port)");
            }
            if (uri.getUserInfo() != null) {
                throw new ElasticsearchConnectorException(
                        "Connection '" + name + "': credentials must not be part of a URI; use username and password");
            }
            result.add(uri);
        }
        return List.copyOf(result);
    }

    private static Duration positive(String name, String what, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new ElasticsearchConnectorException(
                    "Connection '" + name + "': " + what + " must be positive, but is " + value);
        }
        return value;
    }
}
