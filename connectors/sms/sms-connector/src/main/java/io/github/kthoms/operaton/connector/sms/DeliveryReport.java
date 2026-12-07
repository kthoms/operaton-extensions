/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms;

import java.util.Objects;

/**
 * A verified delivery-status callback of a provider.
 *
 * @param provider the provider id
 * @param reference the reference sent with the message, or {@code null} when the callback has none
 * @param messageId the provider's message id
 * @param providerStatus the provider's status text
 * @param outcome its provider-neutral meaning
 * @param errorCode the provider's error code, or {@code null} when there is none
 */
public record DeliveryReport(
        String provider,
        String reference,
        String messageId,
        String providerStatus,
        DeliveryOutcome outcome,
        String errorCode) {

    public DeliveryReport {
        Objects.requireNonNull(provider, "provider");
        Objects.requireNonNull(outcome, "outcome");
    }
}
