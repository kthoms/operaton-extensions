/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments.internal;

import io.github.kthoms.operaton.connector.payments.PaymentsApiException;
import io.github.kthoms.operaton.connector.payments.PaymentsClient;
import io.github.kthoms.operaton.connector.payments.PaymentsException;
import io.github.kthoms.operaton.connector.payments.PaymentsFailureException;
import io.github.kthoms.operaton.connector.payments.PaymentsFailureException.Kind;
import io.github.kthoms.operaton.connector.payments.PaymentsRegistry;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import org.operaton.bpm.engine.delegate.BpmnError;

/**
 * One operation: its connector id, its parameters and the provider method that runs it. Connectors and delegates only
 * differ in where they take the parameters from and where they put the results. Not API.
 */
public enum PaymentsAction {
    CREATE(
            "payments-create",
            PaymentApi::create,
            true,
            "reference",
            "amount",
            "currency",
            "returnUrl",
            "cancelUrl",
            "description",
            "captureMode",
            "idempotencyKey"),
    STATUS("payments-status", PaymentApi::status, false, "paymentId"),
    CAPTURE(
            "payments-capture",
            PaymentApi::capture,
            true,
            "paymentId",
            "amount",
            "currency",
            "reference",
            "idempotencyKey"),
    CANCEL("payments-cancel", PaymentApi::cancel, true, "paymentId", "reference", "idempotencyKey"),
    REFUND(
            "payments-refund",
            PaymentApi::refund,
            true,
            "paymentId",
            "reference",
            "amount",
            "currency",
            "idempotencyKey");

    private final String id;
    private final BiFunction<PaymentApi, Op, Map<String, Object>> run;
    private final boolean effect;
    private final Set<String> parameters = new HashSet<>();

    PaymentsAction(
            String id, BiFunction<PaymentApi, Op, Map<String, Object>> run, boolean effect, String... parameters) {
        this.id = id;
        this.run = run;
        this.effect = effect;
        this.parameters.add("connection");
        this.parameters.add("bpmnErrorOn");
        this.parameters.addAll(List.of(parameters));
    }

    /** The connector id. */
    public String id() {
        return id;
    }

    /** The names of the parameters of the operation, {@code connection} and {@code bpmnErrorOn} included. */
    public Set<String> parameters() {
        return Set.copyOf(parameters);
    }

    /** Whether the operation carries out something a repeat would repeat (every operation but the status read). */
    public boolean effect() {
        return effect;
    }

    /**
     * Runs the action.
     *
     * @param parameters the parameters of the call
     * @param extraAllowed further parameter names that the caller consumes itself (the delegates' result prefix)
     * @return the result parameters
     * @throws BpmnError when the outcome is one that {@code bpmnErrorOn} selects
     * @throws PaymentsException for every other failure
     */
    public Map<String, Object> execute(
            PaymentsRegistry registry, Map<String, Object> parameters, Set<String> extraAllowed) {
        Params params = new Params(id, parameters);
        Set<String> allowed = new HashSet<>(this.parameters);
        allowed.addAll(extraAllowed);
        params.rejectUnknown(allowed);
        Set<Kind> bpmnErrorOn = bpmnErrorOn(params);
        PaymentsClient client = registry.connection(params.string("connection"));
        Op op = new Op(
                id,
                client.name(),
                params,
                client.config(),
                client.http(),
                Deadline.after(client.config().getMaxOperationDuration()));
        Map<String, Object> result;
        try {
            result = run.apply(client.api(), op);
        } catch (PaymentsFailureException e) {
            throw map(bpmnErrorOn, e.kind(), e);
        } catch (PaymentsApiException e) {
            if (rejection(client.api().name(), this, e)) {
                throw map(bpmnErrorOn, Kind.PAYMENT_REJECTED, e);
            }
            throw e;
        }
        if (this == STATUS && result.get("status") instanceof String status) {
            Kind kind = switch (status) {
                case Status.FAILED -> Kind.PAYMENT_FAILED;
                case Status.CANCELED -> Kind.PAYMENT_CANCELED;
                case Status.EXPIRED -> Kind.PAYMENT_EXPIRED;
                default -> null;
            };
            if (kind != null && bpmnErrorOn.contains(kind)) {
                throw new BpmnError(
                        kind.bpmnErrorCode(),
                        id + ": the payment is " + status + " (provider " + result.get("provider") + ")");
            }
        }
        return result;
    }

    /**
     * Provider error codes of an HTTP 422 that report a declined payment (PayPal's documented issues of a payment
     * that the payer's instrument or the processor refused), as opposed to a request that is invalid. Adyen and Mollie
     * report declines of a payment in notifications and payment states, not as API errors.
     */
    private static final Set<String> DECLINES =
            Set.of("INSTRUMENT_DECLINED", "TRANSACTION_REFUSED", "PAYER_CANNOT_PAY");

    /**
     * The 422 issues that PayPal's Payments v2 OpenAPI document lists for a capture, a refund or an authorization
     * (https://github.com/paypal/paypal-rest-api-specifications, openapi/payments_payment_v2.json): the refund exceeds
     * what is left, the capture exceeds the maximum, the authorization was captured before or has expired, the
     * transaction is disputed. They mean "this payment cannot take that operation". Any other issue (for example
     * DUPLICATE_INVOICE_ID or ORDER_NOT_APPROVED) is an incident.
     */
    private static final Set<String> PAYPAL_BUSINESS = Set.of(
            "REFUND_AMOUNT_EXCEEDED",
            "MAX_CAPTURE_AMOUNT_EXCEEDED",
            "PREVIOUSLY_CAPTURED",
            "AUTHORIZATION_EXPIRED",
            "TRANSACTION_DISPUTED");

    /**
     * Whether the answer says that the provider refuses this operation on this payment. 402 always. 404 and a Mollie
     * 422 only for an operation on an existing payment (status, capture, cancel, refund), never for create (a 404 or a
     * 422 on create is a wrong request). A PayPal 422 when PayPal names a decline ({@link #DECLINES}) or, on an
     * existing payment, one of {@link #PAYPAL_BUSINESS}. An Adyen 422 never. 400 and 409 never.
     */
    private static boolean rejection(String provider, PaymentsAction action, PaymentsApiException e) {
        int status = e.httpStatus();
        boolean existing = action != CREATE;
        String type = e.errorType();
        return switch (status) {
            case 402 -> true;
            case 404 -> existing;
            case 422 ->
                switch (provider) {
                    case "mollie" -> existing;
                    case "paypal" ->
                        type != null && (DECLINES.contains(type) || existing && PAYPAL_BUSINESS.contains(type));
                    default -> false;
                };
            default -> false;
        };
    }

    private static RuntimeException map(Set<Kind> bpmnErrorOn, Kind kind, PaymentsException cause) {
        if (bpmnErrorOn.contains(kind)) {
            return new BpmnError(kind.bpmnErrorCode(), cause.getMessage(), cause);
        }
        return cause;
    }

    private Set<Kind> bpmnErrorOn(Params params) {
        Set<Kind> kinds = EnumSet.noneOf(Kind.class);
        String value = params.string("bpmnErrorOn");
        if (value == null) {
            return kinds;
        }
        for (String part : value.split("[,;]")) {
            String name = part.trim();
            if (name.isEmpty()) {
                continue;
            }
            try {
                kinds.add(Kind.valueOf(name));
            } catch (IllegalArgumentException e) {
                throw new PaymentsException(
                        id + ": parameter 'bpmnErrorOn' has an unknown value; allowed: " + List.of(Kind.values()));
            }
        }
        return kinds;
    }
}
