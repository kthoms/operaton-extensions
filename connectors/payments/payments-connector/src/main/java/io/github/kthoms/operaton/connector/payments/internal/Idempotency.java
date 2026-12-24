/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments.internal;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * The idempotency key of a write, so that a retried job (or a retried HTTP attempt after an unknown outcome) never
 * carries a payment, capture or refund out twice. Not API.
 *
 * <p>The key is the {@code explicit} one of the call when given, else the SHA-256 (64 hexadecimal characters, within
 * the limits of Adyen's {@code Idempotency-Key}, Mollie's {@code Idempotency-Key} and PayPal's {@code
 * PayPal-Request-Id}) of the facts that identify the effect: connection, operation, the payment or its merchant
 * reference, the amount and the currency. It does not depend on the process instance, the job or the activity, so it
 * is the same on every retry and needs no engine internals; the consequence (the same facts are the same payment) is
 * documented in the README.
 */
public final class Idempotency {

    private Idempotency() {}

    /**
     * @param explicit the key the call gave, or {@code null}
     * @param facts the facts that identify the effect; {@code null} parts count as empty
     * @return the key
     */
    public static String key(String explicit, String... facts) {
        if (explicit != null) {
            return explicit;
        }
        StringBuilder text = new StringBuilder("operaton-payments");
        for (String fact : facts) {
            text.append('\u001f').append(fact == null ? "" : fact);
        }
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256")
                            .digest(text.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by the Java platform", e);
        }
    }
}
