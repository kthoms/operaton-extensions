/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking.internal;

import io.github.kthoms.operaton.connector.openbanking.OpenBankingException;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Builders for the normalized result shapes both providers share. Not API. */
final class Results {

    /** The normalized consent states. */
    static final String PENDING = "PENDING";

    static final String LINKED = "LINKED";
    static final String REJECTED = "REJECTED";
    static final String EXPIRED = "EXPIRED";
    static final String ERROR = "ERROR";

    private Results() {}

    /** An insertion ordered result map. */
    static Map<String, Object> map() {
        return new LinkedHashMap<>();
    }

    /** Puts {@code value} unless it is {@code null}: a result the provider did not report is left out, not blanked. */
    static void putIfPresent(Map<String, Object> map, String key, Object value) {
        if (value != null) {
            map.put(key, value);
        }
    }

    /** The list as JSON text (what a result parameter holds). */
    static String json(List<Map<String, Object>> list) {
        return Json.write(list);
    }

    /**
     * The expiry fields of a consent: {@code expiresAt}, {@code expired}, {@code daysRemaining} (whole days, negative
     * after the expiry) and {@code renewalDueAt} ({@code renewBeforeDays} before the expiry, for a timer).
     */
    static void expiry(
            Map<String, Object> result, Instant expiresAt, boolean expired, Instant now, int renewBeforeDays) {
        result.put("expiresAt", expiresAt.toString());
        result.put("expired", expired || !now.isBefore(expiresAt));
        result.put("daysRemaining", ChronoUnit.DAYS.between(now, expiresAt));
        result.put(
                "renewalDueAt",
                expiresAt.minus(Duration.ofDays(renewBeforeDays)).toString());
    }

    /** A transaction cap check; returns the list cut to {@code limit} when truncation is allowed. */
    static List<Map<String, Object>> cap(
            String context, List<Map<String, Object>> all, int limit, boolean allowTruncation) {
        if (all.size() <= limit) {
            return all;
        }
        if (!allowTruncation) {
            throw new OpenBankingException(context + ": the provider returned more than the allowed " + limit
                    + " transactions; narrow dateFrom/dateTo, raise maxTransactions (at most the connection's"
                    + " max-transactions) or set allowTruncation=true to accept the first " + limit);
        }
        return all.subList(0, limit);
    }
}
