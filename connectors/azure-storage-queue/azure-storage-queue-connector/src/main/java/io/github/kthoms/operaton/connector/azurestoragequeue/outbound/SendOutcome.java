/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.outbound;

/**
 * What a send action did.
 *
 * @param mode the delivery mode that was used
 * @param queue the queue name
 * @param confirmed whether the service has accepted the message: {@code true} for {@link DeliveryMode#IMMEDIATE},
 *     {@code false} when the send is pending until the commit
 * @param result the service's confirmation, {@code null} while the send is pending (the id is assigned by the service)
 */
public record SendOutcome(DeliveryMode mode, String queue, boolean confirmed, SendResult result) {}
