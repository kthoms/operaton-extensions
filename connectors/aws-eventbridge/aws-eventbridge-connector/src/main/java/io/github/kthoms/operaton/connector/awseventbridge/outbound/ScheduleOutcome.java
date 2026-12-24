/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge.outbound;

/**
 * What a schedule action did.
 *
 * @param mode the delivery mode that was used
 * @param result the answer of the Scheduler, only for {@link DeliveryMode#IMMEDIATE}; {@code null} while the creation
 *     is pending until the commit
 */
public record ScheduleOutcome(DeliveryMode mode, ScheduleResult result) {}
