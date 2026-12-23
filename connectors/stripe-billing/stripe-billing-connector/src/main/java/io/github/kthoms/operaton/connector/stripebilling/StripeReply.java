/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
// Copied from connectors/stripe (same authors, Apache-2.0; extensions may not depend on each other, SCOPE-5)
package io.github.kthoms.operaton.connector.stripebilling;

import java.util.Map;

/**
 * A successful Stripe answer.
 *
 * @param status the HTTP status (2xx)
 * @param body the JSON object of the answer
 * @param json the answer as received
 * @param requestId the {@code Request-Id} header, to quote to Stripe support; may be {@code null}
 * @param idempotentReplayed whether Stripe answered from an earlier request with the same idempotency key
 *     ({@code Idempotent-Replayed: true})
 */
public record StripeReply(
        int status, Map<String, Object> body, String json, String requestId, boolean idempotentReplayed) {}
