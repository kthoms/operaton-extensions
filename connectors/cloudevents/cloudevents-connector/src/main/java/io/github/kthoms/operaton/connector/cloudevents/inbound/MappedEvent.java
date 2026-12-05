/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.inbound;

import java.util.Map;

/**
 * What a route extracted from an event.
 *
 * @param businessKey the business key, {@code null} when the route maps none
 * @param correlationKeys the process variables the message target must have (never {@code null} values)
 * @param variables the process variables to set
 */
public record MappedEvent(String businessKey, Map<String, Object> correlationKeys, Map<String, Object> variables) {}
