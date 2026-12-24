/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.outbound;

import java.time.Instant;

/**
 * Confirmation that Queue Storage accepted a message.
 *
 * @param messageId the id the service assigned, {@code null} when the answer carried none
 * @param insertionTime when the service added the message, {@code null} when the answer carried none
 * @param expirationTime when the message expires, {@code null} when the answer carried none
 */
public record SendResult(String messageId, Instant insertionTime, Instant expirationTime) {}
