/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs.outbound;

/**
 * Confirmation that Event Hubs accepted events.
 *
 * @param count the number of accepted events
 */
public record SendResult(int count) {}
