/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms.provider;

import io.github.kthoms.operaton.connector.sms.DeliveryOutcome;
import io.github.kthoms.operaton.connector.sms.DeliveryReport;
import io.github.kthoms.operaton.connector.sms.SmsException;
import io.github.kthoms.operaton.connector.sms.SmsMessage;
import io.github.kthoms.operaton.connector.sms.SmsProviderConfig;
import io.github.kthoms.operaton.connector.sms.SmsReference;
import io.github.kthoms.operaton.connector.sms.SmsSendException;
import io.github.kthoms.operaton.connector.sms.SmsSendResult;
import io.github.kthoms.operaton.connector.sms.callback.CallbackRejectedException;
import io.github.kthoms.operaton.connector.sms.callback.CallbackRequest;
import io.github.kthoms.operaton.connector.sms.internal.Forms;
import io.github.kthoms.operaton.connector.sms.internal.Json;
import io.github.kthoms.operaton.connector.sms.internal.Signatures;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Twilio Programmable Messaging: {@code POST /2010-04-01/Accounts/{AccountSid}/Messages.json}
 * (form-encoded, HTTP basic auth with an API key or the account SID and auth token; created messages
 * answer 201) and status callbacks verified with {@code X-Twilio-Signature} (Base64 HMAC-SHA1 of the
 * callback URL followed by the sorted POST parameters, keyed with the auth token).
 *
 * @see <a href="https://www.twilio.com/docs/messaging/api/message-resource">Message resource</a>
 * @see <a href="https://www.twilio.com/docs/usage/security">Webhook security</a>
 */
final class TwilioProvider implements SmsProvider {

    static final URI DEFAULT_BASE_URL = URI.create("https://api.twilio.com");

    /** The query parameter of the status-callback URL that carries the reference. */
    static final String REFERENCE_PARAMETER = "ref";

    private final SmsProviderConfig config;
    private final HttpTransport transport;
    private final URI messagesUri;
    private final String authorization;

    TwilioProvider(String name, SmsProviderConfig config) {
        this.config = config;
        this.transport = new HttpTransport(name, SmsProviderConfig.TWILIO, config);
        URI base = config.getBaseUrl() != null ? config.getBaseUrl() : DEFAULT_BASE_URL;
        this.messagesUri = URI.create(
                stripSlash(base.toString()) + "/2010-04-01/Accounts/" + config.getAccountSid() + "/Messages.json");
        String user = config.getApiKey() != null ? config.getApiKey() : config.getAccountSid();
        String password = config.getApiKey() != null ? config.getApiSecret() : config.getAuthToken();
        this.authorization =
                "Basic " + Base64.getEncoder().encodeToString((user + ":" + password).getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public String id() {
        return SmsProviderConfig.TWILIO;
    }

    /**
     * {@inheritDoc}
     *
     * <p>Twilio takes every message that {@link SmsMessage} accepts (E.164 numbers, 1 to 1600
     * characters, a sender or the configured Messaging Service); the reference travels in the status callback URL,
     * which has no documented length limit.
     */
    @Override
    public void validate(SmsMessage message, SmsReference reference) {
        // nothing beyond SmsMessage and SmsReference: see above
    }

    @Override
    public SmsSendResult send(SmsMessage message, SmsReference reference) {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("To", message.to());
        if (message.from() != null) {
            form.put("From", message.from());
        } else {
            form.put("MessagingServiceSid", config.getMessagingServiceSid());
        }
        form.put("Body", message.text());
        if (config.getCallbackUrl() != null) {
            form.put("StatusCallback", statusCallback(reference));
        }
        HttpTransport.Response response =
                transport.postForm(messagesUri, Map.of("Authorization", authorization), Forms.encode(form));
        if (!response.successful()) {
            throw rejected(response);
        }
        Map<String, Object> created = readObject(response);
        Object sid = created.get("sid");
        if (!(sid instanceof String text) || text.isBlank()) {
            throw new SmsSendException(
                    transport.describe() + " answered HTTP " + response.status() + " without a message sid: "
                            + transport.quote(response.body()),
                    id(),
                    response.status(),
                    null);
        }
        Object status = created.get("status");
        return new SmsSendResult(id(), text, status == null ? null : status.toString(), reference.toString());
    }

    /** The status-callback URL for {@code reference}: the configured callback URL with {@code ?ref=}. */
    String statusCallback(SmsReference reference) {
        return config.getCallbackUrl() + "?" + REFERENCE_PARAMETER + "=" + Forms.encode(reference.toString());
    }

    private SmsSendException rejected(HttpTransport.Response response) {
        String code = null;
        String detail = response.body();
        try {
            Map<String, Object> error = Json.readObject(response.body());
            code = error.get("code") == null ? null : error.get("code").toString();
            detail = error.get("message") == null
                    ? response.body()
                    : error.get("message").toString();
        } catch (SmsException notJson) {
            // the body is quoted as it is below; the HTTP status still reaches the engine
            detail = response.body();
        }
        return new SmsSendException(
                transport.describe() + " rejected the message: HTTP " + response.status()
                        + (code == null ? "" : ", Twilio error " + code) + ": " + transport.quote(detail),
                id(),
                response.status(),
                code);
    }

    private Map<String, Object> readObject(HttpTransport.Response response) {
        try {
            return Json.readObject(response.body());
        } catch (SmsException e) {
            throw new SmsSendException(
                    transport.describe() + " answered HTTP " + response.status() + " with an unreadable body: "
                            + transport.quote(response.body()),
                    id(),
                    e);
        }
    }

    @Override
    public DeliveryReport parseCallback(CallbackRequest request) {
        if (!"POST".equalsIgnoreCase(request.method())) {
            throw new CallbackRejectedException(405, "method_not_allowed", "Twilio status callbacks are POST requests");
        }
        if (!"application/x-www-form-urlencoded".equals(request.mediaType())) {
            throw new CallbackRejectedException(
                    415, "unsupported_media_type", "Twilio status callbacks are form-encoded");
        }
        Map<String, List<String>> parameters;
        Map<String, List<String>> query;
        try {
            parameters = Forms.decode(request.body());
            query = Forms.decode(request.rawQuery());
        } catch (IllegalArgumentException e) {
            throw new CallbackRejectedException(400, "malformed", "The Twilio callback is not valid form encoding");
        }
        String signedQuery = request.rawQuery() == null || request.rawQuery().isEmpty() ? "" : "?" + request.rawQuery();
        String received = request.header("X-Twilio-Signature");
        boolean verified = false;
        for (URI signedUrl : signedUrlVariants(config.getCallbackUrl())) {
            if (Signatures.equal(signature(config.getAuthToken(), signedUrl + signedQuery, parameters), received)) {
                verified = true;
                break;
            }
        }
        if (!verified) {
            throw new CallbackRejectedException(
                    403,
                    "invalid_signature",
                    "The X-Twilio-Signature header is missing or does not match the callback-url "
                            + withoutUserInfo(config.getCallbackUrl())
                            + " (with and without the default port) and the received query");
        }
        Map<String, String> fields = Forms.first(parameters);
        String messageSid = required(fields, "MessageSid");
        String status = required(fields, "MessageStatus");
        List<String> reference = query.get(REFERENCE_PARAMETER);
        String errorCode = fields.get("ErrorCode");
        return new DeliveryReport(
                id(),
                reference == null ? null : reference.get(0),
                messageSid,
                status,
                outcome(status),
                errorCode == null || errorCode.isBlank() ? null : errorCode);
    }

    /**
     * Twilio's request signature: Base64 of HMAC-SHA1, keyed with the auth token, over the full URL followed by
     * every POST parameter name and value, sorted by name (case-sensitive), without delimiters.
     */
    /**
     * The configured callback URL as given and with its default port toggled (added when absent, removed when
     * present): Twilio may sign either form, so its helper libraries accept both.
     */
    static List<URI> signedUrlVariants(URI callbackUrl) {
        int defaultPort = "https".equalsIgnoreCase(callbackUrl.getScheme()) ? 443 : 80;
        int toggled = callbackUrl.getPort() == -1 ? defaultPort : callbackUrl.getPort() == defaultPort ? -1 : -2;
        if (toggled == -2) {
            return List.of(callbackUrl);
        }
        try {
            URI other = new URI(
                    callbackUrl.getScheme(),
                    callbackUrl.getRawUserInfo(),
                    callbackUrl.getHost(),
                    toggled,
                    null,
                    null,
                    null);
            return List.of(callbackUrl, URI.create(other + callbackUrl.getRawPath()));
        } catch (URISyntaxException e) {
            throw new IllegalStateException("callback-url was validated at startup but cannot be rebuilt", e);
        }
    }

    /** The URL for messages: scheme, host, port and path, never user information. */
    static String withoutUserInfo(URI url) {
        return url.getScheme() + "://" + url.getHost() + (url.getPort() == -1 ? "" : ":" + url.getPort())
                + url.getRawPath();
    }

    static String signature(String authToken, String url, Map<String, List<String>> parameters) {
        StringBuilder data = new StringBuilder(url);
        List<String> names = new ArrayList<>(parameters.keySet());
        names.sort(null);
        for (String name : names) {
            List<String> values = new ArrayList<>(parameters.get(name));
            values.sort(null);
            for (String value : values) {
                data.append(name).append(value);
            }
        }
        return Base64.getEncoder().encodeToString(Signatures.hmac("HmacSHA1", authToken, data.toString()));
    }

    static DeliveryOutcome outcome(String status) {
        return switch (status.toLowerCase(Locale.ROOT)) {
            case "delivered", "read" -> DeliveryOutcome.DELIVERED;
            case "failed", "undelivered", "canceled" -> DeliveryOutcome.FAILED;
            case "queued", "sending", "sent", "accepted", "scheduled", "partially_delivered" -> DeliveryOutcome.PENDING;
            default ->
                throw new CallbackRejectedException(
                        422, "unknown_status", "Unknown Twilio message status '" + status + "'");
        };
    }

    private static String required(Map<String, String> fields, String name) {
        String value = fields.get(name);
        if (value == null || value.isBlank()) {
            throw new CallbackRejectedException(400, "malformed", "The Twilio callback has no " + name);
        }
        return value;
    }

    static String stripSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
