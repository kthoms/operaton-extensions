/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments.internal;

import io.github.kthoms.operaton.connector.payments.PaymentsException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Builders for the result maps the providers share. Not API. */
final class Results {

    private static final Logger LOG = LoggerFactory.getLogger(Results.class);

    private Results() {}

    /** An insertion ordered result map. */
    static Map<String, Object> map() {
        return new LinkedHashMap<>();
    }

    /**
     * Puts the value that {@code read} extracts from the provider's confirmation of an effect (a payment created, a
     * capture or refund accepted). When the confirmation cannot be read (a missing or non-scalar field) the result is
     * left unset and a WARN names the operation and the result, because the effect happened and failing the job would
     * repeat it (ERR-9).
     */
    static void confirmed(Map<String, Object> result, String context, String key, Supplier<Object> read) {
        try {
            Object value = read.get();
            if (value != null) {
                result.put(key, value);
            }
        } catch (PaymentsException e) {
            LOG.warn(
                    "{}: the provider confirmed the operation, but the result '{}' is left unset: {}",
                    context,
                    key,
                    e.getMessage());
        }
    }
}
