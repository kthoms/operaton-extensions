/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.outbound;

/**
 * What a send action did.
 *
 * @param mode the delivery mode that was used
 * @param recordCount the number of records of the call
 * @param result the service's answer, only for {@link DeliveryMode#IMMEDIATE}; {@code null} when the send is pending
 *     until the commit
 */
public record SendOutcome(DeliveryMode mode, int recordCount, PutResult result) {}
