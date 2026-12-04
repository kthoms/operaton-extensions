/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub.outbound;

/**
 * What Pub/Sub answered for an accepted message.
 *
 * @param messageId the id assigned by the service
 */
public record PublishResult(String messageId) {}
