/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns.outbound;

/**
 * What a send action did.
 *
 * @param mode the delivery mode that was used
 * @param destination the queue URL or topic ARN
 * @param result the service's answer, only for {@link DeliveryMode#IMMEDIATE}; {@code null} when the send is pending
 *     until the commit
 */
public record SendOutcome(DeliveryMode mode, String destination, PublishResult result) {}
