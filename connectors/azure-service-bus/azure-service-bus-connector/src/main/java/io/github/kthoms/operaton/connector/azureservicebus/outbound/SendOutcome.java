/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus.outbound;

/**
 * What a send action did.
 *
 * @param mode the delivery mode that was used
 * @param destination the queue or topic, for example {@code queue 'orders'}
 * @param messageId the message id the message carries (the one given, else generated)
 * @param confirmed whether the service has accepted the message: {@code true} for {@link DeliveryMode#IMMEDIATE},
 *     {@code false} when the send is pending until the commit
 */
public record SendOutcome(DeliveryMode mode, String destination, String messageId, boolean confirmed) {}
