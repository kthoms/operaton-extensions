/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments.internal;

import io.github.kthoms.operaton.connector.payments.PaymentsConfig;
import io.github.kthoms.operaton.connector.payments.PaymentsException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Adyen Checkout API (https://docs.adyen.com/api-explorer/): a payment link for the checkout ({@code /paymentLinks}),
 * and the modifications of a payment ({@code /payments/{pspReference}/captures}, {@code /cancels}, {@code
 * /refunds}). The API key goes into {@code X-API-Key}; every write carries an {@code Idempotency-Key}.
 *
 * <p>The id of a created payment is the id of its payment link, which {@code status} reads. A payment is modified by
 * its {@code pspReference}, which Adyen reports in the {@code AUTHORISATION} notification. Modifications are
 * asynchronous at Adyen: the answer is {@code received}, reported here as {@code PENDING}; the outcome arrives as a
 * notification. Notifications are verified with the HMAC signature of the standard webhook
 * (https://docs.adyen.com/development-resources/webhooks/verify-hmac-signatures/).
 *
 * <p>Thread-safe: holds only immutable values.
 */
public final class AdyenApi implements PaymentApi {

    private static final Logger LOG = LoggerFactory.getLogger(AdyenApi.class);
    private static final String ITEMS = "notificationItems";
    private static final int MAX_ITEMS = 100;

    private final PaymentsConfig config;
    private final URI base;
    private final Map<String, String> auth;

    public AdyenApi(PaymentsConfig config, URI base) {
        this.config = config;
        this.base = base;
        this.auth = Map.of("X-API-Key", config.getApiKey());
    }

    @Override
    public String name() {
        return "adyen";
    }

    private Map<String, String> writeHeaders(String key) {
        Map<String, String> headers = new LinkedHashMap<>(auth);
        headers.put("Idempotency-Key", key);
        return headers;
    }

    /**
     * Adyen signs a notification with its fields joined by ':', so a notification whose reference contains ':' is
     * ambiguous and is never verified or correlated here; refusing the reference when it is given keeps that from
     * happening to a payment the process then waits for.
     */
    private static String colonFree(Op op, String reference) {
        if (reference != null && reference.indexOf(':') >= 0) {
            throw new PaymentsException(op.id() + " on connection '" + op.connection()
                    + "': parameter 'reference' must not contain ':' for provider adyen: Adyen signs its notifications"
                    + " with ':' between the fields, so a notification of this reference could never be correlated");
        }
        return reference;
    }

    /** Adyen's amount object: the value in the minor units of Adyen's own table of currency exponents. */
    private static Map<String, Object> amount(String operation, Money.Amount amount) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("currency", amount.currency());
        map.put("value", amount.minorUnits(operation, Money.adyenFractionDigits(operation, amount.currency())));
        return map;
    }

    @Override
    public Map<String, Object> create(Op op) {
        Params p = op.params();
        p.rejectForProvider("adyen", "captureMode", "cancelUrl");
        String reference = colonFree(op, p.requiredReference("reference"));
        Money.Amount amount = p.amount(true);
        String returnUrl = p.returnUrl("returnUrl", config.getAllowedReturnUrls());
        String description = p.description("description");
        String key = Idempotency.key(
                p.idempotencyKey("idempotencyKey"),
                op.id(),
                null,
                op.connection(),
                config.getMerchantAccount(),
                reference,
                amount.plain(),
                amount.currency());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("reference", reference);
        body.put("amount", amount(op.id(), amount));
        body.put("merchantAccount", config.getMerchantAccount());
        body.put("returnUrl", returnUrl);
        if (description != null) {
            body.put("description", description);
        }
        Http.Reply reply = op.http()
                .send(
                        op.id(),
                        Req.post(URI.create(base + "/paymentLinks"), writeHeaders(key), Json.write(body)),
                        op.deadline());
        String context = op.id() + " on connection '" + op.connection() + "'";
        Map<String, Object> result = Results.map();
        result.put("provider", name());
        result.put("reference", reference);
        Results.confirmed(result, context, "paymentId", () -> Doc.requiredText(context, reply.body(), "id"));
        Results.confirmed(result, context, "checkoutUrl", () -> Doc.requiredText(context, reply.body(), "url"));
        Results.confirmed(result, context, "status", () -> linkStatus(context, reply.body()));
        Results.confirmed(result, context, "expiresAt", () -> Doc.text(context, reply.body(), "expiresAt"));
        return result;
    }

    @Override
    public Map<String, Object> status(Op op) {
        Params p = op.params();
        String id = p.id("paymentId");
        Http.Reply reply = op.http()
                .send(
                        op.id(),
                        Req.get(URI.create(base + "/paymentLinks/" + Http.segment(op.id(), id)), auth),
                        op.deadline());
        String context = op.id() + " on connection '" + op.connection() + "'";
        Map<String, Object> body = reply.body();
        Map<String, Object> result = Results.map();
        result.put("provider", name());
        result.put("paymentId", id);
        result.put("status", linkStatus(context, body));
        String providerStatus = Codes.identifier(Doc.requiredText(context, body, "status"));
        if (providerStatus != null) {
            result.put("providerStatus", providerStatus);
        }
        Map<String, Object> amount = Doc.object(context, body, "amount");
        if (amount != null) {
            String currency = Doc.requiredText(context, amount, "currency");
            result.put("currency", currency);
            result.put(
                    "amount", Money.fromAdyenMinorUnits(context, Doc.requiredText(context, amount, "value"), currency));
        }
        String reference = Doc.text(context, body, "reference");
        if (reference != null) {
            result.put("reference", reference);
        }
        return result;
    }

    private static String linkStatus(String context, Map<String, Object> body) {
        String status = Doc.requiredText(context, body, "status");
        return switch (status) {
            case "active" -> Status.CREATED;
            case "paymentPending" -> Status.PENDING;
            // "completed": the shopper completed the payment. The link status cannot say whether it was captured (that
            // depends on the merchant account's capture setting), so it is AUTHORIZED; the CAPTURE notification or the
            // payment's own status reports PAID.
            // https://docs.adyen.com/api-explorer/Checkout/71/get/paymentLinks/(linkId)
            case "completed" -> Status.AUTHORIZED;
            // "paid" is in the enum of PaymentLinkResponse.status of Adyen's v71 OpenAPI document
            // (https://github.com/Adyen/adyen-openapi, json/CheckoutService-v71.json): active, completed, expired,
            // paid, paymentPending
            case "paid" -> Status.PAID;
            case "expired" -> Status.EXPIRED;
            default ->
                throw new PaymentsException(context + ": the provider reported a payment link status this"
                        + " connector does not know (" + Codes.quoted(status) + ")");
        };
    }

    @Override
    public Map<String, Object> capture(Op op) {
        Params p = op.params();
        String id = p.id("paymentId");
        Money.Amount amount = p.amount(true);
        String reference = colonFree(op, p.reference("reference"));
        String key = Idempotency.key(
                p.idempotencyKey("idempotencyKey"),
                op.id(),
                null,
                op.connection(),
                config.getMerchantAccount(),
                id,
                reference,
                amount.plain(),
                amount.currency());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("merchantAccount", config.getMerchantAccount());
        body.put("amount", amount(op.id(), amount));
        if (reference != null) {
            body.put("reference", reference);
        }
        return modification(op, id, "captures", body, key, "captureId");
    }

    @Override
    public Map<String, Object> cancel(Op op) {
        Params p = op.params();
        String id = p.id("paymentId");
        String reference = colonFree(op, p.reference("reference"));
        String key = Idempotency.key(
                p.idempotencyKey("idempotencyKey"),
                op.id(),
                null,
                op.connection(),
                config.getMerchantAccount(),
                id,
                reference);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("merchantAccount", config.getMerchantAccount());
        if (reference != null) {
            body.put("reference", reference);
        }
        return modification(op, id, "cancels", body, key, null);
    }

    @Override
    public Map<String, Object> refund(Op op) {
        Params p = op.params();
        String id = p.id("paymentId");
        String reference = colonFree(op, p.requiredReference("reference"));
        Money.Amount amount = p.amount(true);
        String key = Idempotency.key(
                p.idempotencyKey("idempotencyKey"),
                op.id(),
                null,
                op.connection(),
                config.getMerchantAccount(),
                id,
                reference,
                amount.plain(),
                amount.currency());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("merchantAccount", config.getMerchantAccount());
        body.put("amount", amount(op.id(), amount));
        body.put("reference", reference);
        return modification(op, id, "refunds", body, key, "refundId");
    }

    private Map<String, Object> modification(
            Op op, String id, String resource, Map<String, Object> body, String key, String idResult) {
        Http.Reply reply = op.http()
                .send(
                        op.id(),
                        Req.post(
                                URI.create(base + "/payments/" + Http.segment(op.id(), id) + "/" + resource),
                                writeHeaders(key),
                                Json.write(body)),
                        op.deadline());
        String context = op.id() + " on connection '" + op.connection() + "'";
        Map<String, Object> result = Results.map();
        result.put("provider", name());
        result.put("paymentId", id);
        // Adyen answers "received": the outcome follows as a notification
        result.put("status", Status.PENDING);
        if (idResult != null) {
            Results.confirmed(result, context, idResult, () -> Doc.requiredText(context, reply.body(), "pspReference"));
        }
        return result;
    }

    @Override
    public List<PaymentEvent> notification(Op op, Map<String, List<String>> headers, byte[] body) {
        String hmacKey = config.getHmacKey();
        if (hmacKey == null || hmacKey.isBlank()) {
            throw new PaymentsException("hmac-key is not configured");
        }
        Map<String, Object> delivery;
        try {
            delivery = Json.readObject(new String(body, StandardCharsets.UTF_8));
        } catch (PaymentsException e) {
            throw new NotificationRejectedException(400, "The notification is no JSON object");
        }
        List<Map<String, Object>> items;
        try {
            items = Doc.requiredObjects("Adyen notification", delivery, ITEMS);
        } catch (PaymentsException e) {
            throw new NotificationRejectedException(400, "The notification has no list of notificationItems");
        }
        if (items.isEmpty() || items.size() > MAX_ITEMS) {
            throw new NotificationRejectedException(
                    400, "The notification holds no item or more than " + MAX_ITEMS + " items");
        }
        List<Map<String, Object>> requestItems = new ArrayList<>();
        for (Map<String, Object> item : items) {
            Map<String, Object> request;
            try {
                request = Doc.requiredObject("Adyen notification", item, "NotificationRequestItem");
            } catch (PaymentsException e) {
                throw new NotificationRejectedException(400, "A notification item has no NotificationRequestItem");
            }
            if (signedFieldHasColon(request)) {
                // the signed string joins its fields with ':', so a ':' inside one makes the split ambiguous: such an
                // item is never verified or used. It is acknowledged (Adyen would repeat it for ever otherwise)
                LOG.warn("Adyen notification item with a ':' in a signed field acknowledged and ignored");
                continue;
            }
            requestItems.add(request);
        }
        // every item is verified before any is used: one forged item rejects the delivery
        for (Map<String, Object> request : requestItems) {
            verify(hmacKey, request);
        }
        List<PaymentEvent> events = new ArrayList<>();
        for (Map<String, Object> request : requestItems) {
            if (!forThisMerchant(request)) {
                continue;
            }
            PaymentEvent event = event(request);
            if (event != null) {
                events.add(event);
            }
        }
        return events;
    }

    /**
     * Whether the signed {@code merchantAccountCode} of a verified item is the connection's merchant account. A
     * company-level webhook delivers the events of every merchant account under it with one HMAC key, so a genuine
     * event of another merchant account with the same merchant reference must never be correlated to this
     * connection's processes: it is ignored (acknowledged, as Adyen expects) and logged without any value.
     */
    private boolean forThisMerchant(Map<String, Object> request) {
        String code = Doc.text("Adyen notification", request, "merchantAccountCode");
        if (config.getMerchantAccount().equals(code)) {
            return true;
        }
        LOG.warn("Adyen notification item of another merchant account than the connection's ignored");
        return false;
    }

    private static void verify(String hmacKey, Map<String, Object> request) {
        String context = "Adyen notification";
        String signature;
        String data;
        try {
            Map<String, Object> additional = Doc.requiredObject(context, request, "additionalData");
            signature = Doc.requiredText(context, additional, "hmacSignature");
            // Adyen signs the fields as they are, an absent one as the empty string (HMACValidator.getDataToSign):
            // an event such as REPORT_AVAILABLE has no merchant reference, and is signed all the same
            Map<String, Object> amount = Doc.object(context, request, "amount");
            data = String.join(
                    ":",
                    orEmpty(Doc.text(context, request, "pspReference")),
                    orEmpty(Doc.text(context, request, "originalReference")),
                    orEmpty(Doc.text(context, request, "merchantAccountCode")),
                    orEmpty(Doc.text(context, request, "merchantReference")),
                    amount == null ? "" : orEmpty(Doc.text(context, amount, "value")),
                    amount == null ? "" : orEmpty(Doc.text(context, amount, "currency")),
                    orEmpty(Doc.text(context, request, "eventCode")),
                    orEmpty(Doc.text(context, request, "success")));
        } catch (PaymentsException e) {
            throw new NotificationRejectedException(401, "A notification item cannot be verified: " + e.getMessage());
        }
        byte[] expected;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(HexFormat.of().parseHex(hmacKey), "HmacSHA256"));
            expected = Base64.getEncoder().encode(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new PaymentsException("HMAC-SHA256 is required by the Java platform", e);
        }
        if (!MessageDigest.isEqual(expected, signature.getBytes(StandardCharsets.UTF_8))) {
            throw new NotificationRejectedException(401, "The signature of a notification item does not verify");
        }
    }

    /** Whether a field that Adyen signs contains {@code :}. */
    private static boolean signedFieldHasColon(Map<String, Object> request) {
        String context = "Adyen notification";
        try {
            Map<String, Object> amount = Doc.object(context, request, "amount");
            List<String> fields = new ArrayList<>();
            for (String name : List.of(
                    "pspReference",
                    "originalReference",
                    "merchantAccountCode",
                    "merchantReference",
                    "eventCode",
                    "success")) {
                fields.add(orEmpty(Doc.text(context, request, name)));
            }
            if (amount != null) {
                fields.add(orEmpty(Doc.text(context, amount, "value")));
                fields.add(orEmpty(Doc.text(context, amount, "currency")));
            }
            return fields.stream().anyMatch(f -> f.indexOf(':') >= 0);
        } catch (PaymentsException e) {
            return false; // unreadable: verify() refuses it
        }
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }

    private static PaymentEvent event(Map<String, Object> request) {
        String context = "Adyen notification";
        try {
            String code = Doc.requiredText(context, request, "eventCode");
            boolean success = "true".equalsIgnoreCase(Doc.text(context, request, "success"));
            String status = notificationStatus(code, success);
            if (status == null) {
                if (code.equals("CANCELLATION") && !success) {
                    // a failed cancellation changes nothing at the payment, but a person should see it: no amount, no
                    // customer data, only identifiers
                    LOG.warn(
                            "Adyen cancellation failed: eventCode CANCELLATION, pspReference {}, originalReference {},"
                                    + " merchantReference {}",
                            shown(Doc.text(context, request, "pspReference")),
                            shown(Doc.text(context, request, "originalReference")),
                            shown(Doc.text(context, request, "merchantReference")));
                    return null;
                }
                LOG.debug(
                        "Adyen notification of event code {} is not reported",
                        Codes.identifier(code) == null ? "(not a short identifier)" : code);
                return null;
            }
            String reference = Doc.text(context, request, "merchantReference");
            if (reference == null || Codes.reference(reference) == null) {
                LOG.warn(
                        "Adyen notification of event code {} has no merchant reference that is a short printable"
                                + " identifier; acknowledged and not correlated",
                        Codes.identifier(code) == null ? "(not a short identifier)" : code);
                return null;
            }
            String psp = ident(Doc.requiredText(context, request, "pspReference"));
            String original = Doc.text(context, request, "originalReference");
            Map<String, Object> amount = Doc.requiredObject(context, request, "amount");
            String currency = Doc.requiredText(context, amount, "currency");
            Map<String, String> extra = new LinkedHashMap<>();
            extra.put("currency", currency);
            extra.put(
                    "amount", Money.fromAdyenMinorUnits(context, Doc.requiredText(context, amount, "value"), currency));
            return new PaymentEvent(
                    psp + ":" + code + ":" + success,
                    ident(original == null ? psp : original),
                    reference,
                    status,
                    ident(code),
                    extra);
        } catch (PaymentsException e) {
            throw new NotificationRejectedException(400, "A notification item is not readable: " + e.getMessage());
        }
    }

    private static String shown(String value) {
        return value == null ? "(none)" : Codes.reference(value) == null ? "(not a short identifier)" : value;
    }

    /**
     * The neutral status of an event, or {@code null} for an event this connector does not report. Not reported: a
     * refused {@code AUTHORISATION} (the shopper may retry) and a failed {@code CANCELLATION} (logged as a WARN). A
     * failed capture reports {@code CAPTURE_FAILED}. {@code REFUND_FAILED} and a reversed refund ({@code
     * REFUNDED_REVERSED}) report {@code REFUND_FAILED}.
     */
    static String notificationStatus(String code, boolean success) {
        return switch (code) {
            // a refused authorisation of a payment link is not reported: the shopper may retry on the same link, and a
            // process that needs the outcome checks with payments-status
            case "AUTHORISATION" -> success ? Status.AUTHORIZED : null;
            // a failed capture leaves the authorisation in place: CAPTURE_FAILED, not FAILED
            case "CAPTURE" -> success ? Status.PAID : Status.CAPTURE_FAILED;
            case "CAPTURE_FAILED" -> Status.CAPTURE_FAILED;
            // a failed cancellation is not reported as a status; the handler logs a WARN
            case "CANCELLATION" -> success ? Status.CANCELED : null;
            case "REFUND" -> success ? Status.REFUNDED : Status.REFUND_FAILED;
            case "REFUND_FAILED", "REFUNDED_REVERSED" -> Status.REFUND_FAILED;
            case "OFFER_CLOSED" -> Status.EXPIRED;
            default -> null;
        };
    }

    private static String ident(String value) {
        String checked = Codes.reference(value);
        if (checked == null) {
            throw new PaymentsException("a field of the notification is not a short printable identifier");
        }
        return checked;
    }
}
