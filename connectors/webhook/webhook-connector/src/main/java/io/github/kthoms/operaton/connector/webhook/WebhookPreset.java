/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webhook;

import io.github.kthoms.operaton.connector.webhook.auth.HmacAlgorithm;
import io.github.kthoms.operaton.connector.webhook.auth.HmacVerifier;
import io.github.kthoms.operaton.connector.webhook.auth.SignatureEncoding;
import io.github.kthoms.operaton.connector.webhook.auth.SignatureScheme;
import java.time.Duration;

/** Signature and idempotency conventions of well-known senders. */
public enum WebhookPreset {
    /** GitHub: {@code X-Hub-Signature-256: sha256=<hex>}, deliveries identified by {@code X-GitHub-Delivery}. */
    GITHUB("header:X-GitHub-Delivery", DuplicateResponse.CONFLICT),
    /**
     * Stripe: {@code Stripe-Signature: t=<seconds>,v1=<hex>} with a five-minute tolerance, events identified by their
     * {@code id}; duplicates are acknowledged with 200 because Stripe retries every non-2xx answer.
     */
    STRIPE("$.id", DuplicateResponse.OK);

    private final String idempotencyKey;
    private final DuplicateResponse onDuplicate;

    WebhookPreset(String idempotencyKey, DuplicateResponse onDuplicate) {
        this.idempotencyKey = idempotencyKey;
        this.onDuplicate = onDuplicate;
    }

    /** The source expression of the sender's delivery id. */
    public String idempotencyKey() {
        return idempotencyKey;
    }

    /** The recommended answer to a duplicate. */
    public DuplicateResponse onDuplicate() {
        return onDuplicate;
    }

    /**
     * Parses {@code github} or {@code stripe}, case-insensitively.
     *
     * @throws IllegalArgumentException for an unknown preset
     */
    public static WebhookPreset parse(String text) {
        for (WebhookPreset preset : values()) {
            if (preset.name().equalsIgnoreCase(text.trim())) {
                return preset;
            }
        }
        throw new IllegalArgumentException("unknown preset '%s', expected github or stripe".formatted(text));
    }

    /** Sets the signature header, algorithm, prefix, encoding, scheme and tolerance of this sender on the builder. */
    public void configure(HmacVerifier.Builder builder) {
        switch (this) {
            case GITHUB ->
                builder.scheme(SignatureScheme.SIMPLE)
                        .header("X-Hub-Signature-256")
                        .algorithm(HmacAlgorithm.SHA256)
                        .prefix("sha256=")
                        .encoding(SignatureEncoding.HEX);
            case STRIPE ->
                builder.scheme(SignatureScheme.STRIPE)
                        .header("Stripe-Signature")
                        .algorithm(HmacAlgorithm.SHA256)
                        .encoding(SignatureEncoding.HEX)
                        .tolerance(Duration.ofMinutes(5));
        }
    }
}
