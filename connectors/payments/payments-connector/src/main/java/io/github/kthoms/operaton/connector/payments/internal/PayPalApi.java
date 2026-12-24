/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments.internal;

import io.github.kthoms.operaton.connector.payments.PaymentsApiException;
import io.github.kthoms.operaton.connector.payments.PaymentsConfig;
import io.github.kthoms.operaton.connector.payments.PaymentsException;
import io.github.kthoms.operaton.connector.payments.PaymentsFailureException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * PayPal Orders v2 and Payments v2 (https://developer.paypal.com/docs/api/orders/v2/): the access token from the client
 * credentials ({@code POST /v1/oauth2/token}, cached in memory), orders ({@code /v2/checkout/orders}), the capture or
 * authorization of an approved order, voiding an authorization and refunding a capture. Every write carries a {@code
 * PayPal-Request-Id}.
 *
 * <p>The id of a payment is the id of its order. {@code captureMode=automatic} creates an order with intent {@code
 * CAPTURE}, {@code manual} one with intent {@code AUTHORIZE}; {@code capture} then performs what the intent needs
 * after the customer approved, reading the order first, so a repeated call finds the work done and does not repeat it.
 * Notifications are verified by PayPal itself ({@code POST /v1/notifications/verify-webhook-signature}).
 *
 * <p>Thread-safe: the token cache is single flight and guarded.
 */
public final class PayPalApi implements PaymentApi {

    private static final Logger LOG = LoggerFactory.getLogger(PayPalApi.class);
    private static final String SCOPE = "paypal";
    private static final long SKEW_SECONDS = 60;
    private static final int MAX_HEADER = 512;
    private static final Duration TRANSMISSION_TOLERANCE = Duration.ofMinutes(5);

    private final PaymentsConfig config;
    private final URI base;
    private final Clock clock;
    private final TokenCache<String> tokens;

    public PayPalApi(PaymentsConfig config, URI base, Clock clock) {
        this.config = config;
        this.base = base;
        this.clock = clock;
        this.tokens = new TokenCache<>(1, SKEW_SECONDS, clock);
    }

    @Override
    public String name() {
        return "paypal";
    }

    private String token(Op op) {
        return tokens.get(op, SCOPE, () -> {
            String basic = Base64.getEncoder()
                    .encodeToString(
                            (config.getClientId() + ":" + config.getClientSecret()).getBytes(StandardCharsets.UTF_8));
            String form = Http.form(List.of(Map.entry("grant_type", "client_credentials")));
            Http.Reply reply = op.http()
                    .send(
                            op.id() + " (token)",
                            Req.query(
                                    URI.create(base + "/v1/oauth2/token"),
                                    Map.of("Authorization", "Basic " + basic),
                                    form,
                                    "application/x-www-form-urlencoded"),
                            op.deadline());
            String context = op.id() + " (token)";
            String value = Doc.requiredText(context, reply.body(), "access_token");
            long seconds;
            try {
                seconds = Long.parseLong(Doc.requiredText(context, reply.body(), "expires_in"));
            } catch (NumberFormatException e) {
                // the provider's text is not quoted: NumberFormatException's message carries it
                throw new PaymentsException(
                        context + ": the provider sent a token with an expires_in that is no number");
            }
            if (value.length() > 4096 || seconds < 1) {
                throw new PaymentsException(context + ": the provider sent a token that is unusable");
            }
            return new TokenCache.Token(value, clock.instant().plus(Duration.ofSeconds(Math.min(seconds, 86_400))));
        });
    }

    /** Sends an authorized request; a 401 drops the token and repeats the request once with a new one. */
    private Http.Reply send(Op op, String method, String path, Map<String, String> extra, String body, boolean effect) {
        for (int attempt = 1; ; attempt++) {
            String token = token(op);
            Map<String, String> headers = new LinkedHashMap<>(extra);
            headers.put("Authorization", "Bearer " + token);
            URI uri = URI.create(base + path);
            Http.Request request = switch (method) {
                case "GET" -> Req.get(uri, headers);
                case "POST" ->
                    effect ? Req.post(uri, headers, body) : Req.query(uri, headers, body, "application/json");
                default -> throw new IllegalArgumentException("unsupported method " + method);
            };
            try {
                return op.http().send(op.id(), request, op.deadline());
            } catch (PaymentsApiException e) {
                if (e.httpStatus() != 401 || attempt > 1) {
                    throw e;
                }
                tokens.forget(SCOPE, token);
            }
        }
    }

    private static Map<String, String> writeHeaders(String key) {
        return Map.of("PayPal-Request-Id", key);
    }

    private static Map<String, Object> amount(Money.Amount amount) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("currency_code", amount.currency());
        map.put("value", amount.plain());
        return map;
    }

    private static String ctx(Op op) {
        return op.id() + " on connection '" + op.connection() + "'";
    }

    @Override
    public Map<String, Object> create(Op op) {
        Params p = op.params();
        String reference = p.requiredReference("reference");
        Money.Amount amount = p.amount(true, Money::paypalFractionDigits);
        String returnUrl = p.returnUrl("returnUrl", config.getAllowedReturnUrls());
        String cancelUrl = p.optionalReturnUrl("cancelUrl", config.getAllowedReturnUrls());
        String description = p.description("description");
        String intent = intent(op);
        String key = Idempotency.key(
                p.idempotencyKey("idempotencyKey"),
                op.id(),
                null,
                op.connection(),
                reference,
                amount.plain(),
                amount.currency());
        Map<String, Object> unit = new LinkedHashMap<>();
        unit.put("reference_id", reference);
        unit.put("custom_id", reference);
        if (description != null) {
            unit.put("description", description);
        }
        unit.put("amount", amount(amount));
        Map<String, Object> experience = new LinkedHashMap<>();
        experience.put("return_url", returnUrl);
        experience.put("cancel_url", cancelUrl == null ? returnUrl : cancelUrl);
        experience.put("user_action", "PAY_NOW");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("intent", intent);
        body.put("purchase_units", List.of(unit));
        body.put("payment_source", Map.of("paypal", Map.of("experience_context", experience)));
        Http.Reply reply = send(op, "POST", "/v2/checkout/orders", writeHeaders(key), Json.write(body), true);
        String context = ctx(op);
        Map<String, Object> result = Results.map();
        result.put("provider", name());
        result.put("reference", reference);
        Results.confirmed(result, context, "paymentId", () -> Doc.requiredText(context, reply.body(), "id"));
        Results.confirmed(result, context, "checkoutUrl", () -> link(context, reply.body()));
        Results.confirmed(result, context, "status", () -> orderStatus(context, reply.body()));
        return result;
    }

    /** The order's merchant reference: the capture's {@code custom_id}, else the purchase unit's, else {@code fallback}. */
    private static String orderReference(
            String context, Map<String, Object> order, Map<String, Object> capture, String fallback) {
        String fromCapture = Doc.text(context, capture, "custom_id");
        if (fromCapture != null) {
            return fromCapture;
        }
        List<Map<String, Object>> units = Doc.optionalObjects(context, order, "purchase_units");
        if (units != null && !units.isEmpty()) {
            String fromUnit = Doc.text(context, units.get(0), "custom_id");
            if (fromUnit != null) {
                return fromUnit;
            }
        }
        return fallback;
    }

    private static String intent(Op op) {
        String mode = op.params().string("captureMode");
        if (mode == null || mode.equals("automatic")) {
            return "CAPTURE";
        }
        if (mode.equals("manual")) {
            return "AUTHORIZE";
        }
        throw new PaymentsException(op.id() + " on connection '" + op.connection()
                + "': parameter 'captureMode' must be automatic or manual, was " + Codes.quoted(mode));
    }

    private static String link(String context, Map<String, Object> order) {
        for (Map<String, Object> link : Doc.requiredObjects(context, order, "links")) {
            String rel = Doc.text(context, link, "rel");
            if ("payer-action".equals(rel) || "approve".equals(rel)) {
                return Doc.requiredText(context, link, "href");
            }
        }
        throw new PaymentsException(context + ": the answer of the provider has no payer-action link");
    }

    private Map<String, Object> order(Op op, String id) {
        return send(op, "GET", "/v2/checkout/orders/" + Http.segment(op.id(), id), Map.of(), null, false)
                .body();
    }

    /** The first purchase unit's {@code payments} object, or {@code null} when the order has none yet. */
    private static Map<String, Object> payments(String context, Map<String, Object> order) {
        List<Map<String, Object>> units = Doc.optionalObjects(context, order, "purchase_units");
        if (units == null || units.isEmpty()) {
            return null;
        }
        return Doc.object(context, units.get(0), "payments");
    }

    private static Map<String, Object> first(String context, Map<String, Object> payments, String key) {
        if (payments == null) {
            return null;
        }
        List<Map<String, Object>> list = Doc.optionalObjects(context, payments, key);
        return list == null || list.isEmpty() ? null : list.get(0);
    }

    /** As {@link #first}, but an absent entry is a {@link PaymentsException} (a gap in the answer), never a null. */
    private static Map<String, Object> requiredFirst(String context, Map<String, Object> payments, String key) {
        Map<String, Object> entry = first(context, payments, key);
        if (entry == null) {
            throw new PaymentsException(context + ": the answer of the provider has no " + key + " entry");
        }
        return entry;
    }

    private static String orderStatus(String context, Map<String, Object> order) {
        String status = Doc.requiredText(context, order, "status");
        switch (status) {
            case "CREATED", "SAVED", "PAYER_ACTION_REQUIRED":
                return Status.CREATED;
            case "APPROVED":
                return Status.AUTHORIZED;
            case "VOIDED":
                return Status.CANCELED;
            case "COMPLETED":
                Map<String, Object> payments = payments(context, order);
                Map<String, Object> capture = first(context, payments, "captures");
                if (capture != null) {
                    return switch (Doc.requiredText(context, capture, "status")) {
                        case "COMPLETED", "PARTIALLY_REFUNDED" -> Status.PAID;
                        case "REFUNDED" -> Status.REFUNDED;
                        case "PENDING" -> Status.PENDING;
                        case "DECLINED", "FAILED" -> Status.FAILED;
                        default -> throw unknown(context, "capture", Doc.text(context, capture, "status"));
                    };
                }
                Map<String, Object> authorization = first(context, payments, "authorizations");
                if (authorization != null) {
                    return switch (Doc.requiredText(context, authorization, "status")) {
                        case "CREATED" -> Status.AUTHORIZED;
                        case "CAPTURED", "PARTIALLY_CAPTURED" -> Status.PAID;
                        case "VOIDED" -> Status.CANCELED;
                        case "EXPIRED" -> Status.EXPIRED;
                        case "DENIED" -> Status.FAILED;
                        case "PENDING" -> Status.PENDING;
                        default -> throw unknown(context, "authorization", Doc.text(context, authorization, "status"));
                    };
                }
                throw new PaymentsException(
                        context + ": the completed order has neither a capture nor an authorization");
            default:
                throw unknown(context, "order", status);
        }
    }

    private static PaymentsException unknown(String context, String what, String value) {
        return new PaymentsException(context + ": the provider reported a " + what
                + " status this connector does not know (" + Codes.quoted(value) + ")");
    }

    @Override
    public Map<String, Object> status(Op op) {
        String id = op.params().id("paymentId");
        Map<String, Object> order = order(op, id);
        String context = ctx(op);
        Map<String, Object> result = Results.map();
        result.put("provider", name());
        result.put("paymentId", id);
        result.put("status", orderStatus(context, order));
        String providerStatus = Codes.identifier(Doc.requiredText(context, order, "status"));
        if (providerStatus != null) {
            result.put("providerStatus", providerStatus);
        }
        List<Map<String, Object>> units = Doc.optionalObjects(context, order, "purchase_units");
        if (units != null && !units.isEmpty()) {
            Map<String, Object> unit = units.get(0);
            Map<String, Object> amount = Doc.object(context, unit, "amount");
            if (amount != null) {
                result.put("currency", Doc.requiredText(context, amount, "currency_code"));
                result.put("amount", Money.plain(context, Doc.requiredText(context, amount, "value")));
            }
            String reference = Doc.text(context, unit, "reference_id");
            if (reference != null) {
                result.put("reference", reference);
            }
        }
        return result;
    }

    @Override
    public Map<String, Object> capture(Op op) {
        Params p = op.params();
        p.rejectForProvider("paypal", "cancelUrl");
        String id = p.id("paymentId");
        Money.Amount amount = p.amount(false, Money::paypalFractionDigits);
        String reference = p.reference("reference");
        String explicit = p.idempotencyKey("idempotencyKey");
        String context = ctx(op);
        Map<String, Object> order = order(op, id);
        String intent = Doc.requiredText(context, order, "intent");
        String status = Doc.requiredText(context, order, "status");
        Map<String, Object> result = Results.map();
        result.put("provider", name());
        result.put("paymentId", id);
        if (intent.equals("CAPTURE")) {
            if (amount != null) {
                throw new PaymentsException(
                        op.id() + ": a partial capture needs an order created with captureMode=manual");
            }
            Map<String, Object> done = first(context, payments(context, order), "captures");
            if (status.equals("COMPLETED") && done != null) {
                // an earlier run already captured the order: report it, never capture twice
                result.put("captureId", Doc.requiredText(context, done, "id"));
                result.put("status", orderStatus(context, order));
                return result;
            }
            requireApproved(op, status);
            String key = Idempotency.key(explicit, op.id(), null, op.connection(), id);
            Http.Reply reply = send(
                    op,
                    "POST",
                    "/v2/checkout/orders/" + Http.segment(op.id(), id) + "/capture",
                    writeHeaders(key),
                    "{}",
                    true);
            Map<String, Object> confirmation = reply.body();
            Results.confirmed(
                    result,
                    context,
                    "captureId",
                    () -> Doc.requiredText(
                            context, requiredFirst(context, payments(context, confirmation), "captures"), "id"));
            Results.confirmed(result, context, "status", () -> orderStatus(context, confirmation));
            return result;
        }
        // intent AUTHORIZE: authorize the approved order, then capture the authorization
        String authorizationId;
        Map<String, Object> existing = first(context, payments(context, order), "authorizations");
        if (status.equals("COMPLETED") && existing != null) {
            authorizationId = Doc.requiredText(context, existing, "id");
            String authorizationStatus = Doc.requiredText(context, existing, "status");
            switch (authorizationStatus) {
                case "CREATED" -> {
                    // open: capture it below
                }
                case "CAPTURED", "PARTIALLY_CAPTURED" -> {
                    // an earlier run captured it: report that capture, never capture twice
                    result.put(
                            "captureId",
                            Doc.requiredText(
                                    context, requiredFirst(context, payments(context, order), "captures"), "id"));
                    result.put("status", orderStatus(context, order));
                    return result;
                }
                case "VOIDED", "EXPIRED", "DENIED" ->
                    throw new PaymentsFailureException(
                            PaymentsFailureException.Kind.PAYMENT_REJECTED,
                            op.id() + ": the authorization of the order is " + authorizationStatus
                                    + ", so it cannot be captured");
                default -> {
                    result.put("status", orderStatus(context, order));
                    return result;
                }
            }
        } else {
            requireApproved(op, status);
            String authKey = Idempotency.key(explicit, op.id(), "authorize", op.connection(), id);
            Http.Reply authorized = send(
                    op,
                    "POST",
                    "/v2/checkout/orders/" + Http.segment(op.id(), id) + "/authorize",
                    writeHeaders(authKey),
                    "{}",
                    true);
            // the authorization exists now. Failing here is safe to retry (nothing is captured yet, and the retry
            // finds the authorization in the order), so an answer that cannot be read is not ERR-9: read the order
            // for it, and fail loudly when it is not there either
            authorizationId = authorizationId(context, authorized.body());
            if (authorizationId == null) {
                Map<String, Object> reread = order(op, id);
                Map<String, Object> found = first(context, payments(context, reread), "authorizations");
                if (found == null) {
                    throw new PaymentsException(context + ": the provider authorized the order, but neither its answer"
                            + " nor the order names the authorization; the retry of the job finds it once the order"
                            + " shows it");
                }
                authorizationId = Doc.requiredText(context, found, "id");
            }
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("final_capture", true);
        if (amount != null) {
            body.put("amount", amount(amount));
        }
        String key = Idempotency.key(
                explicit,
                op.id(),
                "capture",
                op.connection(),
                id,
                reference,
                amount == null ? null : amount.plain(),
                amount == null ? null : amount.currency());
        Http.Reply reply = send(
                op,
                "POST",
                "/v2/payments/authorizations/" + Http.segment(op.id(), authorizationId) + "/capture",
                writeHeaders(key),
                Json.write(body),
                true);
        Results.confirmed(result, context, "captureId", () -> Doc.requiredText(context, reply.body(), "id"));
        Results.confirmed(result, context, "status", () -> {
            String reported = Doc.requiredText(context, reply.body(), "status");
            return switch (reported) {
                case "COMPLETED" -> Status.PAID;
                case "PENDING" -> Status.PENDING;
                case "DECLINED", "FAILED" -> Status.FAILED;
                default -> throw unknown(context, "capture", reported);
            };
        });
        return result;
    }

    /** The id of the first authorization in an answer, {@code null} when the answer has none or is unreadable. */
    private static String authorizationId(String context, Map<String, Object> answer) {
        try {
            return Doc.text(context, requiredFirst(context, payments(context, answer), "authorizations"), "id");
        } catch (PaymentsException e) {
            LOG.warn(
                    "{}: the provider authorized the order, but its answer does not name the authorization: {}",
                    context,
                    e.getMessage());
            return null;
        }
    }

    private static void requireApproved(Op op, String status) {
        if (!status.equals("APPROVED")) {
            throw new PaymentsFailureException(
                    PaymentsFailureException.Kind.PAYMENT_REJECTED,
                    op.id() + ": the order is not approved by the customer (status "
                            + (Codes.identifier(status) == null ? "unprintable" : status)
                            + "), so it cannot be captured");
        }
    }

    @Override
    public Map<String, Object> cancel(Op op) {
        Params p = op.params();
        p.rejectForProvider("paypal", "cancelUrl", "reference");
        String id = p.id("paymentId");
        String explicit = p.idempotencyKey("idempotencyKey");
        String context = ctx(op);
        Map<String, Object> order = order(op, id);
        Map<String, Object> result = Results.map();
        result.put("provider", name());
        result.put("paymentId", id);
        Map<String, Object> authorization = first(context, payments(context, order), "authorizations");
        if (Doc.requiredText(context, order, "status").equals("VOIDED")
                || (authorization != null && "VOIDED".equals(Doc.text(context, authorization, "status")))) {
            result.put("status", Status.CANCELED);
            return result;
        }
        if (authorization == null || !"CREATED".equals(Doc.text(context, authorization, "status"))) {
            throw new PaymentsFailureException(
                    PaymentsFailureException.Kind.PAYMENT_REJECTED,
                    op.id() + ": PayPal can only cancel an authorization; this order has none that is open (an order"
                            + " that was not approved expires by itself)");
        }
        String authorizationId = Doc.requiredText(context, authorization, "id");
        String key = Idempotency.key(explicit, op.id(), null, op.connection(), id);
        send(
                op,
                "POST",
                "/v2/payments/authorizations/" + Http.segment(op.id(), authorizationId) + "/void",
                writeHeaders(key),
                "{}",
                true);
        result.put("status", Status.CANCELED);
        return result;
    }

    @Override
    public Map<String, Object> refund(Op op) {
        Params p = op.params();
        p.rejectForProvider("paypal", "cancelUrl");
        String id = p.id("paymentId");
        String reference = p.requiredReference("reference");
        Money.Amount amount = p.amount(true, Money::paypalFractionDigits);
        String context = ctx(op);
        Map<String, Object> order = order(op, id);
        Map<String, Object> capture = first(context, payments(context, order), "captures");
        if (capture == null) {
            throw new PaymentsFailureException(
                    PaymentsFailureException.Kind.PAYMENT_REJECTED, op.id() + ": the order has no capture to refund");
        }
        String captureId = Doc.requiredText(context, capture, "id");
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
        // the refund notification carries the refund's custom_id: the order's reference (read from the capture or
        // the purchase unit), so that it correlates to the process that waits for the order; the refund's own
        // reference is the invoice_id
        body.put("custom_id", orderReference(context, order, capture, reference));
        body.put("invoice_id", reference);
        Http.Reply reply = send(
                op,
                "POST",
                "/v2/payments/captures/" + Http.segment(op.id(), captureId) + "/refund",
                writeHeaders(key),
                Json.write(body),
                true);
        Map<String, Object> result = Results.map();
        result.put("provider", name());
        result.put("paymentId", id);
        Results.confirmed(result, context, "refundId", () -> Doc.requiredText(context, reply.body(), "id"));
        Results.confirmed(result, context, "status", () -> {
            String reported = Doc.requiredText(context, reply.body(), "status");
            return switch (reported) {
                case "COMPLETED" -> Status.REFUNDED;
                case "PENDING" -> Status.PENDING;
                case "FAILED", "CANCELLED" -> Status.REFUND_FAILED;
                default -> throw unknown(context, "refund", reported);
            };
        });
        return result;
    }

    @Override
    public List<PaymentEvent> notification(Op op, Map<String, List<String>> headers, byte[] body) {
        String webhookId = config.getWebhookId();
        if (webhookId == null || webhookId.isBlank()) {
            throw new PaymentsException("webhook-id is not configured");
        }
        String text = new String(body, StandardCharsets.UTF_8).strip();
        Map<String, Object> event;
        try {
            event = Json.readObject(text);
        } catch (PaymentsException e) {
            throw new NotificationRejectedException(400, "The notification is no JSON object");
        }
        String certUrl = header(headers, "paypal-cert-url");
        checkCertUrl(certUrl);
        checkTransmissionTime(header(headers, "paypal-transmission-time"));
        Map<String, Object> verify = new LinkedHashMap<>();
        verify.put("auth_algo", header(headers, "paypal-auth-algo"));
        verify.put("cert_url", certUrl);
        verify.put("transmission_id", header(headers, "paypal-transmission-id"));
        verify.put("transmission_sig", header(headers, "paypal-transmission-sig"));
        verify.put("transmission_time", header(headers, "paypal-transmission-time"));
        verify.put("webhook_id", webhookId);
        // the event goes in exactly as received: the signature covers its bytes, not a re-serialisation
        String json = Json.write(verify);
        String request = json.substring(0, json.length() - 1) + ",\"webhook_event\":" + text + "}";
        Http.Reply reply;
        try {
            reply = send(op, "POST", "/v1/notifications/verify-webhook-signature", Map.of(), request, false);
        } catch (PaymentsApiException e) {
            if (e.httpStatus() == 400) {
                throw new NotificationRejectedException(401, "PayPal did not accept the notification for verification");
            }
            throw e;
        }
        if (!"SUCCESS".equals(Doc.text("PayPal notification", reply.body(), "verification_status"))) {
            throw new NotificationRejectedException(401, "The signature of the notification does not verify");
        }
        return events(event);
    }

    private static String header(Map<String, List<String>> headers, String name) {
        List<String> values = headers.get(name);
        if (values == null || values.size() != 1 || values.get(0).isBlank()) {
            throw new NotificationRejectedException(401, "The notification lacks the header " + name);
        }
        String value = values.get(0).strip();
        if (value.length() > MAX_HEADER || value.chars().anyMatch(c -> c < 0x20 || c > 0x7E)) {
            throw new NotificationRejectedException(401, "The header " + name + " of the notification is unusable");
        }
        return value;
    }

    /**
     * A delivery whose {@code paypal-transmission-time} is more than {@link #TRANSMISSION_TOLERANCE} from now (either
     * direction) is refused with 401 before PayPal is asked: PayPal's signature covers the time, so a recorded delivery
     * replayed later can only be caught here. PayPal's own retries carry a fresh time.
     */
    private void checkTransmissionTime(String value) {
        Instant sent;
        try {
            sent = OffsetDateTime.parse(value).toInstant();
        } catch (DateTimeParseException e) {
            throw new NotificationRejectedException(401, "The paypal-transmission-time of the notification is no time");
        }
        Duration age = Duration.between(sent, clock.instant()).abs();
        if (age.compareTo(TRANSMISSION_TOLERANCE) > 0) {
            throw new NotificationRejectedException(
                    401,
                    "The paypal-transmission-time of the notification is more than "
                            + TRANSMISSION_TOLERANCE.toMinutes()
                            + " minutes from now");
        }
    }

    /** The certificate URL goes only to PayPal; still it must name a PayPal host over https. */
    private static void checkCertUrl(String certUrl) {
        try {
            URI uri = new URI(certUrl);
            String host = uri.getHost();
            if (!"https".equalsIgnoreCase(uri.getScheme())
                    || host == null
                    || !host.toLowerCase(Locale.ROOT).endsWith(".paypal.com")
                    || uri.getUserInfo() != null) {
                throw new NotificationRejectedException(
                        401, "The certificate URL of the notification is not a PayPal URL");
            }
        } catch (URISyntaxException e) {
            throw new NotificationRejectedException(401, "The certificate URL of the notification is not a URL");
        }
    }

    private static List<PaymentEvent> events(Map<String, Object> event) {
        String context = "PayPal notification";
        try {
            String type = Doc.requiredText(context, event, "event_type");
            String status = switch (type) {
                case "CHECKOUT.ORDER.APPROVED" -> Status.AUTHORIZED;
                // the payer's approval was reversed: the order cannot be captured any more
                case "CHECKOUT.PAYMENT-APPROVAL.REVERSED" -> Status.CANCELED;
                case "PAYMENT.CAPTURE.COMPLETED" -> Status.PAID;
                case "PAYMENT.CAPTURE.PENDING" -> Status.PENDING;
                case "PAYMENT.CAPTURE.DENIED", "PAYMENT.CAPTURE.DECLINED" -> Status.FAILED;
                // reversed: the funds went back to the payer (a chargeback or a payer dispute), reported as refunded
                case "PAYMENT.CAPTURE.REFUNDED", "PAYMENT.CAPTURE.REVERSED" -> Status.REFUNDED;
                case "PAYMENT.AUTHORIZATION.VOIDED" -> Status.CANCELED;
                default -> null;
            };
            if (status == null) {
                LOG.debug(
                        "PayPal notification of event type {} is not reported",
                        Codes.identifier(type) == null ? "(not a short identifier)" : type);
                return List.of();
            }
            Map<String, Object> resource = Doc.requiredObject(context, event, "resource");
            String reference;
            String paymentId;
            if (type.equals("CHECKOUT.ORDER.APPROVED") || type.equals("CHECKOUT.PAYMENT-APPROVAL.REVERSED")) {
                paymentId = Doc.requiredText(context, resource, "id");
                List<Map<String, Object>> units = Doc.requiredObjects(context, resource, "purchase_units");
                reference = units.isEmpty() ? null : Doc.text(context, units.get(0), "reference_id");
            } else {
                reference = Doc.text(context, resource, "custom_id");
                String order = null;
                Map<String, Object> supplementary = Doc.object(context, resource, "supplementary_data");
                if (supplementary != null) {
                    Map<String, Object> related = Doc.object(context, supplementary, "related_ids");
                    order = related == null ? null : Doc.text(context, related, "order_id");
                }
                paymentId = order != null ? order : Doc.requiredText(context, resource, "id");
            }
            if (reference != null && Codes.reference(reference) == null) {
                LOG.warn(
                        "PayPal notification of event type {}: the merchant reference is not a short printable"
                                + " identifier; acknowledged and not correlated",
                        type);
                return List.of();
            }
            Map<String, String> extra = new LinkedHashMap<>();
            Map<String, Object> amount = Doc.object(context, resource, "amount");
            if (amount != null) {
                extra.put("currency", Doc.requiredText(context, amount, "currency_code"));
                extra.put("amount", Money.plain(context, Doc.requiredText(context, amount, "value")));
            }
            return List.of(new PaymentEvent(
                    ident(Doc.requiredText(context, event, "id")),
                    ident(paymentId),
                    reference == null ? null : ident(reference),
                    status,
                    ident(type),
                    extra));
        } catch (PaymentsException e) {
            if (e instanceof NotificationRejectedException rejected) {
                throw rejected;
            }
            throw new NotificationRejectedException(400, "The notification is not readable: " + e.getMessage());
        }
    }

    private static String ident(String value) {
        String checked = Codes.reference(value);
        if (checked == null) {
            throw new PaymentsException("a field of the notification is not a short printable identifier");
        }
        return checked;
    }
}
