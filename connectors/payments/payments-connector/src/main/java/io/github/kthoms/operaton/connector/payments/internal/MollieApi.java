/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments.internal;

import io.github.kthoms.operaton.connector.payments.PaymentsConfig;
import io.github.kthoms.operaton.connector.payments.PaymentsException;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Mollie Payments API v2 (https://docs.mollie.com/reference): {@code POST /payments}, {@code GET /payments/{id}},
 * {@code POST /payments/{id}/captures}, {@code DELETE /payments/{id}} and {@code POST /payments/{id}/refunds}. The API
 * key is the bearer token; every write carries an {@code Idempotency-Key}.
 *
 * <p>Mollie notifications carry only the payment id and are not signed; they are verified by fetching the payment with
 * the API key, and the fetched state is what is reported.
 *
 * <p>Thread-safe: holds only immutable values.
 */
public final class MollieApi implements PaymentApi {

    private static final Logger LOG = LoggerFactory.getLogger(MollieApi.class);

    private static final Pattern PAYMENT_ID = Pattern.compile("tr_[A-Za-z0-9]{1,64}");

    private final PaymentsConfig config;
    private final URI base;
    private final Map<String, String> auth;

    public MollieApi(PaymentsConfig config, URI base) {
        this.config = config;
        this.base = base;
        this.auth = Map.of("Authorization", "Bearer " + config.getApiKey());
    }

    @Override
    public String name() {
        return "mollie";
    }

    private Map<String, String> writeHeaders(String key) {
        Map<String, String> headers = new LinkedHashMap<>(auth);
        headers.put("Idempotency-Key", key);
        return headers;
    }

    private static Map<String, Object> amount(Money.Amount amount) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("currency", amount.currency());
        map.put("value", amount.plain());
        return map;
    }

    @Override
    public Map<String, Object> create(Op op) {
        Params p = op.params();
        p.rejectForProvider("mollie", "cancelUrl");
        String reference = p.requiredReference("reference");
        Money.Amount amount = p.amount(true);
        String returnUrl = p.returnUrl("returnUrl", config.getAllowedReturnUrls());
        String description = p.description("description");
        String mode = captureMode(op);
        String key = Idempotency.key(
                p.idempotencyKey("idempotencyKey"),
                op.id(),
                null,
                op.connection(),
                reference,
                amount.plain(),
                amount.currency());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("amount", amount(amount));
        body.put("description", description == null ? reference : description);
        body.put("redirectUrl", returnUrl);
        if (config.getNotificationUrl() != null && !config.getNotificationUrl().isBlank()) {
            body.put("webhookUrl", config.getNotificationUrl().strip());
        }
        body.put("metadata", Map.of("reference", reference));
        if ("manual".equals(mode)) {
            body.put("captureMode", "manual");
        }
        Http.Reply reply = op.http()
                .send(
                        op.id(),
                        Req.post(URI.create(base + "/payments"), writeHeaders(key), Json.write(body)),
                        op.deadline());
        String context = op.id() + " on connection '" + op.connection() + "'";
        Map<String, Object> result = Results.map();
        result.put("provider", name());
        result.put("reference", reference);
        Results.confirmed(result, context, "paymentId", () -> Doc.requiredText(context, reply.body(), "id"));
        Results.confirmed(result, context, "checkoutUrl", () -> {
            Map<String, Object> links = Doc.requiredObject(context, reply.body(), "_links");
            return Doc.requiredText(context, Doc.requiredObject(context, links, "checkout"), "href");
        });
        Results.confirmed(result, context, "status", () -> paymentStatus(context, reply.body()));
        Results.confirmed(result, context, "expiresAt", () -> Doc.text(context, reply.body(), "expiresAt"));
        return result;
    }

    private static String captureMode(Op op) {
        String mode = op.params().string("captureMode");
        if (mode == null || mode.equals("automatic")) {
            return "automatic";
        }
        if (mode.equals("manual")) {
            return "manual";
        }
        throw new PaymentsException(op.id() + " on connection '" + op.connection()
                + "': parameter 'captureMode' must be automatic or manual, was " + Codes.quoted(mode));
    }

    @Override
    public Map<String, Object> status(Op op) {
        String id = op.params().id("paymentId");
        Http.Reply reply = fetch(op, id);
        String context = op.id() + " on connection '" + op.connection() + "'";
        Map<String, Object> body = reply.body();
        Map<String, Object> result = Results.map();
        result.put("provider", name());
        result.put("paymentId", id);
        result.put("status", withRefunds(context, body, paymentStatus(context, body)));
        String providerStatus = Codes.identifier(Doc.requiredText(context, body, "status"));
        if (providerStatus != null) {
            result.put("providerStatus", providerStatus);
        }
        Map<String, Object> amount = Doc.object(context, body, "amount");
        if (amount != null) {
            result.put("currency", Doc.requiredText(context, amount, "currency"));
            result.put("amount", Money.plain(context, Doc.requiredText(context, amount, "value")));
        }
        String reference = reference(context, body);
        if (reference != null) {
            result.put("reference", reference);
        }
        return result;
    }

    private Http.Reply fetch(Op op, String id) {
        return op.http()
                .send(
                        op.id(),
                        Req.get(URI.create(base + "/payments/" + Http.segment(op.id(), id)), auth),
                        op.deadline());
    }

    private static String reference(String context, Map<String, Object> payment) {
        Map<String, Object> metadata = Doc.object(context, payment, "metadata");
        return metadata == null ? null : Doc.text(context, metadata, "reference");
    }

    /**
     * A paid payment whose whole amount was refunded is {@code REFUNDED} (Mollie keeps the status {@code paid} and
     * reports {@code amountRefunded}); a partial refund leaves it {@code PAID}.
     */
    private static String withRefunds(String context, Map<String, Object> payment, String status) {
        if (!Status.PAID.equals(status)) {
            return status;
        }
        Map<String, Object> amount = Doc.object(context, payment, "amount");
        Map<String, Object> captured = Doc.object(context, payment, "amountCaptured");
        if (captured != null) {
            // a manual capture may capture less than the payment's amount: a refund of everything captured is full
            amount = captured;
        }
        Map<String, Object> refunded = Doc.object(context, payment, "amountRefunded");
        if (amount == null || refunded == null) {
            return status;
        }
        BigDecimal total = new BigDecimal(Money.plain(context, Doc.requiredText(context, amount, "value")));
        BigDecimal back = new BigDecimal(Money.plain(context, Doc.requiredText(context, refunded, "value")));
        return back.signum() > 0 && back.compareTo(total) >= 0 ? Status.REFUNDED : status;
    }

    private static String paymentStatus(String context, Map<String, Object> body) {
        String status = Doc.requiredText(context, body, "status");
        return switch (status) {
            case "open" -> Status.CREATED;
            case "pending" -> Status.PENDING;
            case "authorized" -> Status.AUTHORIZED;
            case "paid" -> Status.PAID;
            case "canceled" -> Status.CANCELED;
            case "expired" -> Status.EXPIRED;
            case "failed" -> Status.FAILED;
            default ->
                throw new PaymentsException(context + ": the provider reported a payment status this connector"
                        + " does not know (" + Codes.quoted(status) + ")");
        };
    }

    @Override
    public Map<String, Object> capture(Op op) {
        Params p = op.params();
        p.rejectForProvider("mollie", "cancelUrl");
        String id = p.id("paymentId");
        Money.Amount amount = p.amount(false);
        String reference = p.reference("reference");
        String key = Idempotency.key(
                p.idempotencyKey("idempotencyKey"),
                op.id(),
                null,
                op.connection(),
                id,
                reference,
                amount == null ? null : amount.plain(),
                amount == null ? null : amount.currency());
        Map<String, Object> body = new LinkedHashMap<>();
        if (amount != null) {
            body.put("amount", amount(amount));
        }
        if (reference != null) {
            body.put("description", reference);
        }
        Http.Reply reply = op.http()
                .send(
                        op.id(),
                        Req.post(
                                URI.create(base + "/payments/" + Http.segment(op.id(), id) + "/captures"),
                                writeHeaders(key),
                                Json.write(body)),
                        op.deadline());
        String context = op.id() + " on connection '" + op.connection() + "'";
        Map<String, Object> result = Results.map();
        result.put("provider", name());
        result.put("paymentId", id);
        Results.confirmed(result, context, "captureId", () -> Doc.requiredText(context, reply.body(), "id"));
        Results.confirmed(result, context, "status", () -> {
            String status = Doc.requiredText(context, reply.body(), "status");
            return switch (status) {
                case "succeeded" -> Status.PAID;
                case "pending" -> Status.PENDING;
                case "failed" -> Status.FAILED;
                default ->
                    throw new PaymentsException(context + ": the provider reported a capture status this connector"
                            + " does not know (" + Codes.quoted(status) + ")");
            };
        });
        return result;
    }

    @Override
    public Map<String, Object> cancel(Op op) {
        Params p = op.params();
        p.rejectForProvider("mollie", "cancelUrl", "reference");
        String id = p.id("paymentId");
        String key = Idempotency.key(p.idempotencyKey("idempotencyKey"), op.id(), null, op.connection(), id);
        Http.Reply reply = op.http()
                .send(
                        op.id(),
                        Req.delete(URI.create(base + "/payments/" + Http.segment(op.id(), id)), writeHeaders(key)),
                        op.deadline());
        String context = op.id() + " on connection '" + op.connection() + "'";
        Map<String, Object> result = Results.map();
        result.put("provider", name());
        result.put("paymentId", id);
        // a 2xx answer to the DELETE is the confirmation that the payment is canceled
        // Mollie answers the DELETE with 200 and the canceled payment:
        // the status is what the answer says; when it cannot be read the effect still happened, so the result is
        // left unset (ERR-9), never defaulted
        Results.confirmed(result, context, "status", () -> paymentStatus(context, reply.body()));
        return result;
    }

    @Override
    public Map<String, Object> refund(Op op) {
        Params p = op.params();
        p.rejectForProvider("mollie", "cancelUrl");
        String id = p.id("paymentId");
        String reference = p.requiredReference("reference");
        Money.Amount amount = p.amount(true);
        String key = Idempotency.key(
                p.idempotencyKey("idempotencyKey"),
                op.id(),
                null,
                op.connection(),
                id,
                reference,
                amount.plain(),
                amount.currency());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("amount", amount(amount));
        body.put("description", reference);
        Http.Reply reply = op.http()
                .send(
                        op.id(),
                        Req.post(
                                URI.create(base + "/payments/" + Http.segment(op.id(), id) + "/refunds"),
                                writeHeaders(key),
                                Json.write(body)),
                        op.deadline());
        String context = op.id() + " on connection '" + op.connection() + "'";
        Map<String, Object> result = Results.map();
        result.put("provider", name());
        result.put("paymentId", id);
        Results.confirmed(result, context, "refundId", () -> Doc.requiredText(context, reply.body(), "id"));
        Results.confirmed(result, context, "status", () -> {
            String status = Doc.requiredText(context, reply.body(), "status");
            return switch (status) {
                case "queued", "pending", "processing" -> Status.PENDING;
                case "refunded" -> Status.REFUNDED;
                case "failed", "canceled" -> Status.REFUND_FAILED;
                default ->
                    throw new PaymentsException(context + ": the provider reported a refund status this connector"
                            + " does not know (" + Codes.quoted(status) + ")");
            };
        });
        return result;
    }

    @Override
    public List<PaymentEvent> notification(Op op, Map<String, List<String>> headers, byte[] body) {
        String text = new String(body, StandardCharsets.UTF_8).strip();
        if (!text.startsWith("id=") || text.indexOf('&') >= 0) {
            throw new NotificationRejectedException(400, "The notification is not a form with the single field 'id'");
        }
        String id;
        try {
            id = java.net.URLDecoder.decode(text.substring(3), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            throw new NotificationRejectedException(400, "The notification id is not URL encoded text");
        }
        if (!PAYMENT_ID.matcher(id).matches()) {
            throw new NotificationRejectedException(400, "The notification id is not a Mollie payment id");
        }
        // the notification is not signed: the payment fetched with the API key is the verification
        Http.Reply reply = fetch(op, id);
        String context = "Mollie notification for " + id;
        Map<String, Object> payment = reply.body();
        try {
            String status = withRefunds(context, payment, paymentStatus(context, payment));
            String reference = reference(context, payment);
            if (reference == null) {
                LOG.warn(
                        "Mollie notification for {}: the payment has no metadata.reference (it was not created by this"
                                + " connector); acknowledged and not correlated",
                        id);
                return List.of();
            }
            if (Codes.reference(reference) == null) {
                LOG.warn(
                        "Mollie notification for {}: the merchant reference of the payment is not a short printable"
                                + " identifier; acknowledged and not correlated",
                        id);
                return List.of();
            }
            Map<String, String> extra = new LinkedHashMap<>();
            Map<String, Object> amount = Doc.object(context, payment, "amount");
            if (amount != null) {
                extra.put("currency", Doc.requiredText(context, amount, "currency"));
                extra.put("amount", Money.plain(context, Doc.requiredText(context, amount, "value")));
            }
            Map<String, Object> refunded = Doc.object(context, payment, "amountRefunded");
            String refundedValue =
                    refunded == null ? "0" : Money.plain(context, Doc.requiredText(context, refunded, "value"));
            if (refunded != null) {
                extra.put("amountRefunded", refundedValue);
            }
            String providerStatus = Doc.requiredText(context, payment, "status");
            return List.of(new PaymentEvent(
                    id + ":" + providerStatus + ":" + refundedValue,
                    id,
                    reference,
                    status,
                    Codes.identifier(providerStatus) == null ? failReference() : providerStatus,
                    extra));
        } catch (PaymentsException e) {
            throw new NotificationRejectedException(
                    400, "The payment of a notification is not readable: " + e.getMessage());
        }
    }

    private static String failReference() {
        throw new PaymentsException("a field of the payment is not a short printable identifier");
    }
}
