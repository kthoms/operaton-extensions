/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.rss.internal;

import io.github.kthoms.operaton.connector.rss.RssConnectorException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.ssl.DefaultClientTlsStrategy;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.io.CloseMode;
import org.apache.hc.core5.util.Timeout;

/**
 * One HTTP GET with a connect timeout, a deadline for the whole exchange (headers and body) and a cap on the body
 * size; redirects are never followed here. Built on Apache HttpClient 5 (classic API) for one reason: its connection
 * manager resolves host names through a {@link Resolver} of ours, and connects to exactly the addresses that resolver
 * returns, so the address check of the host policy and the connection use the same DNS answer (no DNS rebinding
 * between the two). TLS keeps the client's defaults: the JVM's trust store, host name verification and SNI on the
 * host name of the URL. No proxy is used (a proxy would resolve the name itself, past the check), no cookies are kept,
 * no request is retried and the body is not decompressed. Not API.
 *
 * <p>The exchange runs on an executor of daemon threads that this object owns, so the caller can stop waiting at the
 * deadline and abort it. {@link #close()} shuts the executor and the client down (aborting an exchange still running),
 * after which the object refuses new exchanges. Closing is idempotent. Thread-safe.
 */
public final class BoundedHttp implements AutoCloseable {

    private final AtomicInteger threads = new AtomicInteger();

    /**
     * Resolves a host name to the addresses the connection may use, after checking them; throws an {@link
     * RssConnectorException} for a host that must not be called.
     */
    @FunctionalInterface
    public interface Resolver {
        /**
         * @param host the host name or address literal of the request
         * @return the addresses to connect to, never empty
         */
        InetAddress[] resolve(String host);
    }

    /**
     * A completed exchange: status, the {@code Location}, {@code ETag}, {@code Last-Modified} and {@code Content-Type}
     * headers ({@code null} when absent) and the bounded body.
     */
    public record Response(
            int status, String location, String etag, String lastModified, String contentType, byte[] body) {}

    private final ExecutorService executor;
    private final CloseableHttpClient client;
    private volatile boolean closed;

    /**
     * @param connectTimeout the longest wait for a connection
     * @param resolver the only way the client resolves host names
     */
    public BoundedHttp(Duration connectTimeout, Resolver resolver) {
        this.executor = Executors.newCachedThreadPool(task -> {
            Thread thread = new Thread(task, "operaton-rss-http-" + threads.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
        this.client = HttpClients.custom()
                .setConnectionManager(PoolingHttpClientConnectionManagerBuilder.create()
                        .setDnsResolver(new CheckingDnsResolver(resolver))
                        .setTlsSocketStrategy(DefaultClientTlsStrategy.createDefault())
                        .setDefaultConnectionConfig(ConnectionConfig.custom()
                                .setConnectTimeout(Timeout.of(connectTimeout))
                                .build())
                        .build())
                .disableRedirectHandling()
                .disableAutomaticRetries()
                .disableCookieManagement()
                .disableContentCompression()
                .disableAuthCaching()
                .build();
    }

    /**
     * Sends a GET and reads at most {@code maxBodyBytes} of the body, all within {@code deadline}.
     *
     * @param uri the address, already checked against the allow-list
     * @param headers the request headers, values already checked (no control characters)
     * @param host the host, for the messages
     * @param deadline the longest the whole exchange, body included, may take from now; positive
     * @param configuredTimeout the configured request timeout, named in the message
     * @throws RssConnectorException on a refused address, a timeout, an I/O failure or a body over the cap
     * @throws IllegalStateException when this object is closed
     */
    public Response exchange(
            URI uri,
            Map<String, String> headers,
            String host,
            long maxBodyBytes,
            Duration deadline,
            Duration configuredTimeout) {
        if (closed) {
            throw new IllegalStateException("The HTTP client of the RSS connector is closed");
        }
        HttpGet request = new HttpGet(uri);
        headers.forEach(request::setHeader);
        Timeout remaining = Timeout.ofMilliseconds(Math.max(1, deadline.toMillis()));
        request.setConfig(RequestConfig.custom()
                .setConnectionRequestTimeout(remaining)
                .setResponseTimeout(remaining)
                .setRedirectsEnabled(false)
                .build());
        Future<Response> future =
                executor.submit(() -> client.execute(request, response -> read(response, request, host, maxBodyBytes)));
        try {
            return future.get(Math.max(1, deadline.toMillis()), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            request.cancel();
            future.cancel(true);
            throw timedOut(host, configuredTimeout, e);
        } catch (InterruptedException e) {
            request.cancel();
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new RssConnectorException("Interrupted while downloading the feed from " + host, e);
        } catch (ExecutionException e) {
            throw failure(e.getCause(), host, configuredTimeout);
        }
    }

    private static Response read(ClassicHttpResponse response, HttpGet request, String host, long maxBodyBytes)
            throws IOException {
        HttpEntity entity = response.getEntity();
        byte[] body = new byte[0];
        String contentType = header(response, "Content-Type");
        // only the body of a 200 is a feed: the body of a redirect, a 304 or an error is never kept
        // (the client drains it after this handler returns, bounded by the request deadline, not by size)
        if (entity != null && response.getCode() == 200) {
            if (entity.getContentLength() > maxBodyBytes) {
                request.cancel(); // drop the connection instead of draining the body
                throw tooLarge(host, maxBodyBytes);
            }
            try (InputStream in = entity.getContent()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                long total = 0;
                for (int n; (n = in.read(buffer)) != -1; ) {
                    total += n;
                    if (total > maxBodyBytes) {
                        request.cancel(); // drop the connection instead of draining the body
                        throw tooLarge(host, maxBodyBytes);
                    }
                    out.write(buffer, 0, n);
                }
                body = out.toByteArray();
            }
        }
        return new Response(
                response.getCode(),
                header(response, "Location"),
                header(response, "ETag"),
                header(response, "Last-Modified"),
                contentType,
                body);
    }

    private static RssConnectorException failure(Throwable cause, String host, Duration configuredTimeout) {
        for (Throwable t = cause; t != null; t = t.getCause()) {
            if (t instanceof RssConnectorException refused) {
                return refused; // the resolver refused the address, or the body was over the cap
            }
        }
        if (cause instanceof InterruptedIOException) {
            // SocketTimeoutException, ConnectTimeoutException and ConnectionRequestTimeoutException are all of this
            // kind
            return timedOut(host, configuredTimeout, cause);
        }
        // the message of a network exception can quote the URL or the address: type and host only
        return new RssConnectorException(
                "The download of the feed from %s failed (%s)"
                        .formatted(
                                host,
                                cause == null ? "unknown" : cause.getClass().getSimpleName()),
                cause == null ? null : new RssConnectorException.LibraryFailure(cause));
    }

    private static RssConnectorException tooLarge(String host, long maxBodyBytes) {
        return new RssConnectorException(
                "The feed from %s is larger than the limit of %d bytes (maxFeedBytes)".formatted(host, maxBodyBytes));
    }

    /** The first value of a header, or {@code null} when the server sent none (an optional header). */
    private static String header(ClassicHttpResponse response, String name) {
        Header header = response.getFirstHeader(name);
        return header == null ? null : header.getValue();
    }

    private static RssConnectorException timedOut(String host, Duration deadline, Throwable cause) {
        return new RssConnectorException(
                "The download of the feed from %s took longer than %s (requestTimeout)".formatted(host, deadline),
                new RssConnectorException.LibraryFailure(cause));
    }

    /** Shuts the client and its executor down; an exchange still running is aborted. Idempotent. */
    @Override
    public void close() {
        closed = true;
        executor.shutdownNow();
        client.close(CloseMode.IMMEDIATE);
    }

    /**
     * Whether {@link #close()} was called.
     *
     * @return {@code true} once closed
     */
    public boolean isClosed() {
        return closed;
    }

    /** The client's only name resolution: our checking resolver, nothing else. */
    private record CheckingDnsResolver(Resolver resolver) implements DnsResolver {

        @Override
        public InetAddress[] resolve(String host) {
            return resolver.resolve(host);
        }

        @Override
        public List<InetSocketAddress> resolve(String host, int port) {
            List<InetSocketAddress> addresses = new ArrayList<>();
            for (InetAddress address : resolver.resolve(host)) {
                addresses.add(new InetSocketAddress(address, port));
            }
            return addresses;
        }

        @Override
        public String resolveCanonicalHostname(String host) throws UnknownHostException {
            // used for authentication schemes only, which this client does not use: no lookup
            return host;
        }
    }
}
