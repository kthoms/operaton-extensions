/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The HTTP exchanges of one Vault connection: the namespace header, a deadline per request that
 * covers the complete answer and stays within the call's {@code max-call-duration}, answers read up
 * to {@value #MAX_BODY_BYTES} bytes, no redirects, and TLS with the configured CA file or the JVM's
 * trust store. Thread-safe: the {@link HttpClient} is.
 */
final class VaultHttp {

    private static final Logger LOG = LoggerFactory.getLogger(VaultHttp.class);

    /** The largest answer that is read. */
    static final int MAX_BODY_BYTES = 4 * 1024 * 1024;

    /**
     * An answer: the status, the parsed body ({@code null} when there is none or, for a lenient
     * request, when it could not be read) and its error texts.
     */
    record Answer(int status, JsonNode body, List<String> errors) {
        boolean ok() {
            return status >= 200 && status <= 299;
        }
    }

    private final String connection;
    private final VaultConnectionProperties config;
    private final Clock clock;
    private final HttpClient client;

    VaultHttp(String connection, VaultConnectionProperties config, Clock clock) {
        this.connection = connection;
        this.config = config;
        this.clock = clock;
        HttpClient.Builder builder = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(config.getConnectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER);
        if (config.getTlsCaFile() != null) {
            builder.sslContext(sslContext(connection, Path.of(config.getTlsCaFile())));
        }
        this.client = builder.build();
    }

    /** The clock the call deadlines are measured with. */
    Clock clock() {
        return clock;
    }

    /**
     * One request. The answer is returned whatever its status; the caller decides what an error
     * status means.
     *
     * @param method the HTTP method
     * @param path the path below the address, starting with {@code v1/}, segments already validated
     * @param body the request body, written as JSON, or {@code null}
     * @param token the Vault token, or {@code null} for a login
     * @param what what the request does, for messages; must not contain values
     * @param deadline when the whole call must be done
     * @param lenient whether a successful answer that cannot be read (too large, not JSON) is returned
     *     without a body instead of failing: for a request that changed Vault, where a failure would make
     *     the job retry repeat the change (ERR-9)
     */
    Answer send(String method, String path, Object body, String token, String what, Instant deadline, boolean lenient) {
        Duration timeout = attemptTimeout(what, deadline);
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(config.getAddress() + "/" + path))
                .timeout(timeout)
                .header("Accept", "application/json")
                .header("X-Vault-Request", "true");
        if (token != null) {
            request.header("X-Vault-Token", token);
        }
        if (config.getNamespace() != null) {
            request.header("X-Vault-Namespace", config.getNamespace());
        }
        if (body != null) {
            request.header("Content-Type", "application/json");
            request.method(
                    method,
                    HttpRequest.BodyPublishers.ofByteArray(
                            Json.write(body, "Vault " + what + " (connection '" + connection + "'): the request")));
        } else {
            request.method(method, HttpRequest.BodyPublishers.noBody());
        }
        HttpResponse<byte[]> response = exchange(request.build(), what, timeout);
        byte[] bytes = response.body();
        int status = response.statusCode();
        boolean ok = status >= 200 && status <= 299;
        long declared = response.headers().firstValueAsLong("Content-Length").orElse(-1);
        if (declared > MAX_BODY_BYTES || bytes.length > MAX_BODY_BYTES) {
            if (lenient && ok) {
                LOG.warn(
                        "Vault {} (connection '{}') answered HTTP {} with more than {} bytes; the answer is not read",
                        what,
                        connection,
                        status,
                        MAX_BODY_BYTES);
                return new Answer(status, null, List.of());
            }
            throw new VaultConnectorException("Vault " + what + " (connection '" + connection
                    + "'): the answer is larger than " + MAX_BODY_BYTES + " bytes");
        }
        JsonNode parsed = null;
        if (bytes.length > 0 && !(bytes.length == 1 && bytes[0] == '\n')) {
            String answer = "Vault " + what + " (connection '" + connection + "'): the answer (HTTP " + status + ")";
            if (ok && !lenient) {
                parsed = Json.read(bytes, answer);
            } else {
                try {
                    parsed = Json.read(bytes, answer);
                } catch (VaultConnectorException notJson) {
                    // an error answer of a proxy in front of Vault: the caller fails with the status; or the
                    // unreadable confirmation of a change, which the caller logs (ERR-9)
                    LOG.debug("{} is not a JSON document: {}", answer, notJson.getMessage());
                }
            }
        }
        return new Answer(status, parsed, errors(parsed));
    }

    /** The exception for an error answer: the call, the status and Vault's error texts, shortened. */
    VaultApiException failure(String what, Answer answer) {
        return new VaultApiException(message(what, answer), answer.status(), answer.errors());
    }

    /** The message of {@link #failure}: the call, the connection, the status and Vault's error texts. */
    String message(String what, Answer answer) {
        StringBuilder message = new StringBuilder("Vault ")
                .append(what)
                .append(" (connection '")
                .append(connection)
                .append("') failed with HTTP ")
                .append(answer.status());
        if (!answer.errors().isEmpty()) {
            String text = String.join("; ", answer.errors())
                    .replaceAll("\\p{Cntrl}+", " ")
                    .strip();
            if (text.length() > VaultApiException.MAX_ERROR_TEXT) {
                text = text.substring(0, VaultApiException.MAX_ERROR_TEXT) + "...";
            }
            message.append(": ").append(text);
        }
        return message.toString();
    }

    private static List<String> errors(JsonNode body) {
        List<String> errors = new ArrayList<>();
        if (body != null && body.path("errors").isArray()) {
            for (JsonNode error : body.path("errors")) {
                if (error.isTextual() && !error.asText().isBlank()) {
                    errors.add(error.asText());
                }
            }
        }
        return errors;
    }

    /** {@code request-timeout}, shortened to what is left of the call's {@code max-call-duration}. */
    private Duration attemptTimeout(String what, Instant deadline) {
        Duration left = Duration.between(clock.instant(), deadline);
        if (left.compareTo(Duration.ofMillis(1)) < 0) {
            throw new VaultConnectorException("Vault " + what + " (connection '" + connection
                    + "'): the call would take longer than max-call-duration " + config.getMaxCallDuration());
        }
        return left.compareTo(config.getRequestTimeout()) < 0 ? left : config.getRequestTimeout();
    }

    private HttpResponse<byte[]> exchange(HttpRequest request, String what, Duration timeout) {
        String where = "Vault " + what + " (connection '" + connection + "')";
        try {
            HttpResponse<byte[]> response = awaitWithin(
                    client.sendAsync(request, info -> {
                        long announced = info.headers()
                                .firstValueAsLong("Content-Length")
                                .orElse(-1);
                        // an announced size above the limit is refused below without reading the body
                        return new CappedBody(announced > MAX_BODY_BYTES ? 1 : MAX_BODY_BYTES + 1);
                    }),
                    timeout);
            return response;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new VaultConnectorException("Interrupted during " + where, e);
        } catch (HttpTimeoutException e) {
            throw new VaultConnectorException(
                    where + ": no complete answer within " + timeout.toMillis() + " ms (request-timeout "
                            + config.getRequestTimeout() + ", max-call-duration " + config.getMaxCallDuration() + ")",
                    e);
        } catch (IOException e) {
            throw new VaultConnectorException(
                    where + " cannot reach Vault: " + e.getClass().getSimpleName()
                            + " (check the address, the network and TLS)",
                    e);
        }
    }

    /**
     * Waits for {@code exchange} for at most {@code timeout}; {@code HttpRequest.timeout} alone does not
     * bound reading the body. An answer that is complete when the time is up is returned, not dropped.
     */
    static <T> HttpResponse<T> awaitWithin(CompletableFuture<HttpResponse<T>> exchange, Duration timeout)
            throws IOException, InterruptedException {
        try {
            return exchange.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            if (exchange.cancel(true)) {
                throw new HttpTimeoutException(
                        "no complete answer (headers and body) within " + timeout.toMillis() + " ms");
            }
            try {
                return exchange.get();
            } catch (ExecutionException failed) {
                throw unwrap(failed);
            }
        } catch (InterruptedException e) {
            exchange.cancel(true);
            throw e;
        } catch (ExecutionException e) {
            throw unwrap(e);
        }
    }

    private static IOException unwrap(ExecutionException e) {
        Throwable cause = e.getCause();
        if (cause instanceof IOException io) {
            return io;
        }
        if (cause instanceof Error error) {
            throw error;
        }
        return new IOException("the HTTP exchange failed", cause);
    }

    /** An SSL context that trusts the certificates of a PEM file. */
    private static SSLContext sslContext(String connection, Path caFile) {
        String where = "Vault connection '" + connection + "': tls-ca-file " + caFile;
        try (InputStream in = Files.newInputStream(caFile)) {
            Collection<? extends Certificate> certificates =
                    CertificateFactory.getInstance("X.509").generateCertificates(in);
            if (certificates.isEmpty()) {
                throw new VaultConnectorException(where + " contains no certificate");
            }
            KeyStore trust = KeyStore.getInstance(KeyStore.getDefaultType());
            trust.load(null, null);
            int i = 0;
            for (Certificate certificate : certificates) {
                trust.setCertificateEntry("ca-" + i++, certificate);
            }
            TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            factory.init(trust);
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(null, factory.getTrustManagers(), null);
            return context;
        } catch (IOException | GeneralSecurityException e) {
            throw new VaultConnectorException(where + " cannot be loaded as PEM certificates", e);
        }
    }

    /** Collects the first {@code keep} bytes of a body, then cancels the rest of it. */
    private static final class CappedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final int keep;
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private Flow.Subscription subscription;

        CappedBody(int keep) {
            this.keep = keep;
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription;
            subscription.request(Long.MAX_VALUE);
        }

        @Override
        public void onNext(List<ByteBuffer> buffers) {
            for (ByteBuffer buffer : buffers) {
                int take = Math.min(buffer.remaining(), keep - bytes.size());
                if (take > 0) {
                    byte[] chunk = new byte[take];
                    buffer.get(chunk);
                    bytes.write(chunk, 0, take);
                }
            }
            if (bytes.size() >= keep) {
                subscription.cancel();
                result.complete(bytes.toByteArray());
            }
        }

        @Override
        public void onError(Throwable failure) {
            result.completeExceptionally(failure);
        }

        @Override
        public void onComplete() {
            result.complete(bytes.toByteArray());
        }

        @Override
        public CompletionStage<byte[]> getBody() {
            return result;
        }
    }
}
