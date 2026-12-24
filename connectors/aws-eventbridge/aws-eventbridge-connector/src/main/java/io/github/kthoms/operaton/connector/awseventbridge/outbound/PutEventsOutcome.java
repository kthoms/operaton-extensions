/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge.outbound;

/**
 * What a put-events action did.
 *
 * @param mode the delivery mode that was used
 * @param events the number of events of the call
 * @param result the answer of EventBridge, only for {@link DeliveryMode#IMMEDIATE}; {@code null} while the call is
 *     pending until the commit
 */
public record PutEventsOutcome(DeliveryMode mode, int events, PutEventsResult result) {}
