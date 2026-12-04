/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns.outbound;

/**
 * What SQS or SNS answered for an accepted message.
 *
 * @param messageId the id assigned by the service
 * @param sequenceNumber the sequence number of a message in a FIFO queue or topic, {@code null} for standard ones
 */
public record PublishResult(String messageId, String sequenceNumber) {}
