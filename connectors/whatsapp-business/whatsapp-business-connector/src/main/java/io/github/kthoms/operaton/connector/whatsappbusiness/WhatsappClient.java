/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness;

import io.github.kthoms.operaton.connector.whatsappbusiness.internal.Json;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sends messages through the WhatsApp Business Cloud API (Graph API) over the JDK {@link HttpClient}: explicit
 * timeouts that bound the whole answer, answers read up to {@value #MAX_RESPONSE_BYTES} bytes, a bounded retry on
 * throttling (HTTP 429 or one of the Graph throttling codes 4, 80007, 130429, 131048, 131056) that honours {@code Retry-After} only up to {@code max-retry-wait}, and error messages that
 * never contain the access token. The host is the configured {@code base-url} (Graph API by default), never a value
 * from a process variable.
 *
 * <p>Thread-safe: the {@link HttpClient} is, and this class holds no mutable state. Only throttling is retried (the
 * message was not accepted then): a transport
 * failure, a timeout or a server error may mean the message was accepted, and sending it again would deliver it twice.
 */
public final class WhatsappClient {

    private static final Logger LOG = LoggerFactory.getLogger(WhatsappClient.class);

    /** The largest answer body read; a send answer is a few hundred bytes. */
    public static final int MAX_RESPONSE_BYTES = 1024 * 1024;

    private static final int MAX_QUOTED = 300;
    private static final int MAX_FIELD_LENGTH = 255;

    private final WhatsappBusinessConfig config;
    private final Sleeper sleeper;
    private final HttpClient http;
    private final URI messagesUri;

    public WhatsappClient(WhatsappBusinessConfig config) {
        this(config, Sleeper.real());
    }

    WhatsappClient(WhatsappBusinessConfig config, Sleeper sleeper) {
        // a snapshot: a later change of the caller's object must not change the endpoint or token of a running client
        this.config = config.copy();
        this.config.validate();
        this.sleeper = sleeper;
        warnOnInsecureHttp(this.config);
        this.http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(this.config.getConnectTimeout())
                .build();
        String base = this.config.getBaseUrl().strip();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        this.messagesUri = URI.create(base + "/" + this.config.getApiVersion().strip() + "/"
                + this.config.getPhoneNumberId().strip() + "/messages");
    }

    /** SEC-3: {@code allow-insecure-http} lets the access token travel in clear text to a remote host; say so at startup. */
    private static void warnOnInsecureHttp(WhatsappBusinessConfig config) {
        URI uri = URI.create(config.getBaseUrl().strip());
        String host = uri.getHost();
        if (config.isAllowInsecureHttp()
                && "http".equalsIgnoreCase(uri.getScheme())
                && !WhatsappBusinessConfig.isLoopback(host)) {
            LOG.warn(
                    "WhatsApp Business: allow-insecure-http is set and base-url {} is plain http to a host that is not"
                            + " a loopback address; the access token and the messages travel unencrypted",
                    uri.getScheme() + "://" + host);
        }
    }

    /** A copy of the validated configuration (changing it changes nothing). */
    public WhatsappBusinessConfig config() {
        return config.copy();
    }

    /**
     * Sends one message and returns what WhatsApp confirmed.
     *
     * @param payload the request body of {@code POST /{phone-number-id}/messages}, built by {@link WhatsappParams}
     * @throws WhatsappApiException when the Graph API answers with an error
     * @throws WhatsappBusinessException when the call cannot be made (transport, timeout) or an error answer is too
     *     large; a success (2xx) answer that is too large is a confirmation without ids, with a warning
     */
    public SendResult send(Map<String, Object> payload) {
        HttpRequest request = HttpRequest.newBuilder(messagesUri)
                .timeout(config.getRequestTimeout())
                .header("Accept", "application/json")
                .header("Content-Type", "application/json; charset=utf-8")
                .header("Authorization", "Bearer " + config.getAccessToken())
                .POST(HttpRequest.BodyPublishers.ofString(Json.write(payload), StandardCharsets.UTF_8))
                .build();
        long start = System.nanoTime();
        Duration slept = Duration.ZERO;
        int retries = 0;
        while (true) {
            Answer answer = attempt(request);
            if (answer.status() >= 200 && answer.status() <= 299) {
                return confirmation(answer);
            }
            if (!throttled(answer)) {
                throw rejected(answer, null);
            }
            Duration requested = answer.retryAfter();
            Duration wait = requested != null ? requested : config.getRetryDelay();
            if (wait.compareTo(config.getMaxRetryWait()) > 0) {
                throw rejected(
                        answer, "asks to wait " + wait + ", more than max-retry-wait " + config.getMaxRetryWait());
            }
            if (retries >= config.getMaxRetries()) {
                throw rejected(
                        answer, "is still rate limited after " + retries + (retries == 1 ? " retry" : " retries"));
            }
            Duration elapsed = Duration.ofNanos(System.nanoTime() - start);
            if (slept.compareTo(elapsed) > 0) {
                elapsed = slept; // a sleeper that does not really sleep (tests) still counts
            }
            if (elapsed.plus(wait).plus(config.getRequestTimeout()).compareTo(config.getMaxCallDuration()) > 0) {
                throw rejected(
                        answer,
                        "is rate limited and another attempt after " + wait + " could pass max-call-duration "
                                + config.getMaxCallDuration());
            }
            retries++;
            LOG.warn(
                    "WhatsApp Business throttled a send (HTTP {}, error code {}); retry {}/{} after {}",
                    answer.status(),
                    graphCode(answer),
                    retries,
                    config.getMaxRetries(),
                    wait);
            slept = slept.plus(wait);
            try {
                sleeper.sleep(wait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new WhatsappBusinessException("Interrupted while waiting to retry a WhatsApp Business send", e);
            }
        }
    }

    /**
     * Whether the answer says the call was throttled: HTTP 429 or one of the throttling error codes (4, 80007,
     * 130429, 131048, 131056). Meta's error reference describes them as limits reached before the message is sent, so
     * the message was not accepted and repeating the call cannot deliver it twice.
     */
    private static boolean throttled(Answer answer) {
        return WhatsappErrorKind.of(answer.status(), graphCode(answer)) == WhatsappErrorKind.RATE_LIMITED;
    }

    private static Integer graphCode(Answer answer) {
        if (answer.json() != null
                && answer.json().get("error") instanceof Map<?, ?> error
                && error.get("code") instanceof Number number) {
            return number.intValue();
        }
        return null;
    }

    private SendResult confirmation(Answer answer) {
        Map<String, Object> json = answer.json();
        String id = null;
        String recipient = null;
        String status = null;
        if (json != null) {
            if (json.get("messages") instanceof List<?> messages
                    && !messages.isEmpty()
                    && messages.get(0) instanceof Map<?, ?> first) {
                id = text(first.get("id"));
                status = text(first.get("message_status"));
            }
            if (json.get("contacts") instanceof List<?> contacts
                    && !contacts.isEmpty()
                    && contacts.get(0) instanceof Map<?, ?> first) {
                recipient = text(first.get("wa_id"));
            }
        }
        if (answer.oversized()) {
            LOG.warn(
                    "WhatsApp Business accepted a send (HTTP {}) but the answer is larger than {} bytes and was not"
                            + " read; the message id, recipient and status stay unset",
                    answer.status(),
                    MAX_RESPONSE_BYTES);
        } else if (id == null) {
            // ERR-9: WhatsApp accepted the call (2xx); failing now would make the job retry send the message again
            LOG.warn(
                    "WhatsApp Business accepted a send (HTTP {}) but the answer carries no message id; the result"
                            + " variables stay unset",
                    answer.status());
        }
        return new SendResult(id, recipient, status);
    }

    /** A scalar text of a confirmation; one that is blank, not a text or longer than {@value #MAX_FIELD_LENGTH} is unreadable. */
    private static String text(Object value) {
        return value instanceof String s && !s.isBlank() && s.length() <= MAX_FIELD_LENGTH ? s : null;
    }

    /** One HTTP answer: status, the parsed body ({@code null} when it is not a JSON object) and {@code Retry-After}. */
    private record Answer(int status, Map<String, Object> json, Duration retryAfter, boolean oversized) {}

    private Answer attempt(HttpRequest request) {
        try {
            HttpResponse<byte[]> response = awaitWithin(
                    http.sendAsync(request, info -> new BoundedBody(MAX_RESPONSE_BYTES, info.statusCode())),
                    config.getRequestTimeout());
            Map<String, Object> json = null;
            try {
                json = Json.readObject(new String(response.body(), StandardCharsets.UTF_8));
            } catch (WhatsappBusinessException notJson) {
                LOG.debug("WhatsApp Business: the answer (HTTP {}) is not a JSON object", response.statusCode());
            }
            return new Answer(response.statusCode(), json, retryAfter(response), false);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new WhatsappBusinessException("Interrupted while calling WhatsApp Business", e);
        } catch (AnswerTooLargeException e) {
            if (e.status >= 200 && e.status <= 299) {
                // ERR-9: WhatsApp accepted the message; failing now would make the job retry send it again
                return new Answer(e.status, null, null, true);
            }
            throw new WhatsappBusinessException("WhatsApp Business: the answer is larger than " + MAX_RESPONSE_BYTES
                    + " bytes; it was not read further");
        } catch (IOException e) {
            throw new WhatsappBusinessException(
                    "Cannot call WhatsApp Business: " + e.getClass().getSimpleName()
                            + " (check base-url, the network and the timeouts)",
                    e);
        }
    }

    /**
     * The wait the API asked for ({@code Retry-After}: integer seconds or an HTTP date, RFC 9110 section 10.2.3), or
     * {@code null} when absent or unusable. A negative or unparseable value is logged at WARN and ignored (the
     * configured retry delay applies); an HTTP date in the past is zero.
     */
    private static Duration retryAfter(HttpResponse<?> response) {
        String value = response.headers().firstValue("Retry-After").orElse(null);
        if (value == null) {
            return null;
        }
        String text = value.strip();
        try {
            long seconds = Long.parseLong(text);
            if (seconds < 0) {
                LOG.warn("WhatsApp Business: Retry-After is negative and is ignored; using retry-delay");
                return null;
            }
            return Duration.ofSeconds(seconds);
        } catch (NumberFormatException notSeconds) {
            try {
                Duration until = Duration.between(
                        ZonedDateTime.now(), ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME));
                return until.isNegative() ? Duration.ZERO : until;
            } catch (DateTimeParseException notDate) {
                LOG.warn("WhatsApp Business: Retry-After is neither a number of seconds nor an HTTP date and is"
                        + " ignored; using retry-delay");
                return null;
            }
        }
    }

    private WhatsappApiException rejected(Answer answer, String detail) {
        Integer code = graphCode(answer);
        String description = "";
        String trace = "";
        if (answer.json() != null && answer.json().get("error") instanceof Map<?, ?> error) {
            if (error.get("message") instanceof String text) {
                description = clean(text);
            }
            if (error.get("fbtrace_id") instanceof String id) {
                trace = clean(id);
            }
        }
        WhatsappErrorKind kind = WhatsappErrorKind.of(answer.status(), code);
        String message = "WhatsApp Business: the send failed with HTTP " + answer.status()
                + (code != null ? " error code " + code : "") + " (" + kind + ")"
                + (detail != null ? ", it " + detail : "")
                + (description.isEmpty() ? "" : ": " + description)
                + (trace.isEmpty() ? "" : " [fbtrace_id " + trace + "]");
        return new WhatsappApiException(message, answer.status(), code, kind, answer.retryAfter());
    }

    /** The API's text without any secret of this account, on one line and cut. */
    private String clean(String text) {
        String cleaned = text.strip().replaceAll("\\p{Cntrl}+", " ").replaceAll("\\s+", " ");
        for (String secret : config.secrets()) {
            cleaned = cleaned.replace(secret, "***");
        }
        return cleaned.length() > MAX_QUOTED ? cleaned.substring(0, MAX_QUOTED) + "..." : cleaned;
    }

    /**
     * Waits for the complete answer (headers and body) for at most {@code deadline}: {@code HttpRequest.Builder.timeout}
     * alone only bounds the wait for the headers. An answer that arrived in full at the moment the deadline passed is
     * returned, never discarded, because discarding it would repeat a call that was carried out.
     */
    private static <T> HttpResponse<T> awaitWithin(CompletableFuture<HttpResponse<T>> exchange, Duration deadline)
            throws IOException, InterruptedException {
        try {
            return exchange.get(deadline.toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            if (exchange.cancel(true)) {
                throw new HttpTimeoutException("no complete response within " + deadline.toMillis() + " ms");
            }
            return outcome(exchange);
        } catch (InterruptedException e) {
            exchange.cancel(true);
            throw e;
        } catch (ExecutionException e) {
            throw failure(e);
        }
    }

    private static <T> HttpResponse<T> outcome(CompletableFuture<HttpResponse<T>> done)
            throws IOException, InterruptedException {
        try {
            return done.get();
        } catch (ExecutionException e) {
            throw failure(e);
        }
    }

    private static IOException failure(ExecutionException e) {
        Throwable cause = e.getCause();
        for (Throwable t = cause; t != null && t.getCause() != t; t = t.getCause()) {
            if (t instanceof AnswerTooLargeException tooLarge) {
                return tooLarge;
            }
        }
        if (cause instanceof IOException io) {
            return io;
        }
        if (cause instanceof Error error) {
            throw error;
        }
        return new IOException("the HTTP exchange failed", cause);
    }

    /** An answer body over the cap: the exchange is cancelled as soon as the cap is passed. */
    private static final class AnswerTooLargeException extends IOException {
        private static final long serialVersionUID = 1L;

        private final int status;

        AnswerTooLargeException(int status) {
            super("answer body over the cap");
            this.status = status;
        }
    }

    /** Collects an answer body up to {@code max} bytes and fails beyond it, so an oversized answer never sits in memory. */
    private static final class BoundedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final int max;
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private Flow.Subscription subscription;

        private final int status;

        BoundedBody(int max, int status) {
            this.max = max;
            this.status = status;
        }

        @Override
        public CompletionStage<byte[]> getBody() {
            return result;
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription;
            subscription.request(Long.MAX_VALUE);
        }

        @Override
        public void onNext(List<ByteBuffer> items) {
            if (result.isDone()) {
                return;
            }
            for (ByteBuffer item : items) {
                if (out.size() + (long) item.remaining() > max) {
                    subscription.cancel();
                    result.completeExceptionally(new AnswerTooLargeException(status));
                    return;
                }
                byte[] chunk = new byte[item.remaining()];
                item.get(chunk);
                out.write(chunk, 0, chunk.length);
            }
        }

        @Override
        public void onError(Throwable failure) {
            result.completeExceptionally(failure);
        }

        @Override
        public void onComplete() {
            result.complete(out.toByteArray());
        }
    }
}
