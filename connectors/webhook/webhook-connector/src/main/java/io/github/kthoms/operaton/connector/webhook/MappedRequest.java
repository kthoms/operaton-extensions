/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webhook;

import java.util.Map;

/**
 * What a route extracted from a delivery: the values the engine call and the idempotency check need. Immutable.
 *
 * @param businessKey the business key, {@code null} when the route maps none or its optional source was absent
 * @param correlationKeys process variables the target instance must have, by name
 * @param variables the process variables to set, by name
 * @param idempotencyKey the delivery's idempotency key, {@code null} when the route has none (or the optional source
 *     was absent)
 */
public record MappedRequest(
        String businessKey, Map<String, Object> correlationKeys, Map<String, Object> variables, String idempotencyKey) {

    /** Makes the maps immutable. */
    public MappedRequest {
        correlationKeys = Map.copyOf(correlationKeys);
        variables = Map.copyOf(variables);
    }
}
