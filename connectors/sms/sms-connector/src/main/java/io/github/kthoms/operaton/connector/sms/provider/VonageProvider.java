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
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Vonage SMS API: {@code POST /sms/json} (form-encoded, HTTP basic auth with API key and secret; the
 * answer lists one entry per message part with {@code status "0"} for success) and delivery receipts
 * (GET query, form or JSON) verified with the {@code sig} parameter when a signature secret is
 * configured.
 *
 * @see <a href="https://developer.vonage.com/en/api/sms">SMS API reference</a>
 * @see <a href="https://developer.vonage.com/en/messaging/sms/guides/delivery-receipts">Delivery receipts</a>
 * @see <a href="https://developer.vonage.com/en/getting-started/concepts/signing-messages">Signing messages</a>
 * @see <a href="https://developer.vonage.com/en/messaging/sms/guides/troubleshooting-sms">Status codes</a>
 */
final class VonageProvider implements SmsProvider {

    static final URI DEFAULT_BASE_URL = URI.create("https://rest.nexmo.com");

    /** Vonage limits {@code client-ref} to 100 characters. */
    static final int MAX_CLIENT_REF = 100;

    /** GSM 03.38 basic character set and its extension table; anything else is sent as {@code unicode}. */
    private static final String GSM_7 = "@£$¥èéùìòÇ\nØø\rÅåΔ_ΦΓΛΩΠΨΣΘΞÆæßÉ !\"#¤%&'()*+,-./0123456789:;<=>?"
            + "¡ABCDEFGHIJKLMNOPQRSTUVWXYZÄÖÑÜ§¿abcdefghijklmnopqrstuvwxyzäöñüà" + "\f^{}\\[~]|€";

    private final SmsProviderConfig config;
    private final HttpTransport transport;
    private final URI sendUri;
    private final String authorization;
    private final Clock clock;

    VonageProvider(String name, SmsProviderConfig config, Clock clock) {
        this.config = config;
        this.clock = clock;
        this.transport = new HttpTransport(name, SmsProviderConfig.VONAGE, config);
        URI base = config.getBaseUrl() != null ? config.getBaseUrl() : DEFAULT_BASE_URL;
        this.sendUri = URI.create(TwilioProvider.stripSlash(base.toString()) + "/sms/json");
        this.authorization = "Basic "
                + Base64.getEncoder()
                        .encodeToString(
                                (config.getApiKey() + ":" + config.getApiSecret()).getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public String id() {
        return SmsProviderConfig.VONAGE;
    }

    @Override
    public void validate(SmsMessage message, SmsReference reference) {
        String clientRef = reference.toString();
        if (clientRef.length() > MAX_CLIENT_REF) {
            throw new SmsException("The SMS reference has " + clientRef.length() + " characters, more than the "
                    + MAX_CLIENT_REF + " Vonage accepts in client-ref; use a shorter process instance id or status"
                    + " message name");
        }
    }

    @Override
    public SmsSendResult send(SmsMessage message, SmsReference reference) {
        validate(message, reference);
        String clientRef = reference.toString();
        Map<String, String> form = new LinkedHashMap<>();
        form.put("from", withoutPlus(message.from()));
        form.put("to", withoutPlus(message.to()));
        form.put("text", message.text());
        if (!isGsm7(message.text())) {
            form.put("type", "unicode");
        }
        form.put("client-ref", clientRef);
        if (config.getCallbackUrl() != null) {
            form.put("callback", config.getCallbackUrl().toString());
        }
        HttpTransport.Response response =
                transport.postForm(sendUri, Map.of("Authorization", authorization), Forms.encode(form));
        if (!response.successful()) {
            throw new SmsSendException(
                    transport.describe() + " rejected the message: HTTP " + response.status() + ": "
                            + transport.quote(response.body()),
                    id(),
                    response.status(),
                    null);
        }
        Map<String, Object> answer;
        try {
            answer = Json.readObject(response.body());
        } catch (SmsException e) {
            throw new SmsSendException(
                    transport.describe() + " answered with an unreadable body: " + transport.quote(response.body()),
                    id(),
                    e);
        }
        if (!(answer.get("messages") instanceof List<?> parts) || parts.isEmpty()) {
            throw new SmsSendException(
                    transport.describe() + " answered without messages: " + transport.quote(response.body()),
                    id(),
                    response.status(),
                    null);
        }
        String firstId = null;
        for (int i = 0; i < parts.size(); i++) {
            if (!(parts.get(i) instanceof Map<?, ?> part)) {
                throw new SmsSendException(
                        transport.describe() + " answered with a malformed message entry",
                        id(),
                        response.status(),
                        null);
            }
            String status = String.valueOf(part.get("status"));
            if (!"0".equals(status)) {
                Object errorText = part.get("error-text");
                throw new SmsSendException(
                        transport.describe() + " rejected part " + (i + 1) + " of " + parts.size()
                                + " with Vonage status " + status
                                + (errorText == null ? "" : ": " + transport.quote(errorText.toString()))
                                + (i > 0 ? " (earlier parts were accepted)" : ""),
                        id(),
                        response.status(),
                        status);
            }
            if (i == 0) {
                Object messageId = part.get("message-id");
                if (messageId == null || messageId.toString().isBlank()) {
                    throw new SmsSendException(
                            transport.describe() + " accepted the message without a message-id",
                            id(),
                            response.status(),
                            status);
                }
                firstId = messageId.toString();
            }
        }
        return new SmsSendResult(id(), firstId, "0", clientRef);
    }

    @Override
    public DeliveryReport parseCallback(CallbackRequest request) {
        Map<String, String> fields = fields(request);
        if (config.getSignatureSecret() != null) {
            verify(fields);
        }
        String messageId = required(fields, "messageId");
        String status = required(fields, "status");
        String errorCode = fields.get("err-code");
        return new DeliveryReport(
                id(),
                fields.get("client-ref"),
                messageId,
                status,
                outcome(status),
                errorCode == null || errorCode.isBlank() || "0".equals(errorCode) ? null : errorCode);
    }

    private static Map<String, String> fields(CallbackRequest request) {
        try {
            if ("GET".equalsIgnoreCase(request.method())) {
                return Forms.first(Forms.decode(request.rawQuery()));
            }
            if (!"POST".equalsIgnoreCase(request.method())) {
                throw new CallbackRejectedException(
                        405, "method_not_allowed", "Vonage delivery receipts are GET or POST requests");
            }
            if ("application/json".equals(request.mediaType())) {
                Map<String, String> fields = new LinkedHashMap<>();
                Json.readObject(request.body()).forEach((name, value) -> {
                    if (value != null) {
                        fields.put(name, value.toString());
                    }
                });
                return fields;
            }
            if ("application/x-www-form-urlencoded".equals(request.mediaType())) {
                return Forms.first(Forms.decode(request.body()));
            }
            throw new CallbackRejectedException(
                    415, "unsupported_media_type", "Vonage delivery receipts are JSON or form-encoded");
        } catch (IllegalArgumentException | SmsException e) {
            if (e instanceof CallbackRejectedException rejected) {
                throw rejected;
            }
            throw new CallbackRejectedException(400, "malformed", "The Vonage delivery receipt cannot be read");
        }
    }

    private void verify(Map<String, String> fields) {
        String sig = fields.get("sig");
        String timestamp = fields.get("timestamp");
        if (sig == null || timestamp == null) {
            throw new CallbackRejectedException(
                    403, "invalid_signature", "The Vonage delivery receipt is not signed (no sig or timestamp)");
        }
        Map<String, String> signed = new TreeMap<>(fields);
        signed.remove("sig");
        String expected = signature(config.getSignatureMethod(), config.getSignatureSecret(), signed);
        if (!Signatures.equal(expected, sig.toLowerCase(Locale.ROOT))) {
            throw new CallbackRejectedException(
                    403, "invalid_signature", "The sig of the Vonage delivery receipt does not match");
        }
        long seconds;
        try {
            seconds = Long.parseLong(timestamp.trim());
        } catch (NumberFormatException e) {
            throw new CallbackRejectedException(
                    400, "malformed", "The timestamp of the Vonage receipt is not a number");
        }
        Duration age = Duration.between(Instant.ofEpochSecond(seconds), clock.instant())
                .abs();
        if (age.compareTo(config.getMaxSignatureAge()) > 0) {
            throw new CallbackRejectedException(
                    403,
                    "stale_signature",
                    "The Vonage receipt was signed " + age.toSeconds()
                            + " s away from now, more than max-signature-age " + config.getMaxSignatureAge());
        }
    }

    /**
     * Vonage's signature: the parameters sorted by name as {@code &name=value} with '&' and '=' in values
     * replaced by '_'; {@code md5hash} appends the secret and hashes with MD5, the other methods are HMACs keyed
     * with the secret. Lower-case hex.
     */
    static String signature(String method, String secret, Map<String, String> parameters) {
        StringBuilder data = new StringBuilder();
        new TreeMap<>(parameters)
                .forEach((name, value) -> data.append('&')
                        .append(name)
                        .append('=')
                        .append(value.replace('&', '_').replace('=', '_')));
        byte[] hash = switch (method.trim().toLowerCase(Locale.ROOT)) {
            case "md5hash" -> Signatures.digest("MD5", data + secret);
            case "md5" -> Signatures.hmac("HmacMD5", secret, data.toString());
            case "sha1" -> Signatures.hmac("HmacSHA1", secret, data.toString());
            case "sha256" -> Signatures.hmac("HmacSHA256", secret, data.toString());
            case "sha512" -> Signatures.hmac("HmacSHA512", secret, data.toString());
            default -> throw new SmsException("Unknown Vonage signature method '" + method + "'");
        };
        return HexFormat.of().formatHex(hash);
    }

    static DeliveryOutcome outcome(String status) {
        return switch (status.toLowerCase(Locale.ROOT)) {
            case "delivered" -> DeliveryOutcome.DELIVERED;
            case "expired", "failed", "rejected" -> DeliveryOutcome.FAILED;
            case "unknown" -> DeliveryOutcome.UNKNOWN;
            case "accepted", "buffered" -> DeliveryOutcome.PENDING;
            default ->
                throw new CallbackRejectedException(
                        422, "unknown_status", "Unknown Vonage delivery status '" + status + "'");
        };
    }

    static boolean isGsm7(String text) {
        return text.chars().allMatch(c -> GSM_7.indexOf(c) >= 0);
    }

    private static String withoutPlus(String number) {
        return number != null && number.startsWith("+") ? number.substring(1) : number;
    }

    private static String required(Map<String, String> fields, String name) {
        String value = fields.get(name);
        if (value == null || value.isBlank()) {
            throw new CallbackRejectedException(400, "malformed", "The Vonage delivery receipt has no " + name);
        }
        return value;
    }
}
