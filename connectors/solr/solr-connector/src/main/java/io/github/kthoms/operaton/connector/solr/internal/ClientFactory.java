/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr.internal;

import io.github.kthoms.operaton.connector.solr.SolrConnectionProperties;
import io.github.kthoms.operaton.connector.solr.SolrConnectorException;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import org.apache.solr.client.solrj.impl.HttpJdkSolrClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Validates the endpoint, credentials, TLS settings and timeouts of one connection and builds its SolrJ client (the
 * JDK HTTP client based {@link HttpJdkSolrClient}, javabin, answers read through {@link CappedResponseParser}).
 * Stateless.
 */
public final class ClientFactory {

    private static final Logger LOG = LoggerFactory.getLogger(ClientFactory.class);

    private ClientFactory() {}

    /**
     * The client of a connection.
     *
     * @throws SolrConnectorException when a setting is invalid; the message names the setting, never a credential
     */
    public static HttpJdkSolrClient client(String name, SolrConnectionProperties p) {
        URI base = baseUrl(name, p.getBaseUrl());
        boolean https = "https".equals(base.getScheme());
        Duration connectTimeout = positive(name, "connect-timeout", p.getConnectTimeout());
        Duration requestTimeout = positive(name, "request-timeout", p.getRequestTimeout());
        long cap = p.getMaxResponseBytes();
        if (cap < 1 || cap > SolrConnectionProperties.MAX_RESPONSE_BYTES_LIMIT) {
            throw new SolrConnectorException("Connection '" + name + "': max-response-bytes must be between 1 and "
                    + SolrConnectionProperties.MAX_RESPONSE_BYTES_LIMIT + ", but is " + cap);
        }
        boolean tlsSettings = notBlank(p.getTrustStore()) || notBlank(p.getKeyStore());
        if (!https && tlsSettings) {
            throw new SolrConnectorException("Connection '" + name
                    + "': TLS settings (trust-store, key-store) are set but base-url is not https; they would be"
                    + " ignored and traffic would be sent in clear text");
        }
        if (!https) {
            checkPlainHttp(name, p, base.getHost());
        }
        boolean user = notBlank(p.getUsername());
        boolean password = p.getPassword() != null && !p.getPassword().isEmpty();
        if (user != password) {
            throw new SolrConnectorException("Connection '" + name + "': "
                    + (user ? "'username' is set but 'password' is not" : "'password' is set but 'username' is not"));
        }

        HttpJdkSolrClient.Builder builder = new HttpJdkSolrClient.Builder(base.toString())
                .withConnectionTimeout(connectTimeout.toMillis(), TimeUnit.MILLISECONDS)
                .withRequestTimeout(requestTimeout.toMillis(), TimeUnit.MILLISECONDS)
                .withIdleTimeout(requestTimeout.toMillis(), TimeUnit.MILLISECONDS)
                .withResponseParser(new CappedResponseParser(cap))
                // a redirect could lead the credentials to another host (SEC-6); Solr itself never redirects
                .withFollowRedirects(false)
                // HTTP/1.1 also for plain http: no probing HEAD request before each update
                .useHttp1_1(true);
        if (user) {
            builder.withBasicAuthCredentials(p.getUsername(), p.getPassword());
        }
        if (https) {
            builder.withSSLContext(TlsContexts.create(name, p));
        }
        return builder.build();
    }

    /**
     * The message of a failure caused by an answer over {@code max-response-bytes}, or {@code null} when
     * {@code failure} has another cause.
     */
    public static String responseTooLarge(Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            if (t instanceof CappedResponseParser.ResponseTooLargeException) {
                return t.getMessage();
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return null;
    }

    /**
     * The validated base URL: http or https, a host, no credentials, query or fragment; a trailing slash is dropped.
     * The URL text never appears in a message, since a rejected one may contain credentials.
     */
    static URI baseUrl(String name, String text) {
        if (text == null || text.isBlank()) {
            throw new SolrConnectorException("Connection '" + name + "': base-url is required");
        }
        URI uri;
        try {
            uri = new URI(text.trim());
        } catch (URISyntaxException e) {
            throw new SolrConnectorException(
                    "Connection '" + name + "': base-url is not a valid URL (" + e.getReason() + ")");
        }
        String scheme = uri.getScheme() == null ? null : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme) || uri.getHost() == null) {
            throw new SolrConnectorException(
                    "Connection '" + name + "': base-url must be http://host:port/solr or https://host:port/solr");
        }
        if (uri.getRawUserInfo() != null) {
            throw new SolrConnectorException(
                    "Connection '" + name + "': credentials must not be part of base-url; use username and password");
        }
        if (uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new SolrConnectorException("Connection '" + name + "': base-url must not have a query or a fragment");
        }
        String path = uri.getRawPath() == null ? "" : uri.getRawPath().replaceAll("/+$", "");
        try {
            return new URI(scheme, null, uri.getHost(), uri.getPort(), path.isEmpty() ? null : path, null, null);
        } catch (URISyntaxException e) {
            throw new SolrConnectorException(
                    "Connection '" + name + "': base-url is not a valid URL (" + e.getReason() + ")");
        }
    }

    /** Plain http only to a loopback host unless {@code allow-insecure-http} is set, which logs a warning (SEC-3). */
    private static void checkPlainHttp(String name, SolrConnectionProperties p, String host) {
        if (isLoopback(host)) {
            return;
        }
        if (!p.isAllowInsecureHttp()) {
            throw new SolrConnectorException("Connection '" + name + "': base-url (host " + host
                    + ") uses plain http for a host that is not a loopback address; use https or set"
                    + " allow-insecure-http (credentials and documents would travel in clear text)");
        }
        LOG.warn(
                "solr connection '{}': plain http to a non-loopback host ({}): allow-insecure-http is set, so"
                        + " credentials and documents travel in clear text",
                name,
                host);
    }

    static boolean isLoopback(String host) {
        String h = host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
        return h.equalsIgnoreCase("localhost")
                || h.equals("::1")
                || h.equals("0:0:0:0:0:0:0:1")
                || h.matches("127(\\.(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}");
    }

    private static Duration positive(String name, String what, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new SolrConnectorException(
                    "Connection '" + name + "': " + what + " must be positive, but is " + value);
        }
        return value;
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }
}
