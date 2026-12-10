/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.auditexport.internal;

import io.github.kthoms.operaton.plugin.auditexport.AuditEvent;
import io.github.kthoms.operaton.plugin.auditexport.AuditExportException;
import io.github.kthoms.operaton.plugin.auditexport.AuditSink;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * POSTs a batch per request. The batch counts as delivered only on a 2xx response; redirects are not followed (they
 * would forward the credentials and turn the POST into a GET) and are failures. The URL's user info and query string
 * are never logged: they may carry a token.
 */
public final class HttpSink implements AuditSink {

    private final URI url;
    private final EventEncoder encoder;
    private final String authorization;
    private final Map<String, String> headers;
    private final Duration timeout;
    private final HttpClient client;

    public HttpSink(
            URI url, EventEncoder encoder, String authorization, Map<String, String> headers, Duration timeout) {
        this.url = url;
        this.encoder = encoder;
        this.authorization = authorization;
        this.headers = Map.copyOf(headers);
        this.timeout = timeout;
        this.client = HttpClient.newBuilder()
                .connectTimeout(timeout)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        request("[]"); // fails now, at engine start, for a header the JDK client refuses
    }

    @Override
    public String describe() {
        StringBuilder sb = new StringBuilder(url.getScheme()).append("://").append(url.getHost());
        if (url.getPort() != -1) {
            sb.append(':').append(url.getPort());
        }
        return sb.append(url.getRawPath() == null ? "" : url.getRawPath()).toString();
    }

    @Override
    public void send(List<AuditEvent> batch) {
        HttpRequest request = request(encoder.httpBody(batch));
        HttpResponse<Void> response;
        try {
            response = client.send(request, HttpResponse.BodyHandlers.discarding());
        } catch (IOException e) {
            throw new AuditExportException(
                    "HTTP POST to " + describe() + " failed: " + e.getClass().getSimpleName() + ": " + e.getMessage(),
                    e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AuditExportException("HTTP POST to " + describe() + " was interrupted", e);
        }
        int status = response.statusCode();
        if (status < 200 || status > 299) {
            throw new AuditExportException("HTTP POST to " + describe() + " answered status " + status);
        }
    }

    private HttpRequest request(String body) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(url)
                .timeout(timeout)
                .header("Content-Type", encoder.httpContentType())
                .header("User-Agent", "operaton-audit-export");
        if (authorization != null) {
            builder.header("Authorization", authorization);
        }
        headers.forEach(builder::header);
        return builder.POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();
    }
}
