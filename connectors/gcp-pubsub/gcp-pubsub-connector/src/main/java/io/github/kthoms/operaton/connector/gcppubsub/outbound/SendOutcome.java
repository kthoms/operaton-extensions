/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub.outbound;

/**
 * What a publish action did.
 *
 * @param mode the delivery mode that was used
 * @param destination the full topic name ({@code projects/<project>/topics/<topic>})
 * @param result the service's answer, only for {@link DeliveryMode#IMMEDIATE}; {@code null} when the publish is
 *     pending until the commit
 */
public record SendOutcome(DeliveryMode mode, String destination, PublishResult result) {}
