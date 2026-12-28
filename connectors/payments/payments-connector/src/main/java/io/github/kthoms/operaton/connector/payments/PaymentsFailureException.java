/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments;

/**
 * A business outcome of a payment that a process can model: the payment failed, was canceled or expired, or the
 * provider rejected an operation on it. A call turns it into a BPMN error with the code of its {@link Kind} when
 * its {@code bpmnErrorOn} parameter names the kind; otherwise it is an ordinary failure of the step (an incident
 * after the retries).
 */
public class PaymentsFailureException extends PaymentsException {

    private static final long serialVersionUID = 1L;

    /** What happened to the payment; the name is the code of the BPMN error. */
    public enum Kind {
        /** The payment failed (declined, refused by the customer's bank). */
        PAYMENT_FAILED,
        /** The payment was canceled by the customer or the merchant. */
        PAYMENT_CANCELED,
        /** The payment expired before the customer paid. */
        PAYMENT_EXPIRED,
        /** The provider rejected the operation (HTTP 400, 402, 404, 409 or 422), for example a capture of a payment that cannot be captured. */
        PAYMENT_REJECTED;

        /** The code of the BPMN error: the name of the kind. */
        public String bpmnErrorCode() {
            return name();
        }
    }

    private final Kind kind;

    public PaymentsFailureException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public PaymentsFailureException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    /** What happened to the payment. */
    public Kind kind() {
        return kind;
    }
}
