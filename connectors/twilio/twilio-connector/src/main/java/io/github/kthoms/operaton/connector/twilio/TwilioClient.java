/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.twilio;

import io.github.kthoms.operaton.connector.twilio.internal.Json;
import io.github.kthoms.operaton.connector.twilio.internal.Phones;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The HTTP calls of one Twilio account: authentication, timeouts, the bounded retry and error messages that
 * never contain a credential or a full phone number.
 *
 * <p>Retries: HTTP 429 with Twilio code 20429 (or without a Twilio error body) is repeated after the wait
 * Twilio asks for, because the request was not processed. A server error (5xx) is repeated for reads only: a
 * send that failed after Twilio may have accepted it would otherwise reach the recipient twice. A lost
 * connection or a timeout is never retried. Other 429 answers (for example Verify's "max check attempts reached", code 60202)
 * are results, not throttling, and fail at once.
 *
 * <p>Thread-safe: the {@link HttpClient} is, and this class holds no other mutable state. Redirects are not
 * followed, so the credentials never go to another host.
 */
public final class TwilioClient {

    private static final Logger LOG = LoggerFactory.getLogger(TwilioClient.class);
    private static final int MAX_BODY_BYTES = 1024 * 1024;
    private static final int MAX_QUOTED_BODY = 300;
    private static final int TOO_MANY_REQUESTS_CODE = 20429;
    private static final Pattern SID = Pattern.compile("[A-Z]{2}[0-9a-fA-F]{32}");

    private record Response(int status, HttpHeaders headers, String body) {
        boolean successful() {
            return status >= 200 && status <= 299;
        }
    }

    private final String account;
    private final TwilioAccountConfig config;
    private final Sleeper sleeper;
    private final HttpClient client;
    private final String authorization;

    TwilioClient(String account, TwilioAccountConfig config, Sleeper sleeper) {
        this.account = account;
        this.config = config;
        this.sleeper = sleeper;
        boolean token = config.getAuthToken() != null && !config.getAuthToken().isBlank();
        String user = token ? config.getAccountSid() : config.getApiKeySid();
        String password = token ? config.getAuthToken() : config.getApiKeySecret();
        this.authorization =
                "Basic " + Base64.getEncoder().encodeToString((user + ":" + password).getBytes(StandardCharsets.UTF_8));
        this.client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(config.getConnectTimeout())
                .build();
    }

    /** The name of the account in the configuration. */
    public String account() {
        return account;
    }

    public TwilioAccountConfig config() {
        return config;
    }

    /** Sends a message: {@code POST /Accounts/{sid}/Messages.json}. Never repeated after a server error. */
    public Map<String, Object> sendMessage(Map<String, List<String>> form) {
        URI uri = URI.create(config.getBaseUrl() + "/Accounts/" + config.getAccountSid() + "/Messages.json");
        return call("sending a message", "POST", uri, form, false, callbackSecrets(form));
    }

    /** Fetches a message: {@code GET /Accounts/{sid}/Messages/{messageSid}.json}. */
    public Map<String, Object> fetchMessage(String messageSid) {
        URI uri = URI.create(
                config.getBaseUrl() + "/Accounts/" + config.getAccountSid() + "/Messages/" + sid(messageSid) + ".json");
        return call("fetching message " + messageSid, "GET", uri, null, true, List.of());
    }

    /** Starts a verification: {@code POST /Services/{serviceSid}/Verifications}. Never repeated after a server error. */
    public Map<String, Object> startVerification(String serviceSid, Map<String, List<String>> form) {
        URI uri = URI.create(config.getVerifyBaseUrl() + "/Services/" + sid(serviceSid) + "/Verifications");
        return call("starting a verification in service " + serviceSid, "POST", uri, form, false, List.of());
    }

    /** Checks a code: {@code POST /Services/{serviceSid}/VerificationCheck}. Never repeated after a server error. */
    public Map<String, Object> checkVerification(String serviceSid, Map<String, List<String>> form) {
        URI uri = URI.create(config.getVerifyBaseUrl() + "/Services/" + sid(serviceSid) + "/VerificationCheck");
        return call("checking a verification code in service " + serviceSid, "POST", uri, form, false, List.of());
    }

    private static String sid(String value) {
        if (value == null || !SID.matcher(value).matches()) {
            throw new TwilioException("Not a Twilio SID (two capital letters and 32 hex digits)");
        }
        return value;
    }

    private String where() {
        return "Twilio account '" + account + "': ";
    }

    private Map<String, Object> call(
            String operation,
            String method,
            URI uri,
            Map<String, List<String>> form,
            boolean readOnly,
            List<String> scrub) {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri)
                .timeout(config.getRequestTimeout())
                .header("Accept", "application/json")
                .header("Authorization", authorization);
        if ("POST".equals(method)) {
            request.header("Content-Type", "application/x-www-form-urlencoded; charset=utf-8")
                    .POST(HttpRequest.BodyPublishers.ofString(encode(form), StandardCharsets.UTF_8));
        } else {
            request.GET();
        }
        HttpRequest built = request.build();
        long start = System.nanoTime();
        Duration slept = Duration.ZERO;
        int retries = 0;
        while (true) {
            Response response = send(operation, built);
            if (response.successful()) {
                return parse(operation, response);
            }
            ApiError error = ApiError.parse(response.body());
            boolean throttled =
                    response.status() == 429 && (error.code() == null || error.code() == TOO_MANY_REQUESTS_CODE);
            boolean serverError = readOnly && response.status() >= 500 && response.status() <= 599;
            Duration requested = retryAfter(response.headers());
            if (!throttled && !serverError) {
                throw failure(operation, response, error, requested, scrub, null);
            }
            Duration wait = requested != null ? requested : config.getRetryDelay();
            if (wait.compareTo(config.getMaxRetryWait()) > 0) {
                throw failure(
                        operation,
                        response,
                        error,
                        requested,
                        scrub,
                        "the service asks to wait " + wait + ", more than max-retry-wait " + config.getMaxRetryWait());
            }
            if (retries >= config.getMaxRetries()) {
                throw failure(
                        operation,
                        response,
                        error,
                        requested,
                        scrub,
                        "still failing after " + retries + (retries == 1 ? " retry" : " retries"));
            }
            Duration elapsed = Duration.ofNanos(System.nanoTime() - start);
            if (slept.compareTo(elapsed) > 0) {
                elapsed = slept; // a sleeper that does not really sleep (tests) still counts
            }
            // max-call-duration: the next attempt must be able to finish inside it, whatever it takes
            if (elapsed.plus(wait).plus(config.getRequestTimeout()).compareTo(config.getMaxCallDuration()) > 0) {
                throw failure(
                        operation,
                        response,
                        error,
                        requested,
                        scrub,
                        "not retrying: another attempt after " + wait + " could pass max-call-duration "
                                + config.getMaxCallDuration());
            }
            retries++;
            LOG.warn(
                    "{}HTTP {} while {}; retry {}/{} after {}",
                    where(),
                    response.status(),
                    operation,
                    retries,
                    config.getMaxRetries(),
                    wait);
            slept = slept.plus(wait);
            try {
                sleeper.sleep(wait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new TwilioException(where() + "interrupted while waiting to retry " + operation, e);
            }
        }
    }

    /**
     * One exchange, bounded as a whole: {@link HttpRequest#timeout} only covers the time until the response headers,
     * so the body is read inside the future and the caller waits for it with the same deadline. On expiry the
     * request is cancelled and the body stream closed.
     */
    private Response send(String operation, HttpRequest request) {
        Duration limit = config.getRequestTimeout();
        AtomicReference<InputStream> stream = new AtomicReference<>();
        CompletableFuture<HttpResponse<InputStream>> sent =
                client.sendAsync(request, HttpResponse.BodyHandlers.ofInputStream());
        CompletableFuture<Response> done = sent.thenApply(response -> {
            stream.set(response.body());
            try (InputStream in = response.body()) {
                byte[] bytes = in.readNBytes(MAX_BODY_BYTES + 1);
                if (bytes.length > MAX_BODY_BYTES) {
                    if (response.statusCode() >= 200 && response.statusCode() <= 299) {
                        throw new TwilioException(where() + "the response while " + operation
                                + " is larger than the allowed " + MAX_BODY_BYTES + " bytes");
                    }
                    // the status line arrives before the body: a non-2xx answer is classified by its status as
                    // always (retry, BPMN error, failure naming the status); only its oversized body is dropped
                    return new Response(response.statusCode(), response.headers(), "");
                }
                String body = new String(bytes, StandardCharsets.UTF_8);
                return new Response(response.statusCode(), response.headers(), body);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
        try {
            return done.get(limit.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            abandon(sent, done, stream);
            throw timeout(operation, limit, e);
        } catch (InterruptedException e) {
            abandon(sent, done, stream);
            Thread.currentThread().interrupt();
            throw new TwilioException(where() + "interrupted while " + operation, e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof HttpTimeoutException) {
                throw timeout(operation, limit, cause);
            }
            if (cause instanceof TwilioException oversize) {
                throw oversize;
            }
            if (cause instanceof UncheckedIOException unchecked) {
                cause = unchecked.getCause();
            }
            if (cause instanceof IOException io) {
                throw new TwilioException(
                        where() + "cannot reach Twilio while " + operation + ": "
                                + io.getClass().getSimpleName()
                                + " (check the base URL, the network and the timeouts; the request is not repeated "
                                + "because Twilio may have processed it)",
                        io);
            }
            throw new TwilioException(
                    where() + "unexpected failure while " + operation + ": "
                            + cause.getClass().getSimpleName(),
                    cause);
        }
    }

    private TwilioTimeoutException timeout(String operation, Duration limit, Throwable cause) {
        return new TwilioTimeoutException(
                where() + "timed out after " + limit + " while " + operation
                        + " (request-timeout covers the whole exchange including the body; the request is not"
                        + " repeated because Twilio may have processed it)",
                limit,
                cause);
    }

    private static void abandon(
            CompletableFuture<HttpResponse<InputStream>> sent,
            CompletableFuture<Response> done,
            AtomicReference<InputStream> stream) {
        sent.cancel(true);
        done.cancel(true);
        InputStream open = stream.get();
        if (open != null) {
            try {
                open.close();
            } catch (IOException e) {
                LOG.warn(
                        "Could not close the abandoned response body: {}",
                        e.getClass().getSimpleName());
            }
        }
    }

    private Map<String, Object> parse(String operation, Response response) {
        try {
            return Json.readObject(response.body());
        } catch (TwilioException e) {
            throw new TwilioException(
                    where() + "Twilio answered HTTP " + response.status() + " while " + operation
                            + " with a body that is not a JSON object",
                    e);
        }
    }

    private TwilioApiException failure(
            String operation, Response response, ApiError error, Duration retryAfter, List<String> scrub, String why) {
        StringBuilder message = new StringBuilder(where())
                .append(operation)
                .append(" failed: HTTP ")
                .append(response.status());
        if (error.code() != null) {
            message.append(", Twilio error ").append(error.code());
        }
        String text = error.message() != null ? error.message() : (error.parsed() ? null : response.body());
        if (text != null && !text.isBlank()) {
            message.append(": ").append(quote(text, scrub));
        }
        if (error.moreInfo() != null) {
            message.append(" (").append(quote(error.moreInfo(), scrub)).append(')');
        }
        if (why != null) {
            message.append("; ").append(why);
        }
        return new TwilioApiException(
                message.toString(), response.status(), error.code(), error.moreInfo(), retryAfter);
    }

    /**
     * {@code text} cut to a readable length and cleaned of this account's secrets, of the call's callback URL (it can
     * carry Basic credentials), of phone numbers and of email addresses.
     */
    String quote(String text, List<String> scrub) {
        String cleaned = text.strip().replaceAll("\\s+", " ");
        for (String secret : config.secrets()) {
            cleaned = cleaned.replace(secret, "***");
        }
        for (String secret : scrub) {
            cleaned = cleaned.replace(secret, "***");
        }
        cleaned = Phones.maskEmailsIn(Phones.maskIn(cleaned));
        if (cleaned.length() > MAX_QUOTED_BODY) {
            cleaned = cleaned.substring(0, MAX_QUOTED_BODY) + "...";
        }
        return cleaned;
    }

    /** The callback URLs of the account and the call, whole and as user information, so that none is echoed. */
    private List<String> callbackSecrets(Map<String, List<String>> form) {
        List<String> secrets = new java.util.ArrayList<>();
        List<String> urls = new java.util.ArrayList<>(form.getOrDefault("StatusCallback", List.of()));
        if (config.getDefaultStatusCallback() != null) {
            urls.add(config.getDefaultStatusCallback());
        }
        for (String url : urls) {
            secrets.add(url);
            try {
                String userInfo = URI.create(url).getRawUserInfo();
                if (userInfo != null && !userInfo.isEmpty()) {
                    secrets.add(userInfo);
                    int colon = userInfo.indexOf(':');
                    if (colon >= 0 && colon + 1 < userInfo.length()) {
                        secrets.add(userInfo.substring(colon + 1));
                    }
                }
            } catch (IllegalArgumentException e) {
                // validated before the call, so unreachable; the whole URL is scrubbed above regardless
                LOG.debug("Callback URL is not parseable for scrubbing");
            }
        }
        return secrets;
    }

    private static String encode(Map<String, List<String>> form) {
        StringBuilder out = new StringBuilder();
        form.forEach((name, values) -> {
            for (String value : values) {
                if (!out.isEmpty()) {
                    out.append('&');
                }
                out.append(URLEncoder.encode(name, StandardCharsets.UTF_8))
                        .append('=')
                        .append(URLEncoder.encode(value, StandardCharsets.UTF_8));
            }
        });
        return out.toString();
    }

    /**
     * The wait the service asked for ({@code Retry-After}), or {@code null} when absent or unusable. A negative,
     * non-finite or unparseable value is ignored (the configured retry delay applies), never passed on to a sleep; an
     * HTTP date in the past is zero.
     */
    static Duration retryAfter(HttpHeaders headers) {
        Optional<String> value = headers.firstValue("Retry-After");
        if (value.isEmpty()) {
            return null;
        }
        String text = value.get().trim();
        try {
            double seconds = Double.parseDouble(text);
            if (!Double.isFinite(seconds) || seconds < 0) {
                LOG.warn("Ignoring a negative or non-finite Retry-After value; using retry-delay");
                return null;
            }
            return Duration.ofMillis((long) Math.ceil(seconds * 1000));
        } catch (NumberFormatException notSeconds) {
            try {
                Duration until = Duration.between(
                        ZonedDateTime.now(), ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME));
                return until.isNegative() ? Duration.ZERO : until;
            } catch (DateTimeParseException notDate) {
                LOG.warn("Ignoring the unparseable Retry-After value; using retry-delay");
                return null;
            }
        }
    }

    /** What Twilio's error body says; all parts are optional. */
    private record ApiError(boolean parsed, Integer code, String message, String moreInfo) {

        static ApiError parse(String body) {
            try {
                Map<String, Object> json = Json.readObject(body);
                Object code = json.get("code");
                Integer number = code instanceof Number n ? Integer.valueOf(n.intValue()) : null;
                return new ApiError(true, number, text(json.get("message")), text(json.get("more_info")));
            } catch (TwilioException notTwilioError) {
                // not a Twilio error body (a proxy page, for example): the caller quotes the raw text instead
                return new ApiError(false, null, null, null);
            }
        }

        private static String text(Object value) {
            return value == null ? null : value.toString();
        }
    }
}
