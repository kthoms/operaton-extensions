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
import io.github.kthoms.operaton.connector.sms.internal.Json;
import io.github.kthoms.operaton.connector.sms.internal.Signatures;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * A generic HTTP SMS gateway with a contract defined by this connector: the send request is a JSON
 * {@code POST} of {@code to}, {@code from}, {@code text}, {@code reference} and {@code callbackUrl};
 * a 2xx answer is a JSON object whose {@code message-id-field} holds the message id. Delivery callbacks
 * are JSON {@code POST}s of {@code reference}, {@code messageId}, {@code status} and {@code errorCode}
 * with the header {@code X-Sms-Signature: sha256=<hex HMAC-SHA256 of the raw body>}.
 */
final class HttpGatewayProvider implements SmsProvider {

    /** The callback signature header. */
    static final String SIGNATURE_HEADER = "X-Sms-Signature";

    private final SmsProviderConfig config;
    private final HttpTransport transport;

    HttpGatewayProvider(String name, SmsProviderConfig config) {
        this.config = config;
        this.transport = new HttpTransport(name, SmsProviderConfig.HTTP, config);
    }

    @Override
    public String id() {
        return SmsProviderConfig.HTTP;
    }

    /**
     * {@inheritDoc}
     *
     * <p>The gateway contract has no limits beyond those {@link SmsMessage} and {@link SmsReference}
     * already check.
     */
    @Override
    public void validate(SmsMessage message, SmsReference reference) {
        // nothing beyond SmsMessage and SmsReference: see above
    }

    @Override
    public SmsSendResult send(SmsMessage message, SmsReference reference) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("to", message.to());
        body.put("from", message.from());
        body.put("text", message.text());
        body.put("reference", reference.toString());
        if (config.getCallbackUrl() != null) {
            body.put("callbackUrl", config.getCallbackUrl().toString());
        }
        Map<String, String> headers =
                config.getAuthorization() == null ? Map.of() : Map.of("Authorization", config.getAuthorization());
        HttpTransport.Response response = transport.postJson(config.getUrl(), headers, Json.write(body));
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
                    transport.describe() + " answered HTTP " + response.status() + " with a body that is not a JSON"
                            + " object: " + transport.quote(response.body()),
                    id(),
                    e);
        }
        Object messageId = answer.get(config.getMessageIdField());
        if (messageId == null || messageId.toString().isBlank()) {
            throw new SmsSendException(
                    transport.describe() + " answered HTTP " + response.status() + " without the message id field '"
                            + config.getMessageIdField() + "'",
                    id(),
                    response.status(),
                    null);
        }
        Object status = answer.get("status");
        return new SmsSendResult(
                id(), messageId.toString(), status == null ? null : status.toString(), reference.toString());
    }

    @Override
    public DeliveryReport parseCallback(CallbackRequest request) {
        if (!"POST".equalsIgnoreCase(request.method())) {
            throw new CallbackRejectedException(405, "method_not_allowed", "Gateway callbacks are POST requests");
        }
        String expected = "sha256="
                + HexFormat.of().formatHex(Signatures.hmac("HmacSHA256", config.getCallbackSecret(), request.body()));
        String actual = request.header(SIGNATURE_HEADER);
        if (!Signatures.equal(expected, actual == null ? null : actual.trim().toLowerCase(Locale.ROOT))) {
            throw new CallbackRejectedException(
                    403, "invalid_signature", "The " + SIGNATURE_HEADER + " header is missing or does not match");
        }
        Map<String, Object> fields;
        try {
            fields = Json.readObject(request.body());
        } catch (SmsException e) {
            throw new CallbackRejectedException(400, "malformed", "The gateway callback is not a JSON object");
        }
        String status = required(fields, "status");
        Object errorCode = fields.get("errorCode");
        return new DeliveryReport(
                id(),
                required(fields, "reference"),
                required(fields, "messageId"),
                status,
                outcome(status),
                errorCode == null ? null : errorCode.toString());
    }

    static DeliveryOutcome outcome(String status) {
        return switch (status.toLowerCase(Locale.ROOT)) {
            case "delivered" -> DeliveryOutcome.DELIVERED;
            case "failed", "undelivered", "expired", "rejected" -> DeliveryOutcome.FAILED;
            case "unknown" -> DeliveryOutcome.UNKNOWN;
            case "queued", "accepted", "sending", "sent", "buffered" -> DeliveryOutcome.PENDING;
            default ->
                throw new CallbackRejectedException(
                        422, "unknown_status", "Unknown gateway delivery status '" + status + "'");
        };
    }

    private static String required(Map<String, Object> fields, String name) {
        Object value = fields.get(name);
        if (value == null || value.toString().isBlank()) {
            throw new CallbackRejectedException(400, "malformed", "The gateway callback has no " + name);
        }
        return value.toString();
    }
}
