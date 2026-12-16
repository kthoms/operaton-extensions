/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram;

import io.github.kthoms.operaton.connector.telegram.internal.Json;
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The Bot API calls of one bot over the JDK {@link HttpClient}: JSON and multipart requests, explicit timeouts that bound
 * the whole answer, the bounded retry on flood control (HTTP 429) and error messages that never contain the bot token.
 * The token is part of every request URL, so URLs are never logged or put into a message.
 *
 * <p>Thread-safe: the {@link HttpClient} is, and this class holds no other mutable state. Only flood control is
 * retried; a transport failure or a server error is not, because the call may have been carried out and repeating a
 * {@code sendMessage} would post it twice.
 */
public final class TelegramClient {

    private static final Logger LOG = LoggerFactory.getLogger(TelegramClient.class);
    private static final int MAX_QUOTED = 200;
    private static final int MAX_RESPONSE_BYTES = 8 * 1024 * 1024;

    private final String name;
    private final TelegramBotConfig config;
    private final Sleeper sleeper;
    private final HttpClient http;
    private final String endpoint;

    public TelegramClient(String name, TelegramBotConfig config) {
        this(name, config, Sleeper.real());
    }

    TelegramClient(String name, TelegramBotConfig config, Sleeper sleeper) {
        this.name = name;
        // a snapshot: a later change of the caller's object must not change the URL or token of a running client
        this.config = config.copy();
        this.config.validate(name);
        this.sleeper = sleeper;
        this.http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(config.getConnectTimeout())
                .build();
        String base = config.getBaseUrl().strip();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        this.endpoint = base + "/bot" + config.getToken() + "/";
    }

    /** The name of the bot. */
    public String name() {
        return name;
    }

    /** A copy of the bot's validated configuration (changing it changes nothing). */
    public TelegramBotConfig config() {
        return config.copy();
    }

    /**
     * Runs a validated call and returns the Bot API's {@code result}.
     *
     * @throws TelegramApiException when Telegram answers with an error
     * @throws TelegramException when the call cannot be made (transport, timeout) or the answer is malformed
     */
    public Object execute(TelegramCall call) {
        return invoke(call.operation().method(), call.fields(), call.upload(), config.getRequestTimeout());
    }

    /**
     * Calls {@code getUpdates} once.
     *
     * @param offset the first {@code update_id} wanted (confirms all before it), or {@code null}
     * @param allowedUpdates the update types to receive
     */
    public List<Map<String, Object>> getUpdates(Long offset, List<String> allowedUpdates) {
        Map<String, Object> fields = new LinkedHashMap<>();
        if (offset != null) {
            fields.put("offset", offset);
        }
        fields.put("timeout", config.getPollTimeout().toSeconds());
        fields.put("limit", config.getPollLimit());
        fields.put("allowed_updates", allowedUpdates);
        Object result =
                invoke("getUpdates", fields, null, config.getRequestTimeout().plus(config.getPollTimeout()));
        if (!(result instanceof List<?> list)) {
            throw new TelegramException("Telegram bot '" + name + "': getUpdates returned no list");
        }
        List<Map<String, Object>> updates = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> map)) {
                throw new TelegramException(
                        "Telegram bot '" + name + "': getUpdates returned an element that is not an object");
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> update = (Map<String, Object>) map;
            updates.add(update);
        }
        return updates;
    }

    /** Calls {@code deleteWebhook} (needed before {@code getUpdates} works); pending updates are kept. */
    public void deleteWebhook() {
        invoke("deleteWebhook", Map.of("drop_pending_updates", false), null, config.getRequestTimeout());
    }

    /** Calls {@code setWebhook} with the secret token and the update types to deliver. */
    public void setWebhook(String url, String secretToken, List<String> allowedUpdates) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("url", url);
        fields.put("secret_token", secretToken);
        fields.put("allowed_updates", allowedUpdates);
        invoke("setWebhook", fields, null, config.getRequestTimeout());
    }

    private Object invoke(String method, Map<String, Object> fields, TelegramCall.Upload upload, Duration timeout) {
        HttpRequest request = request(method, fields, upload, timeout);
        long start = System.nanoTime();
        Duration slept = Duration.ZERO;
        int retries = 0;
        while (true) {
            Answer answer = send(request, method, timeout);
            if (answer.status() != 429) {
                return result(method, answer);
            }
            Duration requested = answer.retryAfter();
            Duration wait = requested != null ? requested : config.getRetryDelay();
            if (wait.compareTo(config.getMaxRetryWait()) > 0) {
                throw rejected(
                        method,
                        answer,
                        "asks to wait " + wait + ", more than max-retry-wait " + config.getMaxRetryWait());
            }
            if (retries >= config.getMaxRetries()) {
                throw rejected(
                        method,
                        answer,
                        "is still rate limited after " + retries + (retries == 1 ? " retry" : " retries"));
            }
            Duration elapsed = Duration.ofNanos(System.nanoTime() - start);
            if (slept.compareTo(elapsed) > 0) {
                elapsed = slept; // a sleeper that does not really sleep (tests) still counts
            }
            // max-call-duration: the next attempt must be able to finish inside it, whatever it takes
            if (elapsed.plus(wait).plus(timeout).compareTo(config.getMaxCallDuration()) > 0) {
                throw rejected(
                        method,
                        answer,
                        "is rate limited and another attempt after " + wait + " could pass max-call-duration "
                                + config.getMaxCallDuration());
            }
            retries++;
            LOG.warn(
                    "Telegram bot '{}' answered 429 to {}; retry {}/{} after {}",
                    name,
                    method,
                    retries,
                    config.getMaxRetries(),
                    wait);
            slept = slept.plus(wait);
            try {
                sleeper.sleep(wait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new TelegramException(
                        "Interrupted while waiting to retry " + method + " of bot '" + name + "'", e);
            }
        }
    }

    private HttpRequest request(
            String method, Map<String, Object> fields, TelegramCall.Upload upload, Duration timeout) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(endpoint + method))
                .timeout(timeout)
                .header("Accept", "application/json");
        if (upload == null) {
            return builder.header("Content-Type", "application/json; charset=utf-8")
                    .POST(HttpRequest.BodyPublishers.ofString(Json.write(fields), StandardCharsets.UTF_8))
                    .build();
        }
        String boundary = "operaton-" + UUID.randomUUID();
        return builder.header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(multipart(boundary, fields, upload)))
                .build();
    }

    static byte[] multipart(String boundary, Map<String, Object> fields, TelegramCall.Upload upload) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        fields.forEach((field, value) -> {
            String text = value instanceof CharSequence ? value.toString() : Json.write(value);
            write(out, "--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + field + "\"\r\n\r\n");
            out.writeBytes(text.getBytes(StandardCharsets.UTF_8));
            write(out, "\r\n");
        });
        write(
                out,
                "--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + upload.field() + "\"; filename=\""
                        + upload.fileName().replaceAll("[\"\\r\\n\\\\]", "_") + "\"\r\nContent-Type: "
                        + upload.contentType().replaceAll("[\\r\\n]", "") + "\r\n\r\n");
        out.writeBytes(upload.content());
        write(out, "\r\n--" + boundary + "--\r\n");
        return out.toByteArray();
    }

    private static void write(ByteArrayOutputStream out, String text) {
        out.writeBytes(text.getBytes(StandardCharsets.UTF_8));
    }

    /** One HTTP answer: status and the parsed body ({@code null} when it is not a JSON object). */
    private record Answer(int status, Map<String, Object> json) {
        Duration retryAfter() {
            if (json != null
                    && json.get("parameters") instanceof Map<?, ?> parameters
                    && parameters.get("retry_after") instanceof Number seconds) {
                return Duration.ofSeconds(seconds.longValue());
            }
            return null;
        }
    }

    private Answer send(HttpRequest request, String method, Duration timeout) {
        try {
            HttpResponse<byte[]> response =
                    awaitWithin(http.sendAsync(request, info -> new BoundedBody(MAX_RESPONSE_BYTES)), timeout);
            byte[] body = response.body();
            Map<String, Object> json = null;
            try {
                json = Json.readObject(new String(body, StandardCharsets.UTF_8));
            } catch (TelegramException notJson) {
                LOG.debug(
                        "Telegram bot '{}': the answer to {} (HTTP {}) is not a JSON object",
                        name,
                        method,
                        response.statusCode());
            }
            return new Answer(response.statusCode(), json);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new TelegramException("Interrupted while calling " + method + " of bot '" + name + "'", e);
        } catch (AnswerTooLargeException e) {
            throw new TelegramException("Telegram bot '" + name + "': the answer to " + method + " is larger than "
                    + MAX_RESPONSE_BYTES + " bytes; it was not read further");
        } catch (IOException e) {
            throw new TelegramException(
                    "Cannot call " + method + " of bot '" + name + "': "
                            + e.getClass().getSimpleName() + " (check base-url, the network and the timeouts)",
                    e);
        }
    }

    private Object result(String method, Answer answer) {
        Map<String, Object> json = answer.json();
        boolean ok = json != null && Boolean.TRUE.equals(json.get("ok"));
        if (answer.status() >= 200 && answer.status() <= 299 && ok) {
            if (!json.containsKey("result") || json.get("result") == null) {
                throw new TelegramException("Telegram bot '" + name + "': the answer to " + method + " has no result");
            }
            return json.get("result");
        }
        throw rejected(method, answer, null);
    }

    private TelegramApiException rejected(String method, Answer answer, String detail) {
        int code = answer.status();
        String description = "";
        if (answer.json() != null) {
            if (answer.json().get("error_code") instanceof Number number) {
                code = number.intValue();
            }
            if (answer.json().get("description") instanceof String text) {
                description = clean(text);
            }
        }
        String message = "Telegram bot '" + name + "': " + method + " failed with HTTP " + answer.status()
                + (code != answer.status() ? " error_code " + code : "")
                + (detail != null ? " (" + detail + ")" : "")
                + (description.isEmpty() ? "" : ": " + description);
        return new TelegramApiException(message, code, description, answer.retryAfter());
    }

    /** Telegram's description without any secret of this bot, on one line and cut. */
    private String clean(String text) {
        String cleaned = text.strip().replaceAll("\\s+", " ");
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

        AnswerTooLargeException() {
            super("answer body over the cap");
        }
    }

    /**
     * Collects an answer body up to {@code max} bytes and fails with {@link AnswerTooLargeException} beyond it, so an
     * oversized answer never sits in memory in full.
     */
    private static final class BoundedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final int max;
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private Flow.Subscription subscription;

        BoundedBody(int max) {
            this.max = max;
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
                    result.completeExceptionally(new AnswerTooLargeException());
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
