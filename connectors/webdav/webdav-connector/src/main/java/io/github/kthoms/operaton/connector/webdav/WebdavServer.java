/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav;

import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One validated WebDAV server: the base URL, the credentials and the HTTP client. Settings are
 * checked when the server is constructed, so an invalid configuration stops the engine at startup.
 * The credentials are never part of {@link #toString()}, of an exception message or of a log line.
 *
 * <p>Thread-safe: everything is immutable and the JDK {@link HttpClient} is thread-safe. A request
 * is made per call; the client keeps connections alive and needs no shutdown.
 */
public final class WebdavServer implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(WebdavServer.class);

    private final String name;
    private final WebdavServerConfig config;
    private final URI base;
    private final String authorization;
    private final HttpClient client;
    private volatile boolean closed;

    /**
     * @param name the name calls select it by
     * @param config the settings; copied, so a later change has no effect
     * @throws WebdavConnectorException for an invalid configuration
     */
    public WebdavServer(String name, WebdavServerConfig config) {
        WebdavServerConfig copy = config.copy();
        this.name = name;
        this.base = copy.validate(name);
        if ("http".equals(base.getScheme()) && !WebdavServerConfig.isLoopbackLiteral(base.getHost())) {
            // validate() let it pass because allow-insecure-http is set
            LOG.warn(
                    "WebDAV server '{}': allow-insecure-http is set, credentials are sent unencrypted over plain http",
                    name);
        }
        this.authorization = copy.getBearerToken() != null
                ? "Bearer " + copy.getBearerToken()
                : "Basic "
                        + Base64.getEncoder()
                                .encodeToString((copy.getUsername() + ":" + copy.getPassword())
                                        .getBytes(StandardCharsets.UTF_8));
        // the secrets are not kept in the public view
        this.config = copy.copyWithoutSecrets();
        this.client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(copy.getConnectTimeout())
                .build();
    }

    /** The name the server was registered with. */
    public String name() {
        return name;
    }

    /** A copy of the settings without the secrets. */
    public WebdavServerConfig config() {
        return config.copyWithoutSecrets();
    }

    /**
     * Starts one operation. The session's deadline ({@code max-call-duration}) starts now; use one
     * session per operation (a session is cheap and carries the deadline of one call) and close it.
     *
     * @throws WebdavConnectorException when the server was closed
     */
    public WebdavSession open() {
        if (closed) {
            throw new WebdavConnectorException("WebDAV server '" + name + "' is closed");
        }
        return new WebdavSession(this);
    }

    @Override
    public void close() {
        closed = true;
    }

    URI base() {
        return base;
    }

    String authorization() {
        return authorization;
    }

    HttpClient client() {
        return client;
    }

    Duration requestTimeout() {
        return config.getRequestTimeout();
    }

    Duration maxCallDuration() {
        return config.getMaxCallDuration();
    }

    WebdavServerConfig settings() {
        return config;
    }

    @Override
    public String toString() {
        return "WebdavServer[" + name + ", " + config + "]";
    }
}
