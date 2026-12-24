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
 * <p>Without an explicit key the key is the SHA-256 (64 hexadecimal characters) of the facts that identify the effect:
 * connection, operation, step, the payment or its merchant reference, the amount and the currency. It does not depend
 * on the process instance, the job or the activity, so it is the same on every retry and needs no engine internals;
 * the consequence (the same facts are the same payment) is documented in the README.
 *
 * <p>With an explicit key the provider call's key is {@code <explicit>:<operation>} and, for an operation that writes
 * more than once (a PayPal capture of an authorize-intent order: authorize, then capture), {@code
 * <explicit>:<operation>:<step>}. The providers scope a key to one request: Mollie answers 400 for a key reused on
 * another endpoint or with other parameters (https://docs.mollie.com/reference/api-idempotency), PayPal documents
 * the key as the id of one request, and Adyen keeps keys for the whole company account, so one explicit key must never
 * reach two different calls unchanged. A key longer than 64 characters (the limit of Adyen's {@code Idempotency-Key})
 * is replaced by the SHA-256 hex of it. An explicit key does not include the amount; the derived one does.
 */
public final class Idempotency {

    /** The longest key sent to a provider: Adyen's limit; Mollie and PayPal allow more. */
    static final int MAX_LENGTH = 64;

    private Idempotency() {}

    /**
     * @param explicit the key the call gave, or {@code null}
     * @param operation the connector id, for example {@code payments-capture}
     * @param step the step of an operation that writes more than once, else {@code null}
     * @param facts the facts that identify the effect when there is no explicit key; {@code null} parts count as empty
     * @return the key, at most {@value #MAX_LENGTH} characters
     */
    public static String key(String explicit, String operation, String step, String... facts) {
        if (explicit != null) {
            String key = explicit + ":" + operation + (step == null ? "" : ":" + step);
            return key.length() <= MAX_LENGTH ? key : sha256(key);
        }
        StringBuilder text = new StringBuilder("operaton-payments");
        text.append('\u001f').append(operation).append('\u001f').append(step == null ? "" : step);
        for (String fact : facts) {
            text.append('\u001f').append(fact == null ? "" : fact);
        }
        return sha256(text.toString());
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by the Java platform", e);
        }
    }
}
