/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments.internal;

import java.util.Map;

/**
 * One verified notification event in the provider-neutral shape. Not API.
 *
 * @param eventId the key that identifies the event for de-duplication
 * @param paymentId the provider's id of the payment, as the connectors take it
 * @param reference the merchant reference the process correlates by
 * @param status the neutral payment status the event reports
 * @param event the provider's event code or status
 * @param extra further variables of the event (amount, currency, ...), by name
 */
public record PaymentEvent(
        String eventId, String paymentId, String reference, String status, String event, Map<String, String> extra) {}
