/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments.internal;

/** The provider-neutral payment statuses that results and notifications report. Not API. */
public final class Status {

    /** Created; the customer has not completed the checkout. */
    public static final String CREATED = "CREATED";

    /** The customer acted; the money is not confirmed yet (or the operation was accepted and is being carried out). */
    public static final String PENDING = "PENDING";

    /** The customer approved or the funds are reserved; a capture is still needed. */
    public static final String AUTHORIZED = "AUTHORIZED";

    /** The money is captured. */
    public static final String PAID = "PAID";

    /** Canceled by the customer or the merchant. */
    public static final String CANCELED = "CANCELED";

    /** Expired before the customer paid. */
    public static final String EXPIRED = "EXPIRED";

    /** Failed, declined or refused. */
    public static final String FAILED = "FAILED";

    /** Refunded. */
    public static final String REFUNDED = "REFUNDED";

    /**
     * A capture failed (Adyen's {@code CAPTURE} with success false, or {@code CAPTURE_FAILED}); the authorisation
     * still exists, so the payment is not {@code FAILED}.
     */
    public static final String CAPTURE_FAILED = "CAPTURE_FAILED";

    /** A refund failed. */
    public static final String REFUND_FAILED = "REFUND_FAILED";

    private Status() {}
}
