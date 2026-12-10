/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus.outbound;

/**
 * Confirmation that Service Bus accepted a message.
 *
 * @param messageId the id of the accepted message
 */
public record SendResult(String messageId) {}
