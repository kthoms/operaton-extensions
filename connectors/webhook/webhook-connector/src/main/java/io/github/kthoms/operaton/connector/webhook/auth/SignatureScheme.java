/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webhook.auth;

/** The layout of the signature header. */
public enum SignatureScheme {
    /**
     * The header holds one signature, optionally behind a prefix such as {@code sha256=}. It signs the body, or a
     * template over the timestamp header and the body.
     */
    SIMPLE,
    /**
     * Stripe's layout: {@code t=<unix seconds>,v1=<hex>[,v1=<hex>...]}, signing {@code <t>.<body>}.
     */
    STRIPE
}
