/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar.producer;

/**
 * Where the broker stored a message.
 *
 * @param topic the topic the message was sent to, as given
 * @param messageId the id the broker assigned, in Pulsar's text form ({@code ledger:entry:partition})
 */
public record SendResult(String topic, String messageId) {}
